package com.discount.ai.service.promotion;

import com.discount.ai.common.util.AmountUtils;
import com.discount.ai.model.dto.promo.CouponCandidate;
import com.discount.ai.model.dto.promo.PromotionCalcItem;
import com.discount.ai.model.dto.promo.PromotionCalcResult;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 优惠计算核心：纯静态、无 Spring 依赖、无数据库依赖，可直接单元测试。
 *
 * <p><b>职责</b>：给定若干待计算金额条目与候选优惠，算出对用户最有利的方案，
 * 并给出可解释的逐步计算过程与未适用原因。
 *
 * <p><b>计算规则</b>：
 * <ol>
 *   <li>{@code originalAmount} = 各条目金额之和（两位小数 HALF_UP）。</li>
 *   <li>仅 {@code threshold <= originalAmount} 的券为"适用"；其余进入 {@code skipped} 并说明差额。</li>
 *   <li>方案 A（叠加组合）：所有可叠加的适用券按 {@code priority} 升序依次作用于"当前金额"
 *       （满减/立减/新客为减法，折扣为乘法），每步结果不低于 0。</li>
 *   <li>方案 B（单张不可叠加券）：每张不可叠加的适用券各自单独作用于原价，取实付最低者。</li>
 *   <li>最终取 A、B 中实付更低者；金额相等时取 A（叠加）；但方案 A 若一张券都没用上
 *       （即可叠加券为空），则回退到方案 B 单券，使方案名保持可读。</li>
 * </ol>
 *
 * <p><b>金额约定</b>：全流程经 {@link AmountUtils} 保证两位小数 HALF_UP；任何一步都不低于 0，
 * 因此"券值大于金额"时实付为 0.00 而非负数。
 */
public final class PromotionCalculator {

    /** 满减类：直接从当前金额中减去券值 */
    private static final String TYPE_FULL_REDUCE = "FULL_REDUCE";
    /** 立减类：直接从当前金额中减去券值 */
    private static final String TYPE_CASH = "CASH";
    /** 新客类：直接从当前金额中减去券值 */
    private static final String TYPE_NEW_USER = "NEW_USER";
    /** 折扣类：value 为折扣率（如 0.80），当前金额乘以折扣率 */
    private static final String TYPE_DISCOUNT = "DISCOUNT";

    /** 方案名：叠加组合 */
    private static final String PLAN_STACKED = "叠加组合";
    /** 方案名：一张券都用不上 */
    private static final String PLAN_NONE = "无可用优惠";

    private PromotionCalculator() {
    }

    /**
     * 计算最优优惠方案。
     *
     * @param items   待计算条目（名称 + 金额），可为 null/空
     * @param coupons 候选优惠，可为 null/空
     * @return 计算结果（永不为 null）
     */
    public static PromotionCalcResult best(List<PromotionCalcItem> items, List<CouponCandidate> coupons) {
        // 1. 优惠前总额
        BigDecimal originalAmount = AmountUtils.scale(sumItems(items));

        // 2. 适用 / 不适用拆分
        List<CouponCandidate> candidates = coupons == null
                ? List.of()
                : coupons.stream().filter(Objects::nonNull).toList();
        List<CouponCandidate> applicable = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (CouponCandidate c : candidates) {
            if (reachesThreshold(originalAmount, c)) {
                applicable.add(c);
            } else {
                skipped.add(skipReason(c, originalAmount));
            }
        }

        // 3. 方案 A：可叠加券按 priority 升序依次作用
        List<CouponCandidate> stackable = applicable.stream()
                .filter(PromotionCalculator::isStackable)
                .sorted(Comparator.comparingInt(PromotionCalculator::priorityOf))
                .toList();
        BigDecimal planAAmount = originalAmount;
        List<String> planASteps = new ArrayList<>();
        List<String> planANames = new ArrayList<>();
        for (CouponCandidate c : stackable) {
            BigDecimal before = planAAmount;
            planAAmount = apply(planAAmount, c);
            planASteps.add(step(c, before, planAAmount));
            planANames.add(nameOf(c));
        }

        // 4. 方案 B：每张不可叠加券各自单独作用于原价，取实付最低
        PlanB planB = bestSingle(applicable, originalAmount);

        // 5. 比优：A 更低或相等取 A；A 一张券都没用上时回退 B
        boolean useStacked = !stackable.isEmpty() && planAAmount.compareTo(planB.amount()) <= 0;

        BigDecimal finalAmount;
        String bestPlan;
        List<String> steps;
        List<String> appliedCoupons;
        if (useStacked) {
            finalAmount = planAAmount;
            bestPlan = PLAN_STACKED;
            steps = planASteps;
            appliedCoupons = planANames;
        } else if (planB.coupon() != null) {
            finalAmount = planB.amount();
            bestPlan = nameOf(planB.coupon());
            steps = List.of(step(planB.coupon(), originalAmount, planB.amount()));
            appliedCoupons = List.of(nameOf(planB.coupon()));
        } else {
            finalAmount = originalAmount;
            bestPlan = PLAN_NONE;
            steps = List.of();
            appliedCoupons = List.of();
        }

        return PromotionCalcResult.builder()
                .originalAmount(originalAmount)
                .bestPlan(bestPlan)
                .stacked(useStacked)
                .finalAmount(finalAmount)
                .discountAmount(AmountUtils.scale(originalAmount.subtract(finalAmount)))
                .steps(steps)
                .appliedCoupons(appliedCoupons)
                .skipped(skipped)
                .build();
    }

