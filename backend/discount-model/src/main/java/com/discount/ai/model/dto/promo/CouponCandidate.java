package com.discount.ai.model.dto.promo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 候选优惠：供优惠计算与 AI 工具使用。
 *
 * <p>字段语义与 {@code promotion_rule} 表一致：
 * <ul>
 *   <li>{@code type}: FULL_REDUCE 满减 / DISCOUNT 折扣 / CASH 立减 / NEW_USER 新客</li>
 *   <li>{@code threshold}: 门槛金额</li>
 *   <li>{@code value}: 满减与立减为减免额；折扣为折扣率（如 0.80）</li>
 *   <li>{@code stackable}: 是否可与其他券叠加</li>
 *   <li>{@code priority}: 叠加计算顺序，小者先算</li>
 * </ul>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CouponCandidate implements Serializable {

    private Long id;
    private String name;
    private String type;
    private BigDecimal threshold;
    private BigDecimal value;
    private Boolean stackable;
    private Integer priority;
}
