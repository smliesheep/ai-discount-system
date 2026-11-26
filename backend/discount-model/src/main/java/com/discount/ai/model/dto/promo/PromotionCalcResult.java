package com.discount.ai.model.dto.promo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/**
 * 优惠计算结果：含最优方案、每一步计算过程与不适用原因。
 * "给出计算过程"是可解释性的要求，也是验收用例的断言对象。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PromotionCalcResult implements Serializable {

    /** 优惠前总额 */
    private BigDecimal originalAmount;

    /** 采用的最优方案名称：叠加组合 / 某张券名 / "无可用优惠" */
    private String bestPlan;

    /** 是否使用了叠加组合 */
    private Boolean stacked;

    /** 最终实付 */
    private BigDecimal finalAmount;

    /** 累计优惠金额 */
    private BigDecimal discountAmount;

    /** 计算过程（人类可读，逐步） */
    private List<String> steps;

    /** 参与计算的券名 */
    private List<String> appliedCoupons;

    /** 因未达门槛/不适用而跳过的券及原因 */
    private List<String> skipped;
}
