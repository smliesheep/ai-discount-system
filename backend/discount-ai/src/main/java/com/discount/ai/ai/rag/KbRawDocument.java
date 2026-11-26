package com.discount.ai.ai.rag;

import java.time.LocalDateTime;

/**
 * 待向量化的原始文档（ETL 的中间表示）。
 *
 * <p>把"业务实体 → 可检索正文 + 结构化元信息"的映射收敛成这个记录，
 * 好处是 ETL 主流程与具体数据源解耦：新增一种数据源只需新增一个转换方法。
 */
public record KbRawDocument(
        /** 业务唯一键，如 promotion:12 / product:3 / policy:aftersale */
        String docKey,
        String title,
        /** PROMOTION / COUPON / PRODUCT / POLICY / MANUAL */
        String docType,
        String sourceTable,
        Long sourceId,
        String content,
        /** 优惠类必填，用于"过期不命中" */
        LocalDateTime effectiveFrom,
        LocalDateTime effectiveTo,
        /** 仅优惠类使用 */
        String promoType,
        Boolean stackable,
        Integer priority,
        /** 仅商品类使用 */
        Long categoryId,
        String brand,
        java.math.BigDecimal price
) {
}
