package com.discount.ai.ai.mcp;

import com.discount.ai.common.util.AmountUtils;
import com.discount.ai.model.dto.promo.CouponCandidate;
import com.discount.ai.model.dto.promo.PromotionCalcResult;
import com.discount.ai.model.dto.promo.PromotionCalcItem;
import com.discount.ai.model.dto.product.ProductBrief;
import com.discount.ai.model.query.ProductQuery;
import com.discount.ai.service.product.ProductService;
import com.discount.ai.service.promotion.PromotionService;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.math.BigDecimal;
import java.util.List;

/**
 * MCP 服务端：把本系统的核心能力以 MCP 工具形式对外暴露（见《开发设计文档》7.6.2）。
 *
 * <p><b>设计要点</b>：
 * <ol>
 *   <li><b>单向复用的是 Service，不是工具类</b>：MCP 服务端与内部 {@code @Tool} 走同一套
 *       业务实现（{@code PromotionService} / {@code ProductService}），
 *       避免"对外一套算法、对内一套算法"导致口径不一致；</li>
 *   <li><b>只读</b>：对外只暴露查询与计算，绝不暴露任何写操作（下单、领券、改价）。
 *       外部调用方无法通过 MCP 影响业务数据；</li>
 *   <li><b>不接收用户身份</b>：这些工具面向"无登录态的第三方 AI 应用"，
 *       因此参数里没有也不允许有 userId，从设计上排除越权读取他人数据的可能。</li>
 * </ol>
 */
public class McpPromotionServer {

    private final PromotionService promotionService;
    private final ProductService productService;

    public McpPromotionServer(PromotionService promotionService, ProductService productService) {
        this.promotionService = promotionService;
        this.productService = productService;
    }

    @Tool(name = "promotionCalc", description = """
            计算给定订单金额在指定优惠下的最优实付价。
            输入：amount（订单商品总额，单位元）、coupons（候选优惠数组，每项含
            name/type/threshold/value/stackable/priority；type 取值 FULL_REDUCE 满减、
            DISCOUNT 折扣（value 为折扣率如 0.80）、CASH 立减、NEW_USER 新客）。
            返回：最优方案名称、最终实付、累计优惠额、逐步计算过程、未适用优惠及原因。
            金额精确到分。若 coupons 为空，则使用平台当前全部有效优惠规则。
            """)
    public PromotionCalcResult promotionCalc(
            @ToolParam(description = "订单商品总额，单位元，如 129.00") BigDecimal amount,
            @ToolParam(description = "候选优惠数组；为空则使用平台全部有效规则", required = false)
            List<CouponCandidate> coupons) {

        BigDecimal total = AmountUtils.scale(amount == null ? BigDecimal.ZERO : amount);
        List<PromotionCalcItem> items = List.of(new PromotionCalcItem("订单商品总额", total));

        if (coupons == null || coupons.isEmpty()) {
            // 未指定券时使用平台当前有效规则
            return promotionService.calculate(items, List.of());
        }
        // 指定券时按其 id 参与计算（id 为空则退化为使用全部有效规则）
        List<Long> ruleIds = coupons.stream()
                .map(CouponCandidate::getId)
                .filter(java.util.Objects::nonNull)
                .toList();
        return promotionService.calculate(items, ruleIds);
    }

    @Tool(name = "productQuery", description = """
            按条件查询平台在售商品。所有参数可选但至少给一个。
            返回商品列表，每项含 id、title、brand、origin、price（原价）、stock、tags。
            注意：返回的是原价，不含优惠；需要券后价请再调用 promotionCalc。
            """)
    public List<ProductBrief> productQuery(
            @ToolParam(description = "商品关键词，如 面霜", required = false) String keyword,
            @ToolParam(description = "类目名，如 美妆", required = false) String category,
            @ToolParam(description = "最高价格，单位元", required = false) BigDecimal maxPrice,
            @ToolParam(description = "产地，如 中国", required = false) String origin,
            @ToolParam(description = "品牌名", required = false) String brand) {

        return productService.search(ProductQuery.builder()
                .keyword(keyword)
                .categoryName(category)
                .maxPrice(maxPrice)
                .origin(origin)
                .brand(brand)
                .onlyOnSale(true)
                .limit(20)
                .build());
    }

    @Tool(name = "effectivePromotions", description = """
            列出平台当前全部有效（未过期且启用）的优惠规则。
            返回每项的名称、类型、门槛、优惠值、是否可叠加、优先级与有效期。
            适合外部应用在比价前先了解平台有哪些优惠可用。
            """)
    public List<java.util.Map<String, Object>> effectivePromotions() {
        return promotionService.listEffective().stream()
                .map(r -> {
                    java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("name", r.getName());
                    m.put("type", r.getType());
                    m.put("threshold", AmountUtils.format(r.getThreshold()));
                    m.put("value", r.getDiscountValue() == null ? null : r.getDiscountValue().toPlainString());
                    m.put("stackable", r.getStackable() != null && r.getStackable() == 1);
                    m.put("priority", r.getPriority());
                    m.put("effectiveFrom", com.discount.ai.common.util.DateUtils.fmt(r.getEffectiveFrom()));
                    m.put("effectiveTo", com.discount.ai.common.util.DateUtils.fmt(r.getEffectiveTo()));
                    return m;
                })
                .toList();
    }
}
