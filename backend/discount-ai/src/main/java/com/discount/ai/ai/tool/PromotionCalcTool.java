package com.discount.ai.ai.tool;

import com.discount.ai.model.dto.promo.PromotionCalcItem;
import com.discount.ai.model.dto.promo.PromotionCalcResult;
import com.discount.ai.service.promotion.PromotionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 优惠计算工具：给定商品金额与可用规则，算出最优优惠方案与实付金额。
 *
 * <p><b>职责边界</b>：本工具<b>不做金额计算</b>，计算全部交给
 * {@link PromotionService#calculate}（与服务端下单链路共用同一套算法与数据）。
 * 这是刻意的设计——AI 若自行"心算"优惠，必然出现"AI 报的价和下单页不一样"，
 * 属于最严重的一类信任破坏。
 *
 * <p><b>安全边界</b>：
 * <ol>
 *   <li>只读计算，不核销券、不下单、不写任何表；</li>
 *   <li>{@code ruleIds} 允许模型指定，但只会被 {@link PromotionService} 按
 *       "有效规则" 过滤，无法用任意 id 探测未启用/已过期的规则内容；</li>
 *   <li>不读取用户身份信息，因此不存在越权面（本工具的候选券来自"全部有效规则"，
 *       属于公开营销信息；用户私有券由 {@code PromotionService#candidatesOfUser} 处理）。</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PromotionCalcTool {

    /** 条目数上限：防止模型一次塞入过多条目把计算拖慢 */
    private static final int MAX_ITEMS = 50;

    private final PromotionService promotionService;

    @Tool(name = "promotionCalc", description = """
            计算商品在现有优惠规则下的最优优惠方案与最终实付金额。适用场景：\
            用户问"能用什么券""满减后多少钱""怎么买最便宜"，或你已用商品查询工具拿到商品原价、\
            需要给出券后价时调用。这是回答任何"价格/优惠"问题的唯一可信来源，\
            禁止自己口算优惠金额。\
            输入 items 为待计算条目数组，每项形如 {"name":"自然堂面霜","amount":199.00}，\
            amount 为该条目金额（单位元），至少一条；\
            ruleIds 为可选，指定参与计算的规则 id 数组，不传或传空数组表示使用全部有效规则。\
            返回：originalAmount（优惠前总额）、bestPlan（最优方案名称）、stacked（是否叠加）、\
            finalAmount（最终实付）、discountAmount（累计优惠）、steps（计算过程，可直接讲给用户）、\
            appliedCoupons（参与的券）、skipped（未适用原因）。\
            失败时会返回 success=false 与原因（如金额为空、条目超限）：\
            请修正入参后重试，或如实告知用户当前无法计算，绝不要给出估算的价格。
            """)
    public ToolResult<PromotionCalcResult> calc(
            @ToolParam(description = "待计算条目数组，每项含 name（名称）与 amount（金额，单位元）；至少一条")
            List<PromotionCalcItem> items,
            @ToolParam(description = "参与计算的规则 id 数组，可选；为空表示使用全部有效规则", required = false)
            List<Long> ruleIds,
            ToolContext toolContext) {

        try {
            if (items == null || items.isEmpty()) {
                return ToolResult.fail("待计算条目为空，请先通过商品查询工具取得商品及其价格后再计算优惠");
            }
            if (items.size() > MAX_ITEMS) {
                return ToolResult.fail("待计算条目过多（" + items.size() + " 条，上限 " + MAX_ITEMS
                        + " 条），请合并同类项或分批计算");
            }
            List<PromotionCalcItem> normalized = new ArrayList<>(items.size());
            for (int i = 0; i < items.size(); i++) {
                PromotionCalcItem item = items.get(i);
                if (item == null) {
                    return ToolResult.fail("第 " + (i + 1) + " 条数据为空，请检查 items 结构（每项需含 name 与 amount）");
                }
                if (item.getAmount() == null) {
                    return ToolResult.fail("第 " + (i + 1) + " 条（" + safeName(item)
                            + "）缺少金额 amount，请先取得该商品的价格后再计算");
                }
                if (item.getAmount().compareTo(BigDecimal.ZERO) < 0) {
                    return ToolResult.fail("第 " + (i + 1) + " 条（" + safeName(item)
                            + "）金额为负数，请检查后重试");
                }
                PromotionCalcItem copy = new PromotionCalcItem();
                copy.setName(item.getName() == null || item.getName().isBlank()
                        ? "商品" + (i + 1) : item.getName().trim());
                copy.setAmount(item.getAmount());
                normalized.add(copy);
            }

            List<Long> effectiveRuleIds = (ruleIds == null || ruleIds.isEmpty())
                    ? null : new ArrayList<>(ruleIds);

            PromotionCalcResult result = promotionService.calculate(normalized, effectiveRuleIds);
            if (result == null) {
                return ToolResult.fail("优惠计算未返回结果，请稍后重试；若持续失败请告知用户暂时无法计算优惠");
            }
            log.info("优惠计算完成: 条目={} 方案={} 实付={}", normalized.size(),
                    result.getBestPlan(), result.getFinalAmount());
            return ToolResult.ok(result);

        } catch (Exception e) {
            log.error("优惠计算失败: 条目数={} type={} reason={}",
                    items == null ? 0 : items.size(), e.getClass().getSimpleName(), e.getMessage(), e);
            return ToolResult.fail("优惠计算失败（" + e.getClass().getSimpleName()
                    + "），请稍后重试或简化计算条目");
        }
    }

    private String safeName(PromotionCalcItem item) {
        return item.getName() == null || item.getName().isBlank() ? "未命名条目" : item.getName();
    }
}