    // ------------------------------------------------------------------
    // 计算细节
    // ------------------------------------------------------------------

    /** 条目金额求和（null 条目/null 金额按 0 计） */
    private static BigDecimal sumItems(List<PromotionCalcItem> items) {
        if (items == null || items.isEmpty()) {
            return BigDecimal.ZERO;
        }
        BigDecimal total = BigDecimal.ZERO;
        for (PromotionCalcItem item : items) {
            if (item != null && item.getAmount() != null) {
                total = total.add(item.getAmount());
            }
        }
        return total;
    }

    /** 是否达到门槛：门槛 <= 原价（门槛 null 视为 0，即无门槛） */
    private static boolean reachesThreshold(BigDecimal originalAmount, CouponCandidate c) {
        return AmountUtils.gte(originalAmount, c.getThreshold());
    }

    /**
     * 未达门槛的原因文本，如：满500减100（未达门槛 500.00 元，差 100.00 元）
     */
    static String skipReason(CouponCandidate c, BigDecimal originalAmount) {
        BigDecimal threshold = AmountUtils.scale(c.getThreshold());
        BigDecimal gap = AmountUtils.notNegative(threshold.subtract(AmountUtils.scale(originalAmount)));
        return "%s（未达门槛 %s 元，差 %s 元）".formatted(
                nameOf(c), AmountUtils.format(threshold), AmountUtils.format(gap));
    }

    /** 一步优惠作用后的金额：满减/立减/新客做减法，折扣做乘法，结果不低于 0 */
    private static BigDecimal apply(BigDecimal base, CouponCandidate c) {
        BigDecimal value = c.getValue() == null ? BigDecimal.ZERO : c.getValue();
        BigDecimal result = switch (typeOf(c)) {
            case TYPE_FULL_REDUCE, TYPE_CASH, TYPE_NEW_USER -> base.subtract(value);
            case TYPE_DISCOUNT -> base.multiply(value);
            // 未知类型不产生优惠，保持原值，避免脏数据放大优惠
            default -> base;
        };
        return AmountUtils.notNegative(result);
    }

    /** 单步过程文本：券名：优惠前 → 优惠后 */
    private static String step(CouponCandidate c, BigDecimal before, BigDecimal after) {
        return "%s：%s → %s".formatted(nameOf(c), AmountUtils.format(before), AmountUtils.format(after));
    }

    /** 方案 B 结果载体：实付金额 + 采用的券（null 表示没有可用券） */
    private record PlanB(BigDecimal amount, CouponCandidate coupon) {
    }

    /** 逐张单独计算不可叠加券，取实付最低的一张 */
    private static PlanB bestSingle(List<CouponCandidate> applicable, BigDecimal originalAmount) {
        PlanB best = new PlanB(originalAmount, null);
        for (CouponCandidate c : applicable) {
            if (isStackable(c)) {
                continue;
            }
            BigDecimal after = apply(originalAmount, c);
            if (after.compareTo(best.amount()) < 0) {
                best = new PlanB(after, c);
            }
        }
        return best;
    }

    // ------------------------------------------------------------------
    // 空值安全的小工具
    // ------------------------------------------------------------------

    private static String nameOf(CouponCandidate c) {
        return Optional.ofNullable(c.getName()).filter(n -> !n.isBlank()).orElse("未命名优惠");
    }

    private static String typeOf(CouponCandidate c) {
        return c.getType() == null ? "" : c.getType().trim().toUpperCase();
    }

    private static boolean isStackable(CouponCandidate c) {
        return Boolean.TRUE.equals(c.getStackable());
    }

    private static int priorityOf(CouponCandidate c) {
        return c.getPriority() == null ? Integer.MAX_VALUE : c.getPriority();
    }
}
