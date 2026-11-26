package com.discount.ai.web.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.discount.ai.common.result.PageResult;
import com.discount.ai.common.result.Result;
import com.discount.ai.model.dto.web.ShopDtos;
import com.discount.ai.model.entity.OrderMain;
import com.discount.ai.service.order.OrderService;
import com.discount.ai.web.annotation.Idempotent;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 订单接口。
 *
 * <p><b>安全约束</b>：所有查询与操作都由服务层强制带 {@code userId} 过滤
 * （见 {@code OrderService} 接口注释），因此「用别人的 orderNo 查订单」只会得到 A0404。
 */
@Slf4j
@RestController
@RequestMapping("/api/order")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;

    /**
     * 提交订单。
     *
     * <p>{@link Idempotent} 未指定 {@code keySpel}：业务键取「入参 JSON 的 SHA-256 短摘要」，
     * 于是「同一批购物车条目 + 同一批券」在 10 秒内重复提交只会生成一笔订单。
     * 注意不能只按购物车 id 去重——用户改完券再提交是合法的新请求（入参已变化）。
     */
    @PostMapping("/submit")
    @Idempotent
    public Result<OrderMain> submit(@Valid @RequestBody ShopDtos.OrderSubmitReq req) {
        Long userId = StpUtil.getLoginIdAsLong();
        List<Long> couponIds = req.userCouponIds() == null ? List.of() : req.userCouponIds();
        OrderMain order = orderService.submit(userId, req.cartItemIds(), couponIds);
        log.info("订单提交成功 userId={} orderNo={} pay={}", userId, order.getOrderNo(), order.getPayAmount());
        return Result.ok(order);
    }

    /** 我的订单分页；{@code status} 为空返回全部 */
    @GetMapping("/list")
    public Result<PageResult<OrderMain>> list(
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestParam(required = false) String status) {
        long safePageNum = Math.max(pageNum, 1L);
        long safePageSize = Math.min(Math.max(pageSize, 1L), 100L);
        return Result.ok(orderService.page(StpUtil.getLoginIdAsLong(), status, safePageNum, safePageSize));
    }

    /** 订单详情（按业务单号；非本人订单抛 A0404） */
    @GetMapping("/{orderNo}")
    public Result<OrderMain> detail(@PathVariable String orderNo) {
        return Result.ok(orderService.getByOrderNoOrThrow(StpUtil.getLoginIdAsLong(), orderNo));
    }

    /** 取消订单（仅 PENDING 可取消，否则 A0413） */
    @PostMapping("/{orderNo}/cancel")
    public Result<Void> cancel(@PathVariable String orderNo) {
        orderService.cancel(StpUtil.getLoginIdAsLong(), orderNo);
        return Result.ok();
    }
}
