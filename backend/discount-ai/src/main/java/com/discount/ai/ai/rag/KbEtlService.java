package com.discount.ai.ai.rag;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.discount.ai.ai.config.AiProperties;
import com.discount.ai.common.constant.AiConstants;
import com.discount.ai.common.util.HashUtils;
import com.discount.ai.dao.mapper.AiEtlJobMapper;
import com.discount.ai.dao.mapper.AiKbChunkMapper;
import com.discount.ai.dao.mapper.AiKbDocumentMapper;
import com.discount.ai.dao.mapper.CouponTemplateMapper;
import com.discount.ai.dao.mapper.ProductCategoryMapper;
import com.discount.ai.dao.mapper.ProductMapper;
import com.discount.ai.dao.mapper.PromotionRuleMapper;
import com.discount.ai.model.entity.AiEtlJob;
import com.discount.ai.model.entity.AiKbChunk;
import com.discount.ai.model.entity.AiKbDocument;
import com.discount.ai.model.entity.CouponTemplate;
import com.discount.ai.model.entity.Product;
import com.discount.ai.model.entity.ProductCategory;
import com.discount.ai.model.entity.PromotionRule;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 知识库 ETL（见《开发设计文档》7.3.2）。
 *
 * <p><b>五阶段流水线</b>：
 * <pre>
 *   Extract   ← 增量水位（上次成功任务的最大 update_time）从 MySQL 抽取
 *   Transform ← 组装可读正文 + TokenTextSplitter 分块
 *   Metadata  ← KbMetadataEnricher 打标（缺必填键即失败）
 *   Embedding ← EmbeddingModel 批量向量化（由 VectorStore.add 内部完成）
 *   Load      ← 先按 docKey 删旧向量，再写入；最后更新任务统计与水位
 * </pre>
 *
 * <p><b>幂等（矩阵 S3-2）</b>：以 {@code content_hash} 判断内容是否变化。
 * 未变化则跳过，因此连续执行两次 FULL ETL，第二次的 {@code docInserted=0}
 * 且向量库行数不变。
 *
 * <p><b>降级</b>：未配置 Embedding Provider 时 {@link VectorStore} 不存在，
 * 此时 ETL 只做"抽取 + 分块 + 元信息"并落 MySQL，明确报告向量化被跳过，
 * 而不是抛异常或写入错误状态——这样用户在补上 Key 之后可以一键补跑。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KbEtlService {

    private final PromotionRuleMapper promotionRuleMapper;
    private final CouponTemplateMapper couponTemplateMapper;
    private final ProductMapper productMapper;
    private final ProductCategoryMapper categoryMapper;
    private final AiKbDocumentMapper documentMapper;
    private final AiKbChunkMapper chunkMapper;
    private final AiEtlJobMapper jobMapper;
    private final KbMetadataEnricher enricher;
    private final AiProperties props;
    /** VectorStore 可能不存在（无 Embedding Provider），因此用 ObjectProvider 延迟获取 */
    private final ObjectProvider<VectorStore> vectorStoreProvider;

    // ========================================================================
    // 对外入口
    // ========================================================================

    /** 全量重建：忽略水位，抽取全部业务数据 */
    public EtlResult runFull(Long triggerBy) {
        return run(AiConstants.ETL_FULL, triggerBy, null);
    }

    /** 增量：从上次成功任务的水位开始 */
    public EtlResult runIncremental(Long triggerBy) {
        return run(AiConstants.ETL_INCREMENTAL, triggerBy, lastSuccessWatermark());
    }

    /** 兼容 Controller 的反射调用：按字符串类型分发 */
    public EtlResult run(String type, Long triggerBy) {
        return AiConstants.ETL_FULL.equalsIgnoreCase(type) ? runFull(triggerBy) : runIncremental(triggerBy);
    }

    // ========================================================================
    // 主流程
    // ========================================================================

    public EtlResult run(String jobType, Long triggerBy, LocalDateTime from) {
        LocalDateTime startTime = LocalDateTime.now();
        AiEtlJob job = new AiEtlJob();
        job.setJobType(jobType);
        job.setTriggerBy(triggerBy);
        job.setStatus(AiConstants.ETL_STATUS_RUNNING);
        job.setWatermarkFrom(from);
        job.setWatermarkTo(startTime);
        job.setDocTotal(0);
        job.setDocInserted(0);
        job.setDocUpdated(0);
        job.setChunkTotal(0);
        job.setStartTime(startTime);
        jobMapper.insert(job);

        int inserted = 0;
        int updated = 0;
        int chunks = 0;
        boolean vectorAvailable = vectorStoreProvider.getIfAvailable() != null;

        try {
            List<KbRawDocument> raws = extract(from);
            log.info("ETL[{}] 抽取到 {} 篇文档（水位 from={}）", jobType, raws.size(), from);

            // 注：Spring AI 1.0.1 的 TokenTextSplitter 没有 "chunkOverlap" 配置项
            //（分块边界由内部按句/段落对齐处理），因此 app.ai.rag.chunk-overlap 仅作文档记录。
            TokenTextSplitter splitter = TokenTextSplitter.builder()
                    .withChunkSize(enricher.chunkSize())
                    .withMinChunkSizeChars(enricher.minChunkSizeChars())
                    .withMinChunkLengthToEmbed(5)
                    .withMaxNumChunks(10000)
                    .withKeepSeparator(true)
                    .build();

            for (KbRawDocument raw : raws) {
                String hash = contentFingerprint(raw);
                AiKbDocument exist = documentMapper.selectOne(Wrappers.<AiKbDocument>lambdaQuery()
                        .eq(AiKbDocument::getDocKey, raw.docKey())
                        .last("LIMIT 1"));

                // 幂等：内容未变且已成功向量化 -> 跳过
                boolean unchanged = exist != null
                        && hash.equals(exist.getContentHash())
                        && "SUCCESS".equals(exist.getEmbedStatus());
                if (unchanged) {
                    continue;
                }

                int version = (exist == null || exist.getVersion() == null) ? 1 : exist.getVersion() + 1;

                // 先删旧版本向量（避免新旧版本同时被检索命中）
                if (vectorAvailable) {
                    deleteVectorsByDocKey(raw.docKey());
                }

                List<Document> docs = buildDocuments(raw, splitter, version);
                if (vectorAvailable && !docs.isEmpty()) {
                    vectorStore().add(docs);
                }

                persistDocumentAndChunks(raw, docs, version, hash, exist, vectorAvailable);
                if (exist == null) {
                    inserted++;
                } else {
                    updated++;
                }
                chunks += docs.size();
            }

            finishSuccess(job, raws.size(), inserted, updated, chunks, startTime);
            EtlResult result = new EtlResult(job.getId(), jobType, raws.size(), inserted, updated, chunks,
                    vectorAvailable, vectorAvailable ? "向量化完成" : "已跳过向量化（未配置 Embedding Provider）");
            log.info("ETL[{}] 完成: 抽取={} 新增={} 更新={} 分块={} 向量化={}",
                    jobType, raws.size(), inserted, updated, chunks, vectorAvailable);
            return result;

        } catch (Exception e) {
            log.error("ETL[{}] 失败: {}", jobType, e.getMessage(), e);
            job.setStatus(AiConstants.ETL_STATUS_FAILED);
            job.setErrorMsg(truncate(e.getMessage(), 1000));
            job.setEndTime(LocalDateTime.now());
            job.setDurationMs(System.currentTimeMillis() - startTime.atZone(java.time.ZoneId.systemDefault())
                    .toInstant().toEpochMilli());
            jobMapper.updateById(job);
            throw new IllegalStateException("ETL 执行失败: " + e.getMessage(), e);
        }
    }

    // ========================================================================
    // Extract：业务表 -> KbRawDocument
    // ========================================================================

    private List<KbRawDocument> extract(LocalDateTime from) {
        List<KbRawDocument> list = new ArrayList<>();
        list.addAll(extractPromotions(from));
        list.addAll(extractCouponTemplates(from));
        list.addAll(extractProducts(from));
        // 人工上传/政策类文档：内容已存在 ai_kb_document，只要尚未成功向量化就纳入
        list.addAll(extractManualDocuments());
        return list;
    }

    private List<KbRawDocument> extractPromotions(LocalDateTime from) {
        var w = Wrappers.<PromotionRule>lambdaQuery().eq(PromotionRule::getStatus, 1);
        if (from != null) {
            w.gt(PromotionRule::getUpdateTime, from);
        }
        List<PromotionRule> rules = promotionRuleMapper.selectList(w);
        Map<Long, String> categoryNames = categoryNameMap();

        List<KbRawDocument> out = new ArrayList<>();
        for (PromotionRule r : rules) {
            String scope = describeScope(r, categoryNames);
            String content = """
                    优惠名称：%s
                    优惠类型：%s
                    使用门槛：订单商品总额需满 %s 元
                    优惠内容：%s
                    是否可与其他优惠叠加：%s
                    适用品类：%s
                    生效时间：%s 至 %s
                    叠加计算优先级：%d（数值小者先计算）
                    规则说明：该优惠在订单满足门槛时生效。若标记为"可以"叠加，
                    则与其他可叠加的优惠按优先级从小到大依次计算；若标记为"不可以"，
                    则只能单独使用，不能与任何其他优惠同时使用。
                    当存在多种可用组合时，系统自动选择对用户最有利（实付最低）的方案。
                    """.formatted(
                    r.getName(), promoTypeDesc(r.getType()), money(r.getThreshold()),
                    promoValueDesc(r), r.getStackable() != null && r.getStackable() == 1 ? "可以" : "不可以",
                    scope, fmt(r.getEffectiveFrom()), fmt(r.getEffectiveTo()),
                    r.getPriority() == null ? 0 : r.getPriority());

            out.add(new KbRawDocument("promotion:" + r.getId(), r.getName(),
                    AiConstants.DOC_TYPE_PROMOTION, "promotion_rule", r.getId(), content,
                    r.getEffectiveFrom(), r.getEffectiveTo(), r.getType(),
                    r.getStackable() != null && r.getStackable() == 1,
                    r.getPriority(), null, null, null));
        }
        return out;
    }

    private List<KbRawDocument> extractCouponTemplates(LocalDateTime from) {
        var w = Wrappers.<CouponTemplate>lambdaQuery().eq(CouponTemplate::getStatus, 1);
        if (from != null) {
            w.gt(CouponTemplate::getUpdateTime, from);
        }
        List<CouponTemplate> templates = couponTemplateMapper.selectList(w);
        List<KbRawDocument> out = new ArrayList<>();
        for (CouponTemplate t : templates) {
            PromotionRule rule = t.getPromotionId() == null ? null
                    : promotionRuleMapper.selectById(t.getPromotionId());
            String content = """
                    优惠券名称：%s
                    对应优惠规则：%s
                    领取后有效天数：%d 天
                    每人限领：%d 张
                    发放总量：%s
                    生效时间：%s 至 %s
                    使用方式：在结算页选择该券并提交订单即可抵扣；每张券只能使用一次，
                    未使用的券在有效期结束后自动过期。优惠券不找零、不兑现、不可转赠。
                    """.formatted(
                    t.getTitle(),
                    rule == null ? "见对应优惠规则" : rule.getName(),
                    t.getValidDays() == null ? 30 : t.getValidDays(),
                    t.getPerUserLimit() == null ? 1 : t.getPerUserLimit(),
                    t.getTotalCount() == null || t.getTotalCount() == 0 ? "不限" : t.getTotalCount() + " 张",
                    fmt(t.getEffectiveFrom()), fmt(t.getEffectiveTo()));

            out.add(new KbRawDocument("couponTemplate:" + t.getId(), t.getTitle(),
                    AiConstants.DOC_TYPE_COUPON, "coupon_template", t.getId(), content,
                    t.getEffectiveFrom(), t.getEffectiveTo(),
                    rule == null ? null : rule.getType(),
                    rule != null && rule.getStackable() != null && rule.getStackable() == 1,
                    rule == null ? null : rule.getPriority(), null, null, null));
        }
        return out;
    }

    private List<KbRawDocument> extractProducts(LocalDateTime from) {
        var w = Wrappers.<Product>lambdaQuery().eq(Product::getStatus, 1);
        if (from != null) {
            w.gt(Product::getUpdateTime, from);
        }
        List<Product> products = productMapper.selectList(w);
        Map<Long, String> categoryNames = categoryNameMap();

        List<KbRawDocument> out = new ArrayList<>();
        for (Product p : products) {
            String categoryName = categoryNames.getOrDefault(p.getCategoryId(), "未分类");
            String content = """
                    商品名称：%s
                    品牌：%s
                    产地：%s
                    所属类目：%s
                    售价：%s 元
                    库存：%d 件
                    标签：%s
                    商品描述：%s
                    """.formatted(
                    p.getTitle(),
                    blankTo(p.getBrand(), "未标注"),
                    blankTo(p.getOrigin(), "未标注"),
                    categoryName,
                    money(p.getPrice()),
                    p.getStock() == null ? 0 : p.getStock(),
                    blankTo(p.getTags(), "无"),
                    blankTo(p.getDescription(), "暂无描述"));

            out.add(new KbRawDocument("product:" + p.getId(), p.getTitle(),
                    AiConstants.DOC_TYPE_PRODUCT, "product", p.getId(), content,
                    null, null, null, null, null,
                    p.getCategoryId(), p.getBrand(), p.getPrice()));
        }
        return out;
    }

    /** 人工上传与政策类文档：直接从 ai_kb_document 读取未成功向量化或内容变化的记录 */
    private List<KbRawDocument> extractManualDocuments() {
        List<AiKbDocument> docs = documentMapper.selectList(Wrappers.<AiKbDocument>lambdaQuery()
                .in(AiKbDocument::getSourceType, "MANUAL")
                .ne(AiKbDocument::getEmbedStatus, "SUCCESS"));
        List<KbRawDocument> out = new ArrayList<>();
        for (AiKbDocument d : docs) {
            // sourceTable 是元信息的必填键（用于溯源），人工文档没有来源表，
            // 用 "manual" 占位而不是留空——留空会被校验器拒绝，导致整次 ETL 失败。
            String sourceTable = (d.getSourceTable() == null || d.getSourceTable().isBlank())
                    ? "manual" : d.getSourceTable();
            out.add(new KbRawDocument(d.getDocKey(), d.getTitle(), d.getDocType(),
                    sourceTable, d.getSourceId(), d.getContent(),
                    d.getEffectiveFrom(), d.getEffectiveTo(),
                    null, null, null, null, null, null));
        }
        return out;
    }

    // ========================================================================
    // Transform + Metadata：分块并打标
    // ========================================================================

    /**
     * 内容指纹：正文 + <b>元信息结构版本</b>。
     *
     * <p><b>为什么要把元信息版本算进来</b>：幂等判断原本只看正文哈希，
     * 结果是"正文没变但元信息规范变了"时，旧向量会被一直跳过、永远不重建。
     * 实测踩过：给非优惠文档补 {@code effectiveTo} 哨兵值后，
     * FULL 重建仍报 {@code docUpdated:0}，库里留着一批缺该键的旧向量，
     * 而新的检索过滤条件依赖该键，直接导致检索命中 0 条——现象是"知识库明明有数据却搜不到"。
     *
     * <p>因此把 {@code METADATA_SCHEMA_VERSION} 纳入指纹：
     * 规范一旦调整，只需递增该常量，下次 ETL 会自动重建全部向量。
     */
    private String contentFingerprint(KbRawDocument raw) {
        return HashUtils.sha256(METADATA_SCHEMA_VERSION + "\u0000" + raw.content());
    }

    /**
     * 元信息结构版本。修改 {@code KbMetadataEnricher} 的键结构时必须递增，
     * 否则已入库的旧向量不会重建（见 {@link #contentFingerprint}）。
     * 版本历史：1 = 初版；2 = 为所有文档补齐 {@code effectiveTo}（哨兵值）。
     */
    private static final int METADATA_SCHEMA_VERSION = 2;

    private List<Document> buildDocuments(KbRawDocument raw, TokenTextSplitter splitter, int version) {
        Document base = new Document(raw.content());
        List<Document> split = splitter.split(base);
        if (split.isEmpty()) {
            split = List.of(base);
        }
        List<Document> out = new ArrayList<>(split.size());
        for (int i = 0; i < split.size(); i++) {
            String chunkText = split.get(i).getText();
            // 每个分块都带完整元信息（含 title，便于检索结果直接展示来源）
            out.add(enricher.toDocument(raw, chunkText, i, version));
        }
        return out;
    }

    // ========================================================================
    // Load：落 MySQL + 删旧向量
    // ========================================================================

    private void persistDocumentAndChunks(KbRawDocument raw, List<Document> docs, int version,
                                          String hash, AiKbDocument exist, boolean vectorAvailable) {
        AiKbDocument doc = exist == null ? new AiKbDocument() : exist;
        doc.setDocKey(raw.docKey());
        doc.setTitle(raw.title());
        doc.setDocType(raw.docType());
        doc.setSourceType(vectorAvailable ? "MYSQL_ETL" : "MYSQL_ETL");
        doc.setSourceTable(raw.sourceTable());
        doc.setSourceId(raw.sourceId());
        doc.setContent(raw.content());
        doc.setVersion(version);
        doc.setContentHash(hash);
        doc.setChunkCount(docs.size());
        doc.setEmbedStatus(vectorAvailable ? "SUCCESS" : "PENDING");
        doc.setEffectiveFrom(raw.effectiveFrom());
        doc.setEffectiveTo(raw.effectiveTo());

        if (exist == null) {
            documentMapper.insert(doc);
        } else {
            documentMapper.updateById(doc);
            // 版本变化后旧分块已失效，先清再写，避免分块数与实际不一致
            chunkMapper.delete(Wrappers.<AiKbChunk>lambdaQuery()
                    .eq(AiKbChunk::getDocumentId, doc.getId()));
        }

        for (int i = 0; i < docs.size(); i++) {
            Document d = docs.get(i);
            AiKbChunk chunk = new AiKbChunk();
            chunk.setDocumentId(doc.getId());
            chunk.setChunkIndex(i);
            chunk.setContent(d.getText());
            chunk.setVectorId(d.getId());
            chunk.setMetadata(com.discount.ai.common.util.JsonUtils.toJson(d.getMetadata()));
            chunkMapper.insert(chunk);
        }
    }

    /**
     * 按 docKey 删除该文档的所有旧向量。
     *
     * <p>过滤表达式遵循 Spring AI 的可移植过滤语法；
     * 删除失败只告警——旧向量残留会导致"旧版本仍被检索到"，
     * 但不应该让整个 ETL 任务失败（新版本已写入，下次 ETL 会再次尝试清理）。
     */
    private void deleteVectorsByDocKey(String docKey) {
        try {
            VectorStore vs = vectorStoreProvider.getIfAvailable();
            if (vs != null) {
                vs.delete("docKey == '" + docKey + "'");
            }
        } catch (Exception e) {
            log.warn("清理旧向量失败 docKey={}: {}", docKey, e.getMessage());
        }
    }

    private void finishSuccess(AiEtlJob job, int total, int inserted, int updated, int chunks,
                               LocalDateTime startTime) {
        LocalDateTime end = LocalDateTime.now();
        job.setStatus(AiConstants.ETL_STATUS_SUCCESS);
        job.setDocTotal(total);
        job.setDocInserted(inserted);
        job.setDocUpdated(updated);
        job.setChunkTotal(chunks);
        job.setEndTime(end);
        job.setDurationMs(java.time.Duration.between(startTime, end).toMillis());
        jobMapper.updateById(job);
    }

    private LocalDateTime lastSuccessWatermark() {
        AiEtlJob last = jobMapper.selectOne(Wrappers.<AiEtlJob>lambdaQuery()
                .eq(AiEtlJob::getStatus, AiConstants.ETL_STATUS_SUCCESS)
                .orderByDesc(AiEtlJob::getStartTime)
                .last("LIMIT 1"));
        return last == null ? null : last.getWatermarkTo();
    }

    // ========================================================================
    // 辅助
    // ========================================================================

    private VectorStore vectorStore() {
        VectorStore vs = vectorStoreProvider.getIfAvailable();
        if (vs == null) {
            throw new IllegalStateException("VectorStore 未装配（缺少 Embedding Provider）");
        }
        return vs;
    }

    private Map<Long, String> categoryNameMap() {
        return categoryMapper.selectList(null).stream()
                .filter(c -> c.getId() != null && c.getName() != null)
                .collect(Collectors.toMap(ProductCategory::getId, ProductCategory::getName, (a, b) -> a,
                        HashMap::new));
    }

    /** 把 scope_json 里的 categoryIds 翻译成类目名，便于模型与用户直接理解 */
    private String describeScope(PromotionRule rule, Map<Long, String> categoryNames) {
        if (rule.getScopeJson() == null || rule.getScopeJson().isBlank()) {
            return "全场通用";
        }
        Map<String, Object> scope = com.discount.ai.common.util.JsonUtils.toMap(rule.getScopeJson());
        if (scope == null) {
            return "全场通用";
        }
        Object ids = scope.get("categoryIds");
        if (!(ids instanceof List<?> list) || list.isEmpty()) {
            return "全场通用";
        }
        Set<Long> idSet = list.stream()
                .map(o -> {
                    try {
                        return Long.valueOf(String.valueOf(o));
                    } catch (NumberFormatException e) {
                        return null;
                    }
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        String names = idSet.stream()
                .map(id -> categoryNames.getOrDefault(id, "类目" + id))
                .collect(Collectors.joining("、"));
        return names.isEmpty() ? "全场通用" : names;
    }

    private String promoTypeDesc(String type) {
        if (type == null) {
            return "优惠";
        }
        return switch (type) {
            case "FULL_REDUCE" -> "满减";
            case "DISCOUNT" -> "折扣";
            case "CASH" -> "立减";
            case "NEW_USER" -> "新客专享";
            default -> type;
        };
    }

    private String promoValueDesc(PromotionRule r) {
        if (r.getType() == null) {
            return "见规则说明";
        }
        return switch (r.getType()) {
            case "DISCOUNT" -> {
                java.math.BigDecimal rate = r.getDiscountValue();
                if (rate == null) {
                    yield "折扣";
                }
                java.math.BigDecimal zhe = rate.multiply(java.math.BigDecimal.TEN);
                yield "按 " + zhe.stripTrailingZeros().toPlainString() + " 折计算（实付 = 原价 × "
                        + rate.toPlainString() + "）";
            }
            default -> "立减 " + money(r.getDiscountValue()) + " 元";
        };
    }

    private String money(java.math.BigDecimal v) {
        return v == null ? "0.00" : v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private String fmt(LocalDateTime t) {
        if (t == null) {
            return "不限";
        }
        return t.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
    }

    private String blankTo(String v, String def) {
        return v == null || v.isBlank() ? def : v;
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }

    /** ETL 结果：既是接口返回体，也是日志与前端进度展示的数据来源 */
    public record EtlResult(Long jobId, String jobType, int docTotal, int docInserted,
                            int docUpdated, int chunkTotal, boolean vectorized, String note) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("jobId", jobId);
            m.put("jobType", jobType);
            m.put("docTotal", docTotal);
            m.put("docInserted", docInserted);
            m.put("docUpdated", docUpdated);
            m.put("chunkTotal", chunkTotal);
            m.put("vectorized", vectorized);
            m.put("note", note);
            return m;
        }
    }
}
