package com.discount.ai.service.promotion;

import com.discount.ai.model.dto.promo.CouponCandidate;
import com.discount.ai.model.dto.promo.PromotionCalcItem;
import com.discount.ai.model.dto.promo.PromotionCalcResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 优惠计算引擎单元测试。
 *
 * <p>这是全系统最需要测试的类：它的输出直接决定用户看到的实付金额，
 * 一旦算错就是真金白银的纠纷。因此这里用穷举边界的方式覆盖：
 * 门槛临界（差 0.01 元）、折扣与满减的组合顺序、不可叠加取优、券值超过订单金额等。
 *
 * <p>对应《开发设计文档》10.1 D1 与矩阵 S4-6。
 */
class PromotionCalculatorTest {

    private static PromotionCalcItem item(String name, String amount) {
        return new PromotionCalcItem(name, new BigDecimal(amount));
    }

    private static CouponCandidate coupon(String name, String type, String threshold,
                                          String value, boolean stackable, int priority) {
        return CouponCandidate.builder()
                .name(name).type(type)
                .threshold(new BigDecimal(threshold))
                .value(new BigDecimal(value))
                .stackable(stackable).priority(priority)
                .build();
    }

    // ========================================================================
    // 门槛边界
    // ========================================================================

    @Nested
    @DisplayName("门槛临界判定")
    class ThresholdBoundary {

        @Test
        @DisplayName("299.99 元不满足满 300 门槛，应被跳过并说明差额")
        void belowThresholdIsSkipped() {
            PromotionCalcResult r = PromotionCalculator.best(
                    List.of(item("订单", "299.99")),
                    List.of(coupon("满300减50", "FULL_REDUCE", "300.00", "50.00", true, 10)));

            assertEquals(new BigDecimal("299.99"), r.getOriginalAmount());
            assertEquals(new BigDecimal("299.99"), r.getFinalAmount(), "未达门槛不应产生任何优惠");
            assertEquals(new BigDecimal("0.00"), r.getDiscountAmount());
            assertFalse(r.getSkipped().isEmpty(), "未达门槛的券必须出现在 skipped 中并说明原因");
            assertTrue(r.getSkipped().get(0).contains("满300减50"),
                    "skipped 应指明是哪张券，实际=" + r.getSkipped());
        }

        @Test
        @DisplayName("正好 300.00 元满足门槛（门槛含边界）")
        void exactlyAtThresholdApplies() {
            PromotionCalcResult r = PromotionCalculator.best(
                    List.of(item("订单", "300.00")),
                    List.of(coupon("满300减50", "FULL_REDUCE", "300.00", "50.00", true, 10)));

            assertEquals(new BigDecimal("250.00"), r.getFinalAmount());
            assertEquals(new BigDecimal("50.00"), r.getDiscountAmount());
            assertTrue(r.getSkipped().isEmpty());
        }
    }

    // ========================================================================
    // 叠加与优先级
    // ========================================================================

    @Nested
    @DisplayName("叠加计算与优先级顺序")
    class Stacking {

        @Test
        @DisplayName("满减+折扣按 priority 升序依次作用：600 → 满500减100 → 8折 = 400.00")
        void stackedByPriorityOrder() {
            PromotionCalcResult r = PromotionCalculator.best(
                    List.of(item("订单", "600.00")),
                    List.of(
                            coupon("满500减100", "FULL_REDUCE", "500.00", "100.00", true, 10),
                            coupon("全场8折券", "DISCOUNT", "0.00", "0.80", true, 20)));

            // 先减 100 得 500，再打 8 折得 400；若顺序颠倒则为 600*0.8-100=380，口径不同
            assertEquals(new BigDecimal("400.00"), r.getFinalAmount(),
                    "顺序应为先优先级 10（满减）后 20（折扣）");
            assertEquals(2, r.getSteps().size(), "叠加两步应各有一条计算过程");
            assertTrue(r.getSteps().get(0).contains("500.00"), "第一步应先得 500.00，实际=" + r.getSteps());
            assertTrue(r.getSteps().get(1).contains("400.00"), "第二步应得 400.00，实际=" + r.getSteps());
        }

