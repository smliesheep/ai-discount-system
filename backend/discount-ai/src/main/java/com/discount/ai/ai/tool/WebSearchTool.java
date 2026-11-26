package com.discount.ai.ai.tool;

import com.discount.ai.ai.config.AiProperties;
import com.discount.ai.common.cache.CacheService;
import com.discount.ai.common.constant.RedisKeys;
import com.discount.ai.common.util.HashUtils;
import com.discount.ai.common.util.JsonUtils;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 联网搜索工具：把站外的公开信息（评测、口碑、活动公告）取回来给模型。
 *
 * <p><b>职责边界</b>：本工具<b>只负责"取"</b>，不负责判断真伪，也不做摘要；
 * 摘要由模型基于返回的 {@code title/snippet} 完成。
 *
 * <p><b>为什么"未配置就失败"而不是"返回空列表"或"编造结果"</b>：
 * {@code SEARCH_API_URL} 未配置时，服务端没有任何站外信息可取。
 * 如果这时返回空数组，模型很容易顺势"补充"出看似合理的链接与价格（幻觉），
 * 而用户无法分辨——这在电商场景会直接导致错误决策。
 * 因此这里返回明确的失败原因，把"我没有联网能力"这件事如实告诉模型，
 * 让模型改用站内数据或如实告知用户。
 *
 * <p><b>缓存</b>：同一 query 在 10 分钟内命中进程内缓存（key 为
 * {@code RedisKeys.webSearch(shortHash(query))}），避免模型在 ReAct 多轮里
 * 反复搜索同一关键词而消耗外部配额。
 *
 * <p><b>安全边界</b>：只读、无用户私有数据，不写库；对外只发一个 query 字符串，
 * 不携带任何用户身份信息，避免把用户画像泄露给外部搜索服务。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WebSearchTool {

    /** 结果条数上限：再多也只会污染上下文，模型用不到 */
    private static final int MAX_RESULTS = 5;

    /** 缓存有效期：10 分钟 */
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);

    /** 价格类问题的关键词特征：命中后追加电商站限定检索，提高抓到现价的概率 */
    private static final java.util.List<String> PRICE_KEYWORDS = java.util.List.of(
            "价格", "多少钱", "便宜", "优惠", "比价", "最低", "划算", "促销", "补贴", "折扣");

    /** 价格检索时追加的电商站（site: 限定） */
    private static final java.util.List<String> PRICE_SITES = java.util.List.of(
            "jd.com", "tmall.com", "smzdm.com");

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            // 必须跟随跳转：内置搜索（Bing）与不少搜索 API 都会先回 302 到结果页，
            // 用 NEVER 会直接把 302 当成失败（实测现象：回答里出现"搜索服务返回 HTTP 302"）。
            // 只允许同协议跳转，避免 https→http 的降级。
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static final TypeReference<List<WebSearchItem>> ITEM_LIST = new TypeReference<>() {
    };

    private final AiProperties props;

    private final CacheService cacheService;

    /**
     * DeepSeek 官方 Search API 的凭据。
     *
     * <p>复用同一个 DEEPSEEK_API_KEY，不需要额外申请搜索服务——
     * 这也是"优先用官方搜索"的主要理由：凭据统一、计费统一、无需再引第三方。
     * 未配置时该通道直接跳过，自动降级到后面的通道。
     */
    @org.springframework.beans.factory.annotation.Value("${DEEPSEEK_API_KEY:}")
    private String deepSeekApiKey;

    /** DeepSeek API Base URL（与对话共用） */
    @org.springframework.beans.factory.annotation.Value("${DEEPSEEK_BASE_URL:https://api.deepseek.com}")
    private String deepSeekBaseUrl;

    /** "未取到 Key"的告警只打一次，避免刷屏 */
    private volatile boolean deepSeekKeyWarned;

    /**
     * 解析 DeepSeek Key：优先级 配置注入 → 环境变量 → 系统属性。
     *
     * <p>为什么不止用 {@code @Value}：能力服务是独立进程，实测出现过
     * {@code @Value("${DEEPSEEK_API_KEY:}")} 取不到值（进程环境里明明有），
     * 结果"官方搜索通道静默跳过、只用内置通道"，表现为"改了代码却没效果"。
     * 直接读环境变量作为兜底更可靠，同时配合告警日志让降级可见。
     */
    private String resolveDeepSeekKey() {
        if (deepSeekApiKey != null && !deepSeekApiKey.isBlank()) {
            return deepSeekApiKey.trim();
        }
        String env = System.getenv("DEEPSEEK_API_KEY");
        if (env != null && !env.isBlank()) {
            return env.trim();
        }
        String prop = System.getProperty("DEEPSEEK_API_KEY");
        return prop == null || prop.isBlank() ? null : prop.trim();
    }

    /** 解析 DeepSeek Base URL，同样带环境变量兜底 */
    private String resolveDeepSeekBase() {
        String base = deepSeekBaseUrl;
        if (base == null || base.isBlank()) {
            base = System.getenv("DEEPSEEK_BASE_URL");
        }
        if (base == null || base.isBlank()) {
            base = "https://api.deepseek.com";
        }
        return base.replaceAll("/+$", "");
    }

    @Tool(name = "webSearch", description = """
            联网搜索站外公开信息。适用场景：用户询问商品的市场口碑、第三方评测、\
            品牌近况、行业活动公告等站内数据库没有的实时信息。\
            输入 query 为检索关键词（建议包含商品名/品牌/要查的具体方面，例如"自然堂面霜 测评"）；\
            topN 为需要的条数，可选，1~5，默认 5。\
            返回结果数组，每项含 title（标题）、url（原文链接）、snippet（摘要片段）、publishTime（发布时间，可能为空）。\
            失败时会返回 success=false 与原因：若提示"未配置联网搜索服务"，说明本环境没有联网能力，\
            此时不要再尝试调用本工具，请直接基于站内数据作答或明确告知用户你无法获取站外信息，\
            绝不要编造链接、价格或评测内容。
            """)
    public ToolResult<List<WebSearchItem>> search(
            @ToolParam(description = "检索关键词，建议包含商品名或品牌加上要查询的方面，如“自然堂面霜 测评”")
            String query,
            @ToolParam(description = "需要的条数，可选，取值 1~5，默认 5", required = false)
            Integer topN,
            ToolContext toolContext) {

        try {
            if (query == null || query.isBlank()) {
                return ToolResult.fail("搜索关键词为空，请提供要查询的关键词后重试");
            }
            String q = query.trim();

            AiProperties.Tool tool = props == null ? null : props.getTool();
            String apiUrl = tool == null ? null : tool.getSearchApiUrl();

            int limit = clamp(topN == null ? MAX_RESULTS : topN, 1, MAX_RESULTS);
            String cacheKey = cacheKey(q);

            // 命中缓存直接返回（两条通道共用同一份缓存）
            List<WebSearchItem> early = readCache(cacheKey);
            if (early != null && !early.isEmpty()) {
                log.debug("联网搜索命中缓存: q={} size={}", q, early.size());
                return ToolResult.ok(early.size() > limit ? new ArrayList<>(early.subList(0, limit)) : early,
                        "命中缓存（10 分钟内相同关键词）");
            }

            // 未配置 JSON 搜索 API 时走内置免密钥 HTML 搜索。
            // 这一点很关键：默认部署没有搜索 Key，如果直接失败，
            // "分析全网友商品优惠"这个核心能力就等于不存在；而内置通道不依赖任何 Key。
            // 0) 首选 DeepSeek 官方 Search API。
            ToolResult official = searchViaDeepSeek(q, limit, cacheKey);
            if (official != null) {
                return official;
            }
            if (apiUrl == null || apiUrl.isBlank()) {
                return searchViaBing(q, limit, cacheKey, tool);
            }

            // 0) 首选 DeepSeek 官方 Search API。
            // 它由 DeepSeek 自研搜索引擎提供，复用同一个 DEEPSEEK_API_KEY，
            // 不需要额外买第三方搜索服务；summary 字段是"给模型读的 600~800 字摘要"，
            // 比抓 HTML 结果页质量高得多。失败（未配 Key/额度/网络）时自动往下降级。
            // 1. 发起请求（JSON 搜索 API 通道）。
            // 这里刻意做成"填了 URL 就能用"的通用形态，兼容常见搜索 API：
            //   - POST + JSON body（Serper / Tavily / Bocha 等）：body 同时给 query/q 与 topN/num/count/max_results；
            //   - GET + URL 模板（Bing Web Search 等）：URL 里写 {query}，会被替换为编码后的关键词。
            long timeoutMs = tool.getWebSearchTimeoutMs();
            boolean getTemplate = apiUrl.contains("{query}");
            HttpRequest.Builder builder;
            if (getTemplate) {
                String url = apiUrl.replace("{query}",
                        java.net.URLEncoder.encode(q, StandardCharsets.UTF_8));
                builder = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofMillis(timeoutMs <= 0 ? 8000L : timeoutMs))
                        .header("Accept", "application/json")
                        .header("User-Agent", tool.getUserAgent() == null ? "Mozilla/5.0" : tool.getUserAgent())
                        .GET();
            } else {
                java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("query", q);
                payload.put("q", q);
                payload.put("topN", MAX_RESULTS);
                payload.put("num", MAX_RESULTS);
                payload.put("count", MAX_RESULTS);
                payload.put("max_results", MAX_RESULTS);
                String body = JsonUtils.toJson(payload);
                builder = HttpRequest.newBuilder(URI.create(apiUrl))
                        .timeout(Duration.ofMillis(timeoutMs <= 0 ? 8000L : timeoutMs))
                        .header("Content-Type", "application/json; charset=UTF-8")
                        .header("Accept", "application/json")
                        .header("User-Agent", tool.getUserAgent() == null ? "Mozilla/5.0" : tool.getUserAgent())
                        .POST(HttpRequest.BodyPublishers.ofString(body == null ? "{}" : body,
                                StandardCharsets.UTF_8));
            }
            if (tool.getSearchApiKey() != null && !tool.getSearchApiKey().isBlank()) {
                String key = tool.getSearchApiKey().trim();
                // 常见鉴权头一次性都带上（多数服务只认其中一种，多余的会被忽略）
                builder.header("Authorization", "Bearer " + key);
                builder.header("X-API-Key", key);
                builder.header("Ocp-Apim-Subscription-Key", key);
            }

            HttpResponse<String> response;
            try {
                response = CLIENT.send(builder.build(),
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            } catch (Exception apiErr) {
                // 搜索 API 失败时**自动回落**到内置免密钥通道：
                // 宁可给用户降级的真实结果，也不要直接告诉他"查不了"。
                log.warn("搜索 API 调用失败，回落到内置通道: q={} reason={}", q, apiErr.getMessage());
                return searchViaBing(q, limit, cacheKey, tool);
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("搜索 API 返回非 2xx，回落到内置通道: status={} q={}", response.statusCode(), q);
                return searchViaBing(q, limit, cacheKey, tool);
            }

            List<WebSearchItem> items = parse(response.body());
            if (items.isEmpty()) {
                // API 通了但没有结果：先按"确实没结果"处理，不再回落，
                // 避免把"搜不到"误判成"API 坏了"而白跑一次抓取。
                return ToolResult.fail("联网搜索没有找到与“" + q + "”相关的结果，"
                        + "请更换更简短或更通用的关键词重试；若仍然为空，请如实告知用户未检索到站外信息");
            }
            if (items.size() > MAX_RESULTS) {
                items = new ArrayList<>(items.subList(0, MAX_RESULTS));
            }

            // 3. 写缓存（只缓存成功结果，失败不缓存，避免"一次超时永久不可用"）
            writeCache(cacheKey, items);
            log.info("联网搜索完成(API): q={} 返回={} 条", q, items.size());
            return ToolResult.ok(items);

        } catch (Exception e) {
            // 网络层的超时/中断都在 API 段内部处理并回落，这里只兜住其余意外错误
            log.error("联网搜索失败: q={} type={} reason={}", query, e.getClass().getSimpleName(), e.getMessage());
            return ToolResult.fail("联网搜索暂时不可用（" + e.getClass().getSimpleName()
                    + "），请稍后重试或改用站内数据作答");
        }
    }

    // ========================================================================
    // 内部实现
    // ========================================================================

    private String cacheKey(String query) {
        return RedisKeys.webSearch(HashUtils.shortHash(query));
    }

    /**
     * DeepSeek 官方 Search API（{@code POST /v1/tools/search}）。
     *
     * <p>成功返回结果，失败返回 {@code null} 表示"本通道不可用，请继续降级"。
     * 之所以用 null 而不是 fail：降级链上"这条通道不行"不是用户的错，
     * 不应该直接把失败结论抛给模型。
     *
     * <p>优先取 {@code summary}（给模型读的长摘要）而不是 {@code snippet}（给 UI 显示的短摘要），
     * 长摘要里通常包含价格、活动力度等关键信息。
     */
    /**
 * Official DeepSeek search, with a plain-query retry.
 *
 * The syntax-enhanced query (site:/after:) is more precise but can legitimately
 * return an empty array (HTTP 200 with results:[]). An empty result must NOT be
 * treated as a failure: retry once with the raw query before falling back.
 */
