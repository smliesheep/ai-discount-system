package com.discount.ai.model.dto.promo;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 优惠计算入参项：一个待计算金额的条目。
 * 供 {@code POST /api/coupon/calc} 与 {@code PromotionCalcTool} 共用。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PromotionCalcItem implements Serializable {

    /** 条目名称，如"自然堂补水保湿面霜 50g" */
    private String name;

    @NotNull(message = "不能为空")
    private BigDecimal amount;
}