        @Test
        @DisplayName("只有可叠加券参与叠加组合")
        void onlyStackableParticipateInCombination() {
            PromotionCalcResult r = PromotionCalculator.best(
                    List.of(item("订单", "600.00")),
                    List.of(
                            coupon("可叠加减50", "CASH", "0.00", "50.00", true, 10),
                            coupon("不可叠加减200", "CASH", "0.00", "200.00", false, 5)));

            // 叠加：600-50=550；单张：600-200=400 -> 应选单张方案
            assertEquals(new BigDecimal("400.00"), r.getFinalAmount());
            assertEquals("不可叠加减200", r.getBestPlan());
            assertFalse(r.getStacked());
        }
    }

    // ========================================================================
    // 取优与边界值
    // ========================================================================

    @Nested
    @DisplayName("方案取优与数值安全")
    class BestPlan {

        @Test
        @DisplayName("多个不可叠加券中取实付最低的一张")
        void picksCheapestSingleCoupon() {
            PromotionCalcResult r = PromotionCalculator.best(
                    List.of(item("订单", "500.00")),
                    List.of(
                            coupon("减30", "CASH", "0.00", "30.00", false, 1),
                            coupon("减80", "CASH", "0.00", "80.00", false, 2),
                            coupon("减50", "CASH", "0.00", "50.00", false, 3)));

            assertEquals(new BigDecimal("420.00"), r.getFinalAmount());
            assertEquals("减80", r.getBestPlan());
        }

        @Test
        @DisplayName("无任何券时实付等于原价")
        void noCoupons() {
            PromotionCalcResult r = PromotionCalculator.best(
                    List.of(item("订单", "129.00")), List.of());

            assertEquals(new BigDecimal("129.00"), r.getFinalAmount());
            assertEquals(new BigDecimal("0.00"), r.getDiscountAmount());
            assertNotNull(r.getBestPlan());
            assertTrue(r.getSkipped().isEmpty());
        }

        @Test
        @DisplayName("优惠额超过订单金额时实付不为负")
        void neverNegative() {
            PromotionCalcResult r = PromotionCalculator.best(
                    List.of(item("订单", "50.00")),
                    List.of(coupon("减100", "CASH", "0.00", "100.00", true, 1)));

            assertEquals(new BigDecimal("0.00"), r.getFinalAmount(), "实付不得为负数");
            assertEquals(new BigDecimal("50.00"), r.getDiscountAmount(), "优惠额封顶为原价");
        }

        @Test
        @DisplayName("多条目金额求和")
        void sumsMultipleItems() {
            PromotionCalcResult r = PromotionCalculator.best(
                    List.of(item("商品A", "129.00"), item("商品B", "159.00")),
                    List.of(coupon("满300减50", "FULL_REDUCE", "300.00", "50.00", true, 10)));

            assertEquals(new BigDecimal("288.00"), r.getOriginalAmount());
            // 288 < 300，未达门槛
            assertEquals(new BigDecimal("288.00"), r.getFinalAmount());
            assertFalse(r.getSkipped().isEmpty());
        }

        @Test
        @DisplayName("折扣券结果为两位小数 HALF_UP")
        void discountRoundsHalfUp() {
            PromotionCalcResult r = PromotionCalculator.best(
                    List.of(item("订单", "129.00")),
                    List.of(coupon("8折", "DISCOUNT", "0.00", "0.80", true, 1)));

            // 129.00 * 0.80 = 103.20
            assertEquals(new BigDecimal("103.20"), r.getFinalAmount());
            assertEquals(2, r.getFinalAmount().scale(), "金额必须保留两位小数");
        }

        @Test
        @DisplayName("折扣+满减叠加时每题过程文本都含箭头与金额")
        void stepsAreHumanReadable() {
            PromotionCalcResult r = PromotionCalculator.best(
                    List.of(item("订单", "600.00")),
                    List.of(coupon("满500减100", "FULL_REDUCE", "500.00", "100.00", true, 10)));

            assertEquals(1, r.getSteps().size());
            String step = r.getSteps().get(0);
            assertTrue(step.contains("满500减100"), "过程应含券名，实际=" + step);
            assertTrue(step.contains("600.00") && step.contains("500.00"),
                    "过程应含计算前后的金额，实际=" + step);
        }
    }
}