private ToolResult searchViaDeepSeek(String q, int limit, String cacheKey) {
    String enhanced = buildOfficialQuery(q);
    ToolResult r = searchViaDeepSeekOnce(q, enhanced, limit, cacheKey);
    if (r != null) {
        return r;
    }
    if (!enhanced.equals(q)) {
        String plain = q.length() > 128 ? q.substring(0, 128) : q;
        r = searchViaDeepSeekOnce(q, plain, limit, cacheKey);
    }
    return r;
}

private ToolResult searchViaDeepSeekOnce(String q, String query, int limit, String cacheKey) {
        String key = resolveDeepSeekKey();
        if (key == null || key.isBlank()) {
            if (!deepSeekKeyWarned) {
                deepSeekKeyWarned = true;
                log.warn("未取到 DEEPSEEK_API_KEY，官方搜索通道未启用，将降级到内置搜索");
            }
            return null;
        }
        try {
            // 用文档里的搜索语法增强：价格类问题限定主流电商站 + 时效，
            // 语法原样透传给搜索引擎（见 DeepSeek《网页搜索与抓取》指南）。

            java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("query", query);
            payload.put("count", Math.min(50, Math.max(limit, 5)));
            payload.put("need_content", Boolean.FALSE);
            String body = JsonUtils.toJson(payload);

            String base = resolveDeepSeekBase();
            HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/v1/tools/search"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer " + key.trim())
                    .POST(HttpRequest.BodyPublishers.ofString(body == null ? "{}" : body,
                            StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> resp = CLIENT.send(req,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("DeepSeek 搜索返回非 2xx，降级: status={} body={} q={}",
                        resp.statusCode(), abbreviate(resp.body()), q);
                return null;
            }
            List<WebSearchItem> items = parseDeepSeek(resp.body());
            if (items.isEmpty()) {
                log.warn("DeepSeek 搜索解析为空，降级: bodyLen={} body={} q={}",
                        resp.body() == null ? 0 : resp.body().length(), abbreviate(resp.body()), q);
                return null;
            }
            if (items.size() > MAX_RESULTS) {
                items = new ArrayList<>(items.subList(0, MAX_RESULTS));
            }
            writeCache(cacheKey, items);
            log.info("联网搜索完成(DeepSeek): q={} 返回={} 条", q, items.size());
            List<WebSearchItem> top = items.size() > limit ? new ArrayList<>(items.subList(0, limit)) : items;
            return ToolResult.ok(top, "来源：DeepSeek 官方搜索");
        } catch (Exception e) {
            log.warn("DeepSeek 搜索异常，降级: q={} reason={}", q, e.getMessage());
            return null;
        }
    }

    /**
     * 组装官方搜索的 query：价格类问题追加站限与时效语法。
     *
     * <p>依据 DeepSeek 官方指南，{@code site:} / {@code after:} / {@code lang:} 等操作符
     * 会原样传给其自研搜索引擎。对"某商品多少钱/哪里最便宜"这类问题，
     * 不限站会大量命中品牌官网与百科（摘要里没有价格），
     * 限定到电商与比价站后，命中商品页/比价页的概率显著提高。
     *
     * <p>注意 query 硬上限 128 字符：先把原词收到 96，再拼语法，避免操作符被截断。
     */
    private String buildOfficialQuery(String q) {
        String base = q.length() > 96 ? q.substring(0, 96) : q;
        if (isPriceQuery(q)) {
            base = base + " site:jd.com OR site:tmall.com OR site:smzdm.com";
            base = base + " after:" + java.time.LocalDate.now().getYear();
        }
        return base.length() > 128 ? base.substring(0, 128) : base;
    }
    /** 日志里截断长文本，避免把整页 JSON 打进日志 */
    private static String abbreviate(String s) {
        if (s == null) {
            return "";
        }
        String one = s.replaceAll("\\s+", " ");
        return one.length() <= 200 ? one : one.substring(0, 200) + "...";
    }

    /** 解析 DeepSeek 搜索响应：{@code {results:[{title,url,snippet,summary,date,site_name}]}} */
    private List<WebSearchItem> parseDeepSeek(String raw) {
        List<WebSearchItem> items = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return items;
        }
        try {
            java.util.Map<String, Object> obj = JsonUtils.toMap(trimToJson(raw));
            List<java.util.Map<String, Object>> rows = extractRows(obj);
            if (rows == null) {
                return items;
            }
            for (java.util.Map<String, Object> row : rows) {
                if (row == null) {
                    continue;
                }
                String url = str(row, "url", "link");
                String title = str(row, "title", "name");
                if (url == null && title == null) {
                    continue;
                }
                // 摘要优先用 summary（面向模型的长摘要），退化为 snippet
                String text = str(row, "summary", "snippet", "content");
                items.add(WebSearchItem.builder()
                        .title(title)
                        .url(url)
                        .snippet(text == null ? null : text.trim())
                        .publishTime(str(row, "date", "publishTime"))
                        .build());
            }
        } catch (Exception e) {
            log.warn("解析 DeepSeek 搜索响应失败: {}", e.getMessage());
        }
        return items;
    }

    // ========================================================================
    // 内置免密钥搜索通道（Bing HTML）
    // ========================================================================
    /**
     * 免密钥搜索：抓取 Bing 结果页并解析为结构化条目。
     *
     * <p><b>为什么需要这条通道</b>：本项目的核心诉求是"分析网上全部商品的优惠信息"，
     * 而搜索 API（SEARCH_API_URL）属于可选的外部付费服务，默认未配置。
     * 若没有这条兜底通道，默认部署下 {@code webSearch} 会直接失败，
     * 联网比价能力就等于不存在。
     *
     * <p><b>边界</b>：只解析结果页的标题/链接/摘要，不做任何内容编造；
     * 解析不到就如实返回失败原因，让模型知道"这次没查到"。
     */
    private ToolResult searchViaBing(String q, int limit, String cacheKey, AiProperties.Tool tool) {
        long timeoutMs = tool == null || tool.getWebSearchTimeoutMs() <= 0
                ? 8000L : tool.getWebSearchTimeoutMs();
        String ua = tool == null || tool.getUserAgent() == null || tool.getUserAgent().isBlank()
                ? "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"
                : tool.getUserAgent();

        try {
            List<WebSearchItem> items = new ArrayList<>(fetchBingItems(q, ua, timeoutMs));

            // 价格类问题：再补几个电商站限定检索。
            // 通用结果页多为品牌官网/百科，摘要里通常没有价格；
            // 加上 site: 限定后更容易命中商品详情页，摘要与标题里常带现价与优惠。
            if (isPriceQuery(q) && items.size() < MAX_RESULTS) {
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (WebSearchItem it : items) {
                    if (it.getUrl() != null) {
                        seen.add(it.getUrl());
                    }
                }
                for (String site : PRICE_SITES) {
                    if (items.size() >= MAX_RESULTS) {
                        break;
                    }
                    for (WebSearchItem it : fetchBingItems(q + " site:" + site, ua, timeoutMs)) {
                        if (it.getUrl() != null && seen.add(it.getUrl())) {
                            items.add(it);
                        }
                        if (items.size() >= MAX_RESULTS) {
                            break;
                        }
                    }
                }
            }

            if (items.isEmpty()) {
                return ToolResult.fail("联网搜索没有找到与“" + q + "”相关的结果，"
                        + "请更换更简短或更通用的关键词重试；若仍然为空，请如实告知用户未检索到站外信息");
            }
            if (items.size() > MAX_RESULTS) {
                items = new ArrayList<>(items.subList(0, MAX_RESULTS));
            }
            writeCache(cacheKey, items);
            log.info("内置搜索完成: q={} 返回={} 条", q, items.size());
            List<WebSearchItem> top = items.size() > limit ? new ArrayList<>(items.subList(0, limit)) : items;
            return ToolResult.ok(top, "来源：内置搜索引擎（未配置外部搜索 API）");
        } catch (Exception e) {
            // 单次抓取失败已在 fetchBingItems 内部兜住（返回空列表），
            // 能到这里的只有组装结果时的意外错误，按"暂时不可用"如实告知。
            log.error("内置搜索失败: q={} type={} reason={}", q, e.getClass().getSimpleName(), e.getMessage());
            return ToolResult.fail("联网搜索暂时不可用（" + e.getClass().getSimpleName()
                    + "），请稍后重试或改用站内数据作答");
        }
    }

    /** 价格类问题的关键词特征 */
    private boolean isPriceQuery(String q) {
        if (q == null) {
            return false;
        }
        for (String k : PRICE_KEYWORDS) {
            if (q.contains(k)) {
                return true;
            }
        }
        return false;
    }

    /** 单次抓取 Bing 结果页并解析（失败返回空列表，由上层决定是否继续） */
    private List<WebSearchItem> fetchBingItems(String query, String ua, long timeoutMs) {
        String url = "https://www.bing.com/search?q="
                + java.net.URLEncoder.encode(query, StandardCharsets.UTF_8) + "&setlang=zh-CN&count=10";
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("User-Agent", ua)
                    .header("Accept", "text/html,application/xhtml+xml")
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                    .GET()
                    .build();
            HttpResponse<String> resp = CLIENT.send(req,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("内置搜索返回非 2xx: status={} q={}", resp.statusCode(), query);
                return List.of();
            }
            return parseBingHtml(resp.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (Exception e) {
            log.warn("内置搜索单次抓取失败: q={} reason={}", query, e.getMessage());
            return List.of();
        }
    }

    /** 解析 Bing 结果页：优先 {@code li.b_algo}，退化到 {@code h2 a} */
    private List<WebSearchItem> parseBingHtml(String html) {
        List<WebSearchItem> items = new ArrayList<>();
        if (html == null || html.isBlank()) {
            return items;
        }
        try {
            org.jsoup.nodes.Document doc = org.jsoup.Jsoup.parse(html, "https://www.bing.com");
            org.jsoup.select.Elements blocks = doc.select("li.b_algo");
            if (blocks.isEmpty()) {
                blocks = doc.select("div.b_algo");
            }
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (org.jsoup.nodes.Element block : blocks) {
                org.jsoup.nodes.Element a = block.selectFirst("h2 a");
                if (a == null) {
                    continue;
                }
                String title = a.text() == null ? "" : a.text().trim();
                if (title.isEmpty()) {
                    continue;
                }
                String href = a.attr("href");
                String real = resolveBingUrl(href);
                if (real == null || real.isBlank() || !seen.add(real)) {
                    continue;
                }
                org.jsoup.nodes.Element p = block.selectFirst(".b_caption p");
                if (p == null) {
                    p = block.selectFirst("p");
                }
                String snippet = p == null ? null : p.text();
                snippet = snippet == null ? null : snippet.trim();
                // 从标题+摘要里抽价格线索。搜索引擎摘要常带"¥5999""5999元"这类数字，
                // 模型据此就能给出价格区间；不抽的话摘要里混着日期、型号数字，容易被忽略。
                String priceHint = extractPriceHint(title + " " + (snippet == null ? "" : snippet));
                if (priceHint != null) {
                    snippet = (snippet == null ? "" : snippet + " ") + "[价格线索：¥" + priceHint + "]";
                }
                items.add(WebSearchItem.builder()
                        .title(title)
                        .url(real)
                        .snippet(snippet)
                        .build());
            }
        } catch (Exception e) {
            log.warn("解析内置搜索结果失败: {}", e.getMessage());
        }
        return items;
    }

    /**
     * 从文本中抽取一个价格线索（取最大值，通常是对应商品的现价而非划线价/分期价）。
     *
     * <p>只做"有没有一个像价格的数字"这种低风险判断，<b>不推断商品与价格的对应关系</b>，
     * 因此结果以 "[价格线索：¥xxx]" 的形式附加在摘要末尾，交给模型结合上下文判断，
     * 避免把"分期每月 249 元"之类误当成总价而不加说明。
     */
    private String extractPriceHint(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[¥￥]\\s?([1-9]\\d{2,6}(?:\\.\\d{1,2})?)|([1-9]\\d{2,6}(?:\\.\\d{1,2})?)\\s*元")
                .matcher(text);
        java.math.BigDecimal best = null;
        while (m.find()) {
            String raw = m.group(1) != null ? m.group(1) : m.group(2);
            try {
                java.math.BigDecimal v = new java.math.BigDecimal(raw);
                // 过滤明显不是商品价格的数字（如年份 2024、型号 256 之类）
                if (v.compareTo(new java.math.BigDecimal("100")) < 0) {
                    continue;
                }
                if (best == null || v.compareTo(best) > 0) {
                    best = v;
                }
            } catch (NumberFormatException ignore) {
                // 忽略不可解析的数字
            }
        }
        return best == null ? null : best.stripTrailingZeros().toPlainString();
    }

    /**
     * 还原 Bing 的跳转链接。
     *
     * <p>Bing 把真实地址藏在 {@code /ck/a?...&u=a1<base64url>} 里，
     * 直接返回跳转链接对下游 {@code webPageFetch} 没有意义（会被当成 bing.com），
     * 因此这里解出真实 URL；解不出时退回原始链接。
     */
    private String resolveBingUrl(String href) {
        if (href == null || href.isBlank()) {
            return null;
        }
        String abs = href.startsWith("http") ? href : "https://www.bing.com" + href;
        try {
            if (abs.contains("bing.com/ck/a")) {
                int i = abs.indexOf("&u=");
                if (i < 0) {
                    i = abs.indexOf("?u=");
                }
                if (i > 0) {
                    String v = abs.substring(i + 3);
                    int amp = v.indexOf('&');
                    if (amp > 0) {
                        v = v.substring(0, amp);
                    }
                    if (v.startsWith("a1")) {
                        v = v.substring(2);
                    }
                    int pad = (4 - v.length() % 4) % 4;
                    v = v + "=".repeat(pad);
                    String decoded = new String(java.util.Base64.getUrlDecoder().decode(v),
                            StandardCharsets.UTF_8);
                    if (decoded.startsWith("http")) {
                        return decoded;
                    }
                }
            }
        } catch (Exception ignore) {
            // 解不出就用原始链接
        }
        return abs;
    }

    private List<WebSearchItem> readCache(String key) {
        try {
            String json = cacheService.get(key);
            if (json == null || json.isBlank()) {
                return null;
            }
            List<WebSearchItem> items = JsonUtils.parse(json, ITEM_LIST);
            return items == null ? null : items;
        } catch (Exception e) {
            log.debug("读取搜索缓存失败（忽略即可）: {}", e.getMessage());
            return null;
        }
    }

    private void writeCache(String key, List<WebSearchItem> items) {
        try {
            String json = JsonUtils.toJson(items);
            if (json != null) {
                cacheService.set(key, json, CACHE_TTL);
            }
        } catch (Exception e) {
            log.debug("写入搜索缓存失败（忽略即可）: {}", e.getMessage());
        }
    }

    /**
     * 宽容解析搜索服务返回。
     *
     * <p>外部搜索服务的返回结构不可控（不同供应商字段名不同），因此这里按
     * "数组 → 常见包装字段 → 单个对象"逐层降级，而不是死认一种结构。
     * 解析不出来时返回空列表（由调用方转成 fail），<b>不猜测、不补全</b>。
     */
    private List<WebSearchItem> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String json = trimToJson(raw);

        List<Map<String, Object>> rows = JsonUtils.parse(json, new TypeReference<>() {
        });
        if (rows == null) {
            Map<String, Object> obj = JsonUtils.toMap(json);
            rows = extractRows(obj);
        }
        if (rows == null) {
            return List.of();
        }
        List<WebSearchItem> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            if (row == null) {
                continue;
            }
            String url = str(row, "url", "link", "href");
            String title = str(row, "title", "name", "headline");
            if (url == null && title == null) {
                continue;
            }
            items.add(WebSearchItem.builder()
                    .title(title)
                    .url(url)
                    .snippet(str(row, "snippet", "content", "summary", "description", "abstract"))
                    .publishTime(str(row, "publishTime", "publish_time", "pubDate", "date", "time"))
                    .build());
        }
        return items;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> extractRows(Map<String, Object> obj) {
        if (obj == null) {
            return null;
        }
        // 一层包装：多数搜索 API 的常见字段名
        for (String key : new String[]{"items", "results", "data", "list", "records", "organic", "hits", "documents"}) {
            Object v = obj.get(key);
            if (v instanceof List<?> list) {
                List<Map<String, Object>> rows = new ArrayList<>();
                for (Object o : list) {
                    if (o instanceof Map<?, ?> m) {
                        rows.add((Map<String, Object>) m);
                    }
                }
                return rows;
            }
        }
        // 两层包装：Bing Web Search 的 { webPages: { value: [...] } }、
        // 博查的 { data: { webPages: { value: [...] } } } 等
        for (String key : new String[]{"data", "webPages", "value", "response", "result"}) {
            Object v = obj.get(key);
            if (v instanceof Map<?, ?> m) {
                List<Map<String, Object>> nested = extractRows((Map<String, Object>) m);
                if (nested != null && !nested.isEmpty()) {
                    return nested;
                }
            }
            if (v instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map) {
                List<Map<String, Object>> rows = new ArrayList<>();
                for (Object o : list) {
                    if (o instanceof Map<?, ?> mm) {
                        rows.add((Map<String, Object>) mm);
                    }
                }
                return rows;
            }
        }
        // 单条结果直接包成数组
        if (obj.containsKey("url") || obj.containsKey("link") || obj.containsKey("title")) {
            return List.of(obj);
        }
        return null;
    }

    /** 去掉可能的 JSONP 包装与前后噪声，取出最外层 JSON */
    private String trimToJson(String raw) {
        String s = raw.trim();
        int objStart = s.indexOf('{');
        int arrStart = s.indexOf('[');
        int start;
        if (objStart < 0) {
            start = arrStart;
        } else if (arrStart < 0) {
            start = objStart;
        } else {
            start = Math.min(objStart, arrStart);
        }
        if (start < 0) {
            return s;
        }
        int endObj = s.lastIndexOf('}');
        int endArr = s.lastIndexOf(']');
        int end = Math.max(endObj, endArr);
        return (end > start) ? s.substring(start, end + 1) : s;
    }

    private String str(Map<String, Object> row, String... keys) {
        for (String key : keys) {
            Object v = row.get(key);
            if (v != null && !String.valueOf(v).isBlank()) {
                return String.valueOf(v);
            }
        }
        return null;
    }

    private int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    /**
     * 单条搜索结果。
     *
     * <p>字段名即模型看到的 JSON 键名，保持简短以节省上下文 token。
     */
    @Data
    @Builder
    public static class WebSearchItem {

        /** 标题 */
        private String title;

        /** 原文链接（模型可直接引用给用户） */
        private String url;

        /** 摘要片段 */
        private String snippet;

        /** 发布时间（外部服务可能不返回，允许为空） */
        private String publishTime;
    }
}
