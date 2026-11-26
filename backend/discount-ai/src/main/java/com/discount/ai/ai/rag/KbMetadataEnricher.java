package com.discount.ai.ai.rag;

import com.discount.ai.ai.config.AiProperties;
import com.discount.ai.common.constant.AiConstants;
import com.discount.ai.common.util.DateUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 元信息标注（见《开发设计文档》6.3.1 与 7.3.3）。
 *
 * <p><b>为什么这一步必须有校验</b>：元信息是检索过滤与"过期不命中"的唯一依据。
 * 如果某个分块缺了 {@code docType} 或 {@code effectiveTo}，它会在过滤查询里
 * 被静默漏掉（或错误命中），表现为"知识库明明有这条规则却检索不到"这类
 * 极难定位的问题。因此这里采取 <b>缺必填键即抛异常</b> 的策略，
 * 让 ETL 任务显式失败，而不是把脏数据写进向量库。
 */
@Slf4j
@Component
public class KbMetadataEnricher {

    private final AiProperties props;

    public KbMetadataEnricher(AiProperties props) {
        this.props = props;
    }

    /** 必填键：任何文档都必须具备 */
    private static final List<String> REQUIRED_COMMON = List.of(
            AiConstants.META_DOC_KEY, AiConstants.META_DOC_TYPE, AiConstants.META_VERSION,
            AiConstants.META_SOURCE_TABLE, AiConstants.META_TITLE, AiConstants.META_CHUNK_INDEX);

    /**
     * 为单个分块生成元信息。
     *
     * @param raw        原始文档
     * @param chunkIndex 分块序号
     * @param version    版本号（内容变化时递增，用于清理旧向量）
     */
    public Map<String, Object> enrich(KbRawDocument raw, int chunkIndex, int version) {
        // 先校验再进入 switch：docType 为 null 时 switch 会抛 NullPointerException，
        // 而调用方需要的是"必填键缺失"的可读异常（否则 ETL 日志里只有一句 NPE，无法定位）。
        if (isBlank(raw.docType())) {
            throw new IllegalStateException(
                    "元信息标注失败：docType 为必填项但为空（docKey=" + raw.docKey() + "）。"
                            + "缺少该键会导致类型过滤失效，因此中止本次 ETL。");
        }

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put(AiConstants.META_DOC_KEY, raw.docKey());
        meta.put(AiConstants.META_DOC_TYPE, raw.docType());
        meta.put(AiConstants.META_VERSION, version);
        meta.put(AiConstants.META_SOURCE_TABLE, raw.sourceTable() == null ? "" : raw.sourceTable());
        meta.put(AiConstants.META_TITLE, raw.title());
        meta.put(AiConstants.META_CHUNK_INDEX, chunkIndex);

        switch (raw.docType()) {
            case AiConstants.DOC_TYPE_PROMOTION, AiConstants.DOC_TYPE_COUPON -> {
                meta.put(AiConstants.META_PROMO_TYPE, raw.promoType());
                meta.put(AiConstants.META_STACKABLE, raw.stackable());
                meta.put(AiConstants.META_EFFECTIVE_FROM, DateUtils.iso(raw.effectiveFrom()));
                meta.put(AiConstants.META_EFFECTIVE_TO, DateUtils.iso(raw.effectiveTo()));
            }
            case AiConstants.DOC_TYPE_PRODUCT -> {
                if (raw.categoryId() != null) {
                    meta.put(AiConstants.META_CATEGORY_ID, raw.categoryId());
                }
                if (raw.brand() != null) {
                    meta.put(AiConstants.META_BRAND, raw.brand());
                }
                if (raw.price() != null) {
                    meta.put(AiConstants.META_PRICE, raw.price().doubleValue());
                }
                // 商品无过期概念，但显式写入哨兵值：见下方 alwaysPutEffectiveTo 的说明
                putSentinelEffectiveTo(meta, raw);
            }
            default -> putSentinelEffectiveTo(meta, raw);
        }
        validate(meta, raw);
        return meta;
    }

    /**
     * 为"无过期概念"的文档写入哨兵有效期。
     *
     * <p><b>为什么需要</b>：检索侧要用元信息过滤掉过期内容，而 Spring AI 的可移植过滤语法
     * <b>不支持</b> {@code field == null} 或 {@code ||} 跨字段判空
     * （实测报 {@code no viable alternative at input 'null'}）。
     * 因此统一约定：<b>每个文档都有 effectiveTo</b>，无过期概念者用远未来时间作哨兵。
     * 这样检索侧只需一条可移植表达式
     * {@code effectiveTo >= '<now>'}，既能排除过期优惠，又不会误伤商品与政策文档。
     */
    private void putSentinelEffectiveTo(Map<String, Object> meta, KbRawDocument raw) {
        if (raw.effectiveTo() != null) {
            meta.put(AiConstants.META_EFFECTIVE_TO, DateUtils.iso(raw.effectiveTo()));
        } else {
            meta.put(AiConstants.META_EFFECTIVE_TO, SENTINEL_EFFECTIVE_TO);
        }
    }

    /** 哨兵有效期：远未来，语义为"永不过期" */
    public static final String SENTINEL_EFFECTIVE_TO = "9999-12-31T23:59:59";

    /** 把内容与元信息组装成 Spring AI 的 Document */
    public Document toDocument(KbRawDocument raw, String chunkContent, int chunkIndex, int version) {
        return new Document(chunkContent, enrich(raw, chunkIndex, version));
    }

    private void validate(Map<String, Object> meta, KbRawDocument raw) {
        List<String> missing = new ArrayList<>();
        for (String key : REQUIRED_COMMON) {
            if (isBlank(meta.get(key))) {
                missing.add(key);
            }
        }
        // 优惠类文档的额外必填项：决定"过期不命中"能否生效
        if (AiConstants.DOC_TYPE_PROMOTION.equals(raw.docType())
                || AiConstants.DOC_TYPE_COUPON.equals(raw.docType())) {
            if (isBlank(meta.get(AiConstants.META_EFFECTIVE_TO))) {
                missing.add(AiConstants.META_EFFECTIVE_TO);
            }
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException(
                    "元信息标注不合格，缺少必填键 " + missing + "（docKey=" + raw.docKey() + "）。"
                            + "缺少这些键会导致过滤检索静默漏掉该文档，因此中止本次 ETL。");
        }
    }

    private boolean isBlank(Object v) {
        return v == null || String.valueOf(v).isBlank();
    }

    public int chunkSize() {
        return props.getRag().getChunkSize();
    }

    public int minChunkSizeChars() {
        return props.getRag().getMinChunkSizeChars();
    }

    public int chunkOverlap() {
        return props.getRag().getChunkOverlap();
    }
}
