package com.discount.ai.ai.tool;

import com.discount.ai.ai.support.ToolContextHelper;
import com.discount.ai.model.dto.order.OrderQueryResult;
import com.discount.ai.service.order.OrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * 我的订单查询工具：只能查"当前登录用户本人"的订单与可用券。
 *
 * <p><b>越权防护（本类最关键的设计，见《开发设计文档》7.5.7）</b>：
 * <ul>
 *   <li>方法签名里<b>不存在</b> {@code userId} 参数——模型无法通过构造入参
 *       去查别人的订单。用户的身份只可能来自
 *       {@link ToolContextHelper#userId(ToolContext)}，
 *       而 {@code ToolContext} 由 {@code ReActAgentService} 在服务端用已鉴权的
 *       登录态填充，模型无法篡改；</li>
 *   <li>{@code userId} 为空时直接失败并提示重新登录，<b>不做任何降级查询</b>
 *       （例如"查全部订单"这种看似友好的兜底，实际上就是数据泄露）；</li>
 *   <li>最终过滤在 {@link OrderService#queryOwn} 的 SQL 层完成，
 *       工具层再传一次 userId，形成"双重过滤"；</li>
 *   <li>返回的 {@link OrderQueryResult} 只包含本人数据，不含他人信息。</li>
 * </ul>
 *
 * <p><b>另一个易踩的坑</b>：{@code status} 与 {@code orderNo} 都由模型给出，
 * 这里对 {@code status} 做白名单归一化（非法值视为"不筛选"），
 * 避免把任意字符串直接拼进查询条件。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderQueryTool {

    /** 单次返回订单条数上限 */
    private static final int MAX_LIMIT = 20;

    /** 默认返回条数 */
    private static final int DEFAULT_LIMIT = 5;

    /** 状态白名单（与订单表取值一致） */
    private static final List<String> ALLOWED_STATUS =
            List.of("PENDING", "PAID", "CANCELLED", "CLOSED");

    private final OrderService orderService;

    @Tool(name = "orderQuery", description = """
            查询“当前登录用户本人”的订单与可用优惠券。适用场景：用户问"我的订单到哪了""我买了什么"\
            "我有哪些券能用""待支付的订单有几笔"等问题时调用。\
            本工具只能查询当前登录用户自己的数据，无法查询他人订单，也不需要（不允许）传入用户 id。\
            输入：status 为可选订单状态，只能是 PENDING（待支付）、PAID（已支付）、CANCELLED（已取消）、\
            CLOSED（已关闭），不传表示不限状态；orderNo 为可选订单号，用户指定了具体订单号时传入；\
            limit 为可选返回条数，默认 5，最大 20。\
            返回 orders（订单行数组，含 orderNo、金额、status、createTime、couponDetail、itemTitles）、\
            coupons（我的可用券描述）、summary（自然语言摘要，可直接引用）。\
            失败时会返回 success=false 与原因：\
            · "无法确认当前登录用户" —— 说明会话身份缺失，请提示用户重新登录，不要猜测或编造订单；\
            · "查询失败" —— 可稍后重试一次。\
            返回空订单列表时，如实告知用户没有符合条件的订单，绝不要编造订单号或金额。
            """)
    public ToolResult<OrderQueryResult> queryMyOrders(
            @ToolParam(description = "订单状态筛选，可选，取值 PENDING/PAID/CANCELLED/CLOSED，不传表示全部",
                    required = false)
            String status,
            @ToolParam(description = "订单号，可选，仅当用户明确给出订单号时传入", required = false)
            String orderNo,
            @ToolParam(description = "返回条数，可选，默认 5，最大 20", required = false)
            Integer limit,
            ToolContext toolContext) {

        try {
            // 身份只可能来自服务端注入的 ToolContext，方法签名里刻意没有 userId 入参
            Long userId = ToolContextHelper.userId(toolContext);
            if (userId == null) {
                log.warn("订单查询缺少用户上下文，已拒绝（不做降级查询）");
                return ToolResult.fail("无法确认当前登录用户，请提示用户重新登录");
            }

            int size = clamp(limit == null ? DEFAULT_LIMIT : limit, 1, MAX_LIMIT);
            String normalizedStatus = normalizeStatus(status);
            String normalizedOrderNo = (orderNo == null || orderNo.isBlank()) ? null : orderNo.trim();

            OrderQueryResult result = orderService.queryOwn(userId, normalizedStatus, normalizedOrderNo, size);
            if (result == null) {
                return ToolResult.fail("订单查询未返回结果，请稍后重试");
            }
            int count = result.getOrders() == null ? 0 : result.getOrders().size();
            log.info("订单查询完成: userId={} status={} 命中={} 条", userId, normalizedStatus, count);
            return ToolResult.ok(result);

        } catch (Exception e) {
            log.error("订单查询失败: userId={} type={} reason={}",
                    ToolContextHelper.userId(toolContext), e.getClass().getSimpleName(), e.getMessage(), e);
            return ToolResult.fail("订单查询失败（" + e.getClass().getSimpleName()
                    + "），请稍后重试");
        }
    }

    /** 状态白名单归一化：非法值一律视为"不筛选"，避免任意字符串进入查询条件 */
    private String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        String s = status.trim().toUpperCase(Locale.ROOT);
        if (ALLOWED_STATUS.contains(s)) {
            return s;
        }
        // 兼容中文口语
        return switch (status.trim()) {
            case "待支付", "未支付" -> "PENDING";
            case "已支付", "已付款" -> "PAID";
            case "已取消" -> "CANCELLED";
            case "已关闭" -> "CLOSED";
            default -> {
                log.info("订单状态取值非法，按不筛选处理: {}", status);
                yield null;
            }
        };
    }

    private int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
