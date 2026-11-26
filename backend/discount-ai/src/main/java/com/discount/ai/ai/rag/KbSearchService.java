package com.discount.ai.ai.rag;

import com.discount.ai.ai.config.AiProperties;
import com.discount.ai.common.util.DateUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 知识库检索测试服务（见《开发设计文档》8.2.6 第 41 条）。
 *
 * <p><b>存在的意义</b>：RAG 效果不理想时，最常见的问题是"不知道检索到底命中了什么"。
 * 这个接口把每次检索的原始结果（分数、内容、元信息、是否过期）直接暴露给管理端，
 * 从而可以快速区分三类问题：
 * <ol>
 *   <li>知识没进库（结果为空）→ 查 ETL；</li>
 *   <li>进了库但没召回（分数低/排序不对）→ 调 topK 与阈值，或改分块策略；</li>
 *   <li>召回了过期内容 → 检查 effectiveTo 过滤是否生效。</li>
 * </ol>
 *
 * <p><b>降级</b>：未配置 Embedding Provider 时 {@link VectorStore} 不存在，
 * 此时返回明确的"未启用"提示而不是抛异常——管理端页面应当能正常打开并解释原因。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KbSearchService {

    private final ObjectProvider<VectorStore> vectorStoreProvider;
    private final AiProperties props;

    /**
     * 向量检索。
     *
     * @param query   查询语句
     * @param topK    返回条数；为空用配置默认值
     * @param filter  元信息过滤表达式（Spring AI 可移植过滤语法，如 {@code docType == 'PROMOTION'}）；
     *                为空时自动附加"仅未过期"条件，避免把过期优惠召回给用户
     * @param threshold 相似度阈值；为空用配置默认值。供管理端排查用：
     *                设为 0 可看到"全部候选及其实分数"，从而判断是"没召回"还是"分数不够被过滤"
     */
    public SearchOutcome search(String query, Integer topK, String filter, Double threshold) {
        if (query == null || query.isBlank()) {
            return SearchOutcome.disabled("查询语句不能为空");
        }
        VectorStore vectorStore = vectorStoreProvider.getIfAvailable();
        if (vectorStore == null) {
            return SearchOutcome.disabled(
                    "向量检索未启用（未配置 Embedding Provider）。"
                            + "请设置 DASHSCOPE_API_KEY 并令 app.provider.embedding=qwen 后重启。");
        }

        int k = (topK == null || topK <= 0) ? props.getRag().getTopK() : Math.min(topK, 50);
        double th = (threshold == null) ? props.getRag().getSimilarityThreshold() : threshold;
        String effectiveFilter = (filter == null || filter.isBlank()) ? defaultFilter() : filter;

        long start = System.currentTimeMillis();
        try {
            SearchRequest request = SearchRequest.builder()
                    .query(query)
                    .topK(k)
                    .similarityThreshold(th)
                    .filterExpression(effectiveFilter)
                    .build();

            List<Document> docs = vectorStore.similaritySearch(request);
            int cost = (int) (System.currentTimeMillis() - start);

            List<Map<String, Object>> items = new ArrayList<>();
            for (Document d : docs) {
                items.add(toView(d));
            }
            log.info("知识库检索完成 query='{}' topK={} threshold={} filter='{}' 命中={} 耗时={}ms",
                    abbreviate(query), k, th, effectiveFilter, items.size(), cost);

            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("query", query);
            meta.put("topK", k);
            meta.put("similarityThreshold", th);
            meta.put("filter", effectiveFilter);
            meta.put("hitCount", items.size());
            meta.put("costMs", cost);
            return new SearchOutcome(true, null, meta, items);
        } catch (Exception e) {
            log.error("知识库检索失败 query='{}': {}", abbreviate(query), e.getMessage(), e);
            return SearchOutcome.disabled("检索失败：" + e.getMessage());
        }
    }

    /**
     * 默认过滤：只查未过期的内容。
     *
     * <p>依赖 {@code KbMetadataEnricher} 的约定：<b>每个文档都有 {@code effectiveTo}</b>
     * （无过期概念者写哨兵值 {@code 9999-12-31T23:59:59}）。
     * 因此这里只需一条可移植表达式即可排除过期优惠，同时不误伤商品与政策文档。
     *
     * <p>注意：Spring AI 的可移植过滤语法<b>不支持</b> {@code field == null}，
     * 也不支持跨字段 {@code ||}（实测报 {@code no viable alternative at input 'null'}），
     * 所以不能写 "effectiveTo == null || effectiveTo >= now"。
     */
    private String defaultFilter() {
        return "effectiveTo >= '" + DateUtils.iso(LocalDateTime.now()) + "'";
    }

    private Map<String, Object> toView(Document d) {
        Map<String, Object> metadata = d.getMetadata() == null ? Map.of() : d.getMetadata();
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("vectorId", d.getId());
        item.put("score", d.getScore());           // 余弦相似度，越接近 1 越相关
        item.put("content", d.getText());
        item.put("docKey", metadata.get("docKey"));
        item.put("docType", metadata.get("docType"));
        item.put("title", metadata.get("title"));
        item.put("chunkIndex", metadata.get("chunkIndex"));
        item.put("version", metadata.get("version"));
        item.put("effectiveFrom", metadata.get("effectiveFrom"));
        item.put("effectiveTo", metadata.get("effectiveTo"));
        // 显式给出版本有效性与是否过期，便于人工核对"过期不命中"是否真的生效
        item.put("expired", isExpired(metadata.get("effectiveTo")));
        item.put("metadata", metadata);
        return item;
    }

    private boolean isExpired(Object effectiveTo) {
        if (effectiveTo == null) {
            return false;
        }
        LocalDateTime end = DateUtils.parseIso(String.valueOf(effectiveTo));
        return end != null && end.isBefore(LocalDateTime.now());
    }

    private String abbreviate(String s) {
        return s.length() <= 60 ? s : s.substring(0, 60) + "...";
    }

    /**
     * 检索结果。
     *
     * @param enabled 检索能力是否可用
     * @param message 不可用原因（enabled=false 时有值）
     * @param meta    本次检索参数与统计
     * @param items   命中的文档视图
     */
    public record SearchOutcome(boolean enabled, String message,
                                Map<String, Object> meta, List<Map<String, Object>> items) {
        static SearchOutcome disabled(String message) {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("hitCount", 0);
            return new SearchOutcome(false, message, meta, List.of());
        }
    }
}
