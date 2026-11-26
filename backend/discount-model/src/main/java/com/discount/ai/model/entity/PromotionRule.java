package com.discount.ai.model.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 优惠规则 promotion_rule（RAG ETL 抽取源） */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("promotion_rule")
public class PromotionRule extends BaseEntity {

    private String name;
    /** FULL_REDUCE / DISCOUNT / CASH / NEW_USER */
    private String type;
    /** 门槛金额 */
    private BigDecimal threshold;
    /** 减免额，或折扣率（如 0.80） */
    private BigDecimal discountValue;
    /** 1 可叠加 0 不可叠加 */
    private Integer stackable;
    /** 叠加计算顺序（小者先算） */
    private Integer priority;
    /** 适用范围 JSON */
    private String scopeJson;
    private LocalDateTime effectiveFrom;
    private LocalDateTime effectiveTo;
    /** 1 启用 0 停用 */
    private Integer status;
    private Long createdBy;
}
