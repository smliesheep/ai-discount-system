package com.discount.ai.ai.rag;

import com.discount.ai.ai.config.AiProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 元信息标注单元测试（对应矩阵 S3-4 与文档 6.3.1）。
 *
 * <p>重点验证两件"错了会很难查"的事：
 * <ol>
 *   <li><b>缺必填键必须抛异常</b>：若静默写入脏数据，表现为"知识库有文档却检索不到"；</li>
 *   <li><b>所有文档都有 effectiveTo</b>（无过期概念者用哨兵值）：
 *       检索侧依赖该键做"过期不命中"过滤，而 Spring AI 过滤语法不支持 {@code null}。</li>
 * </ol>
 */
class KbMetadataEnricherTest {

    private KbMetadataEnricher enricher;

    @BeforeEach
    void setUp() {
        enricher = new KbMetadataEnricher(new AiProperties());
    }

    private KbRawDocument promotion() {
        return new KbRawDocument("promotion:1", "满300减50", "PROMOTION", "promotion_rule", 1L,
                "优惠正文", LocalDateTime.of(2025, 1, 1, 0, 0), LocalDateTime.of(2027, 12, 31, 23, 59),
                "FULL_REDUCE", true, 10, null, null, null);
    }

    private KbRawDocument product() {
        return new KbRawDocument("product:2", "紧致抗皱面霜", "PRODUCT", "product", 2L,
                "商品正文", null, null, null, null, null, 1L, "百雀羚", new BigDecimal("159.00"));
    }

    @Test
    @DisplayName("优惠文档：写入促销类型/可叠加/有效期等专属键")
    void promotionKeys() {
        Map<String, Object> meta = enricher.enrich(promotion(), 0, 1);

        assertEquals("promotion:1", meta.get("docKey"));
        assertEquals("PROMOTION", meta.get("docType"));
        assertEquals(1, meta.get("version"));
        assertEquals("promotion_rule", meta.get("sourceTable"));
        assertEquals("满300减50", meta.get("title"));
        assertEquals(0, meta.get("chunkIndex"));
        assertEquals("FULL_REDUCE", meta.get("promoType"));
        assertEquals(Boolean.TRUE, meta.get("stackable"));
        assertTrue(String.valueOf(meta.get("effectiveTo")).startsWith("2027-12-31"));
    }

    @Test
    @DisplayName("商品文档：写入类目/品牌/价格，且 effectiveTo 为哨兵值")
    void productKeys() {
        Map<String, Object> meta = enricher.enrich(product(), 0, 3);

        assertEquals(1L, meta.get("categoryId"));
        assertEquals("百雀羚", meta.get("brand"));
        assertEquals(159.00d, (Double) meta.get("price"), 0.001);
        assertEquals(KbMetadataEnricher.SENTINEL_EFFECTIVE_TO, meta.get("effectiveTo"),
                "无过期概念的商品也必须带 effectiveTo，否则检索侧过期过滤会把它一并滤掉");
    }

    @Test
    @DisplayName("政策类文档同样带哨兵有效期")
    void policyGetsSentinel() {
        KbRawDocument policy = new KbRawDocument("policy:aftersale", "售后政策", "POLICY", "manual", null,
                "正文", null, null, null, null, null, null, null, null);
        Map<String, Object> meta = enricher.enrich(policy, 2, 1);

        assertEquals(KbMetadataEnricher.SENTINEL_EFFECTIVE_TO, meta.get("effectiveTo"));
        assertEquals(2, meta.get("chunkIndex"), "分块序号必须原样写入，用于定位与去重");
    }

    @Test
    @DisplayName("docKey 缺失时抛异常（拒绝写入脏数据）")
    void missingDocKeyRejected() {
        KbRawDocument bad = new KbRawDocument(null, "标题", "PRODUCT", "product", 1L,
                "正文", null, null, null, null, null, null, null, null);
        assertThrows(IllegalStateException.class, () -> enricher.enrich(bad, 0, 1));
    }

    @Test
    @DisplayName("docType 缺失时抛异常")
    void missingDocTypeRejected() {
        KbRawDocument bad = new KbRawDocument("x:1", "标题", null, "product", 1L,
                "正文", null, null, null, null, null, null, null, null);
        assertThrows(IllegalStateException.class, () -> enricher.enrich(bad, 0, 1));
    }

    @Test
    @DisplayName("标题缺失时抛异常")
    void missingTitleRejected() {
        KbRawDocument bad = new KbRawDocument("x:1", null, "PRODUCT", "product", 1L,
                "正文", null, null, null, null, null, null, null, null);
        assertThrows(IllegalStateException.class, () -> enricher.enrich(bad, 0, 1));
    }

    @Test
    @DisplayName("异常信息应指出缺了哪些键，便于定位")
    void exceptionMessageIsActionable() {
        KbRawDocument bad = new KbRawDocument(null, null, "PRODUCT", "product", 1L,
                "正文", null, null, null, null, null, null, null, null);
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> enricher.enrich(bad, 0, 1));
        assertNotNull(e.getMessage());
        assertTrue(e.getMessage().contains("docKey"), "错误信息应列出缺失键，实际=" + e.getMessage());
        assertTrue(e.getMessage().contains("title"), "错误信息应列出缺失键，实际=" + e.getMessage());
    }

    @Test
    @DisplayName("分块参数来自配置")
    void chunkParamsFromConfig() {
        AiProperties props = new AiProperties();
        props.getRag().setChunkSize(500);
        props.getRag().setMinChunkSizeChars(200);
        KbMetadataEnricher custom = new KbMetadataEnricher(props);

        assertEquals(500, custom.chunkSize());
        assertEquals(200, custom.minChunkSizeChars());
    }
}
