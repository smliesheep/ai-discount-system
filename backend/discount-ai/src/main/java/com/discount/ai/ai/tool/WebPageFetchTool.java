package com.discount.ai.ai.tool;

import com.discount.ai.ai.config.AiProperties;
import com.discount.ai.ai.support.HttpSupport;
import com.discount.ai.ai.support.UrlSecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * 网页正文抓取工具：把某个具体链接的正文取成纯文本，供模型阅读/引用。
 *
 * <p><b>职责边界</b>：只抓取<b>白名单域名</b>的 HTML 正文并转纯文本，
 * 不做摘要、不做翻译、不下载文件（下载走 {@code ResourceDownloadTool}）。
 *
 * <p><b>安全边界（本类的核心）</b>：
 * <ol>
 *   <li><b>SSRF 防护</b>：拒绝 {@code localhost/127.0.0.1/::1/0.0.0.0}、
 *       {@code 10.*}、{@code 192.168.*}、{@code 169.254.*}（云元数据）、
 *       {@code 172.16-31.*} 等内网地址，实现见 {@link UrlSecurityUtils#isInternalHost}；
 *       重定向每一跳都会重新校验，避免用 302 绕过白名单；</li>
 *   <li><b>域名白名单</b>：host 必须等于或为 {@code app.ai.tool.fetch-allow-domains}
 *       中某项的子域，实现见 {@link UrlSecurityUtils#domainAllowed}；</li>
 *   <li><b>体积与时长上限</b>：正文最多读 2MB、超时 {@code webFetchTimeoutMs}，
 *       防止模型被诱导去抓大文件把线程和内存拖死；</li>
 *   <li><b>只读</b>：不写库、不改状态、不携带用户身份信息出网。</li>
 * </ol>
 * 拦截时一律 {@code log.warn} 记录 host，便于发现"有人正在尝试探测内网"。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WebPageFetchTool {

    /** 默认返回字数 */
    private static final int DEFAULT_MAX_CHARS = 4000;

    /** 返回字数硬上限（再多会挤占模型上下文） */
    private static final int HARD_MAX_CHARS = 8000;

    /** 正文可用性下限：低于此长度说明抓到的是壳页面或验证码页 */
    private static final int MIN_USEFUL_CHARS = 40;

    private final AiProperties props;

    /** DeepSeek API Key：官方 Fetch 复用同一凭据，未配置时自动退回 HTML 抓取 */
    @org.springframework.beans.factory.annotation.Value("${DEEPSEEK_API_KEY:}")
    private String deepSeekApiKey;

    @org.springframework.beans.factory.annotation.Value("${DEEPSEEK_BASE_URL:https://api.deepseek.com}")
    private String deepSeekBaseUrl;

    private static final java.net.http.HttpClient HTTP = java.net.http.HttpClient.newBuilder()
            .connectTimeout(java.time.Duration.ofSeconds(5))
            .followRedirects(java.net.http.HttpClient.Redirect.NORMAL)
            .build();

    @Tool(name = "webPageFetch", description = """
            抓取指定网页链接的正文并转成纯文本。适用场景：联网搜索拿到了链接，\
            需要阅读原文细节来回答用户（如活动规则、评测内容、商品参数）。\
            输入 url 必须是 http:// 或 https:// 开头的完整链接；\
            maxChars 为返回正文的最大字数，可选，默认 4000，最大 8000。\
            返回正文纯文本（已去除脚本、样式、导航、页脚等噪声，并可能被截断）。\
            失败时会返回 success=false 与原因，常见情况：\
            · "域名不在白名单内" —— 该站点被安全策略禁止抓取，不要重试同一域名，请改用站内数据或换个来源；\
            · "不允许访问内网地址" —— 该链接指向内网，属于禁止行为，请立即停止尝试此类地址；\
            · 超时/HTTP 4xx-5xx —— 可稍后重试一次或改用其他链接。\
            失败时绝不要凭链接文字推测页面内容来作答。
            """)
    public ToolResult<String> fetch(
            @ToolParam(description = "要抓取的完整网页地址，必须以 http:// 或 https:// 开头")
            String url,
            @ToolParam(description = "返回正文的最大字数，可选，默认 4000，最大 8000", required = false)
            Integer maxChars,
            ToolContext toolContext) {

        try {
            AiProperties.Tool tool = props == null ? null : props.getTool();
            if (tool == null) {
                return ToolResult.fail("工具配置缺失（app.ai.tool），暂时无法抓取网页，请基于站内数据作答");
            }

            // 1. 安全校验（协议 + 端口 + SSRF + 域名白名单）
            UrlSecurityUtils.Verdict verdict = UrlSecurityUtils.verify(url, tool.getFetchAllowDomains());
            if (!verdict.ok()) {
                log.warn("网页抓取被拒绝: url={} reason={}", url, verdict.reason());
                return ToolResult.fail(verdict.reason());
            }
            String host = verdict.host();
            String safeUrl = verdict.uri().toString();

            int limit = clamp(maxChars == null ? DEFAULT_MAX_CHARS : maxChars, 200, HARD_MAX_CHARS);

            // 1.5 首选 DeepSeek 官方 Fetch：直接返回 Markdown 正文，
            //     省掉「下载 HTML -> 去脚本样式 -> 抽正文」这一整段脆弱逻辑。
            //     未配置 Key、配额/限流、站点被拒(403/404) 时返回 null，自动回落到下面的 HTML 抓取。
            ToolResult<String> official = fetchViaDeepSeek(safeUrl, limit);
            if (official != null) {
                log.info("网页抓取完成(DeepSeek): url={}", safeUrl);
                return official;
            }

            // 2. 抓取（不自动跟随重定向，每一跳由 HttpSupport 回调重新校验）
            HttpSupport.FetchResult result;
            try {
                result = HttpSupport.get(safeUrl, tool.getUserAgent(), tool.getWebFetchTimeoutMs(),
                        HttpSupport.MAX_FETCH_BYTES,
                        hop -> {
                            UrlSecurityUtils.Verdict v =
                                    UrlSecurityUtils.verify(hop, tool.getFetchAllowDomains());
                            return v.ok() ? null : v.reason();
                        });
            } catch (java.net.http.HttpTimeoutException e) {
                log.warn("网页抓取超时: url={}", safeUrl);
                return ToolResult.fail("抓取网页超时（" + tool.getWebFetchTimeoutMs()
                        + "ms），请稍后重试一次，或改用搜索结果里的摘要作答");
            } catch (java.io.IOException e) {
                log.warn("网页抓取失败: url={} reason={}", safeUrl, e.getMessage());
                return ToolResult.fail("抓取网页失败（" + e.getMessage() + "），"
                        + "请检查链接是否可访问，或改用其他来源");
            }

            if (result.statusCode() < 200 || result.statusCode() >= 300) {
                log.warn("网页抓取返回非 2xx: url={} status={}", safeUrl, result.statusCode());
                return ToolResult.fail("目标网页返回 HTTP " + result.statusCode()
                        + "，无法读取正文，请改用其他链接或基于搜索结果摘要作答");
            }

            String html = new String(result.body(), StandardCharsets.UTF_8);

            // 3. 正文提取
            String text = extractText(html, result.finalUrl());
            if (text == null || text.length() < MIN_USEFUL_CHARS) {
                log.info("网页正文过短或为空: url={} status={} len={}", safeUrl, result.statusCode(),
                        text == null ? 0 : text.length());
                return ToolResult.fail("该页面没有可读正文（可能是需要登录、动态渲染或纯脚本页面），"
                        + "请改用其他来源，或基于搜索结果摘要作答");
            }

            boolean truncated = text.length() > limit;
            String body = truncated ? text.substring(0, limit) : text;
            String note = "来源域名：" + host
                    + (truncated ? "；正文较长，已截断到前 " + limit + " 字" : "");
            log.info("网页抓取成功: url={} 正文字数={} 截断={}", safeUrl, text.length(), truncated);
            return ToolResult.ok(body, note);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("网页抓取被中断: url={}", url);
            return ToolResult.fail("网页抓取被中断，请稍后重试");
        } catch (Exception e) {
            log.error("网页抓取异常: url={} type={} reason={}", url, e.getClass().getSimpleName(), e.getMessage());
            return ToolResult.fail("抓取网页时发生异常（" + e.getClass().getSimpleName()
                    + "），请稍后重试或改用其他来源");
        }
    }

    /**
     * 正文提取：Jsoup 解析 → 移除噪声节点 → 取 body().text()。
     *
     * <p>移除 {@code script/style/nav/footer/aside/noscript/iframe} 的原因：
     * 它们的文本对模型毫无价值，却常常占据大半篇幅，直接导致
     * "真正的正文被截断掉"。
     */
    private String extractText(String html, String baseUrl) {
        if (html == null || html.isBlank()) {
            return null;
        }
        try {
            Document doc = Jsoup.parse(html, baseUrl == null ? "" : baseUrl);
            for (Element el : doc.select("script,style,nav,footer,aside,noscript,iframe,svg,form")) {
                el.remove();
            }
            Element body = doc.body();
            String text = body == null ? doc.text() : body.text();
            return text == null ? null : text.replaceAll("\\s{2,}", " ").trim();
        } catch (Exception e) {
            log.warn("HTML 解析失败，退化为纯文本剥离: {}", e.getMessage());
            return stripTags(html);
        }
    }

    /** 兜底：正则剥离标签（Jsoup 异常时使用，保证"尽量给模型可读文本"） */
    private String stripTags(String html) {
        String t = html.replaceAll("(?is)<script.*?</script>", " ")
                .replaceAll("(?is)<style.*?</style>", " ")
                .replaceAll("(?s)<[^>]+>", " ")
                .replaceAll("&nbsp;?", " ")
                .replaceAll("\\s{2,}", " ");
        return t.trim();
    }

    private int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    /** Resolve DeepSeek key: @Value -> env -> system property. */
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

    /**
     * Official DeepSeek Fetch: POST /v1/tools/fetch -> {title, content(Markdown)}.
     * Returns null when unavailable so the caller falls back to HTML scraping.
     */
    private ToolResult<String> fetchViaDeepSeek(String url, int limit) {
        String key = resolveDeepSeekKey();
        if (key == null || key.isBlank()) {
            return null;
        }
        try {
            java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("url", url);
            String body = com.discount.ai.common.util.JsonUtils.toJson(payload);
            java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder(
                            java.net.URI.create(resolveDeepSeekBase() + "/v1/tools/fetch"))
                    .timeout(java.time.Duration.ofSeconds(20))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer " + key.trim())
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(
                            body == null ? "{}" : body, StandardCharsets.UTF_8))
                    .build();
            java.net.http.HttpResponse<String> resp = HTTP.send(req,
                    java.net.http.HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("DeepSeek Fetch 非 2xx，改用 HTML 抓取: status={} url={}", resp.statusCode(), url);
                return null;
            }
            java.util.Map<String, Object> obj =
                    com.discount.ai.common.util.JsonUtils.toMap(resp.body());
            Object contentObj = obj == null ? null : obj.get("content");
            Object titleObj = obj == null ? null : obj.get("title");
            String content = contentObj == null ? null : String.valueOf(contentObj);
            String title = titleObj == null ? null : String.valueOf(titleObj);
            if (content == null || content.length() < MIN_USEFUL_CHARS) {
                log.info("DeepSeek Fetch 正文过短，改用 HTML 抓取: url={} len={}",
                        url, content == null ? 0 : content.length());
                return null;
            }
            boolean truncated = content.length() > limit;
            String out = truncated ? content.substring(0, limit) : content;
            String note = "来源：DeepSeek Fetch"
                    + (title == null || title.isBlank() ? "" : "；标题：" + title)
                    + (truncated ? "；正文较长，已截断到前 " + limit + " 字" : "")
                    + "；格式：Markdown";
            return ToolResult.ok(out, note);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.warn("DeepSeek Fetch 异常，改用 HTML 抓取: url={} reason={}", url, e.getMessage());
            return null;
        }
    }
}