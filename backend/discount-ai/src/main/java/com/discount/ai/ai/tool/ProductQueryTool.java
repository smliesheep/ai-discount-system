package com.discount.ai.ai.tool;

import com.discount.ai.model.dto.product.ProductBrief;
import com.discount.ai.model.query.ProductQuery;
import com.discount.ai.service.product.ProductService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;

/**
 * 商品查询工具：把用户的自然语言购物条件（预算、品牌、产地、类目）转成结构化查询，
 * 从站内商品库取回候选商品。
 *
 * <p><b>职责边界</b>：只读站内商品数据；优惠计算由 {@code PromotionCalcTool} 负责，
 * 本工具<b>不</b>返回券后价（避免两处算法不一致导致"算出来的价和下单价不一样"）。
 *
 * <p><b>安全边界</b>：
 * <ol>
 *   <li>只暴露在售商品（{@code onlyOnSale=true}），已下架商品不会通过 AI 泄露；</li>
 *   <li>结果条数固定 20 条上限，避免一次把整库塞进模型上下文；</li>
 *   <li>返回的是 {@link ProductBrief}（公开商品信息），不含任何用户私有数据，
 *       因此不读取 {@code toolContext} 中的身份信息；参数里保留 {@code toolContext}
 *       仅为与其它工具的调用签名保持一致（Spring AI 自动注入，不暴露给模型）。</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProductQueryTool {

    /** 单次返回条数上限 */
    private static final int LIMIT = 20;

    private final ProductService productService;

    @Tool(name = "productQuery", description = """
            按条件搜索站内在售商品。适用场景：用户想找商品、比价、按预算/品牌/产地/类目筛选商品时调用，\
            这是回答一切"买什么/有没有/多少钱"问题的第一步。\
            输入参数全部可选但至少给一个：keyword（关键词，如"面霜"）、category（类目名，如"美妆"）、\
            minPrice/maxPrice（价格区间，单位元，纯数字）、origin（产地，如"中国"）、brand（品牌，如"自然堂"）。\
            返回商品列表，每项含 id、title、brand、origin、price（原价）、stock、tags、categoryId。\
            注意：返回的是原价，不含优惠；需要券后价时必须再调用优惠计算工具。\
            失败时会返回 success=false 与原因，例如"没有符合条件的商品" —— \
            此时请放宽条件（提高预算上限、去掉品牌或产地限制、换更通用的关键词）后再查一次，\
            仍然没有就如实告知用户没有找到，不要编造商品或价格。
            """)
    public ToolResult<List<ProductBrief>> query(
            @ToolParam(description = "商品关键词，如“面霜”“保温杯”，可选", required = false)
            String keyword,
            @ToolParam(description = "类目名，如“美妆”“食品”，可选", required = false)
            String category,
            @ToolParam(description = "价格上限，单位元，纯数字，可选", required = false)
            BigDecimal maxPrice,
            @ToolParam(description = "价格下限，单位元，纯数字，可选", required = false)
            BigDecimal minPrice,
            @ToolParam(description = "产地，如“中国”“日本”，可选", required = false)
            String origin,
            @ToolParam(description = "品牌名，如“自然堂”，可选", required = false)
            String brand,
            ToolContext toolContext) {

        try {
            if (isAllBlank(keyword, category, origin, brand) && maxPrice == null && minPrice == null) {
                return ToolResult.fail("查询条件为空，请至少提供关键词、类目、品牌、产地或价格区间中的一项后重试");
            }
            if (maxPrice != null && minPrice != null && maxPrice.compareTo(minPrice) < 0) {
                return ToolResult.fail("价格区间不合法（上限小于下限），请调整预算范围后重试");
            }

            ProductQuery query = ProductQuery.builder()
                    .keyword(trimToNull(keyword))
                    .categoryName(trimToNull(category))
                    .brand(trimToNull(brand))
                    .origin(trimToNull(origin))
                    .minPrice(minPrice)
                    .maxPrice(maxPrice)
                    .onlyOnSale(true)
                    .limit(LIMIT)
                    .build();

            List<ProductBrief> list = productService.search(query);
            if (list == null || list.isEmpty()) {
                log.info("商品查询无结果: keyword={} category={} brand={} origin={} price=[{},{}]",
                        query.getKeyword(), query.getCategoryName(), query.getBrand(), query.getOrigin(),
                        query.getMinPrice(), query.getMaxPrice());
                // 这条文案是"让模型继续联网"的关键指令。
                // 实测：只写"没有符合条件的商品"时，模型往往直接回答"查不到"就结束，
                // 并不会去调用 webSearch，导致"分析全网优惠"的能力形同虚设。
                // 明确告诉它下一步该做什么，工具选择才会正确。
                return ToolResult.fail("本站没有匹配的商品。"
                        + "如果用户在问某个商品的价格/优惠/购买建议，请立即调用 webSearch 检索站外价格与促销信息"
                        + "（可带上站点与时效语法），并把站内无货这件事如实告知用户；"
                        + "如果用户只是站内找货，可以建议放宽条件（提高预算或去掉品牌/产地限制）。");
            }
            log.info("商品查询完成: 命中={} 条 keyword={}", list.size(), query.getKeyword());
            return ToolResult.ok(list);

        } catch (Exception e) {
            log.error("商品查询失败: keyword={} type={} reason={}", keyword, e.getClass().getSimpleName(),
                    e.getMessage(), e);
            return ToolResult.fail("商品查询失败（" + e.getClass().getSimpleName()
                    + "），请稍后重试或简化查询条件");
        }
    }

    private boolean isAllBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return false;
            }
        }
        return true;
    }

    private String trimToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }
}
