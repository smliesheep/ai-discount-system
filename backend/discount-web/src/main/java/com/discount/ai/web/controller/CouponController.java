package com.discount.ai.web.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.discount.ai.common.result.PageResult;
import com.discount.ai.common.result.Result;
import com.discount.ai.model.dto.web.ShopDtos;
import com.discount.ai.model.entity.CouponTemplate;
import com.discount.ai.model.entity.UserCoupon;
import com.discount.ai.service.coupon.CouponService;
import com.discount.ai.web.annotation.Idempotent;
import com.discount.ai.web.annotation.RequirePermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 优惠券接口：模板浏览（公开）、领券（幂等 + 权限）、我的券包。
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class CouponController {

    private final CouponService couponService;

    /** 券模板分页（公开只读） */
    @GetMapping("/api/coupon/templates")
    public Result<PageResult<CouponTemplate>> templates(
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "10") long pageSize) {
        long safePageNum = Math.max(pageNum, 1L);
        long safePageSize = Math.min(Math.max(pageSize, 1L), 100L);
        return Result.ok(couponService.pageTemplates(safePageNum, safePageSize));
    }

    /**
     * 领券。
     *
     * <p>幂等由三层保证：本注解（bizKey = templateId，5 秒窗口）→ 服务层
     * {@code uk_biz_no} 唯一索引 → 数据库原子扣减额度。
     * 因为 bizKey 取自 {@code #req.templateId}，同一用户 5 秒内重复点「领取」只会成功一次。
     */
    @PostMapping("/api/coupon/receive")
    @RequirePermission("coupon:receive")
    @Idempotent(keySpel = "#req.templateId", expireSeconds = 5)
    public Result<UserCoupon> receive(@Valid @RequestBody ShopDtos.CouponReceiveReq req) {
        Long userId = StpUtil.getLoginIdAsLong();
        UserCoupon coupon = couponService.receive(userId, req.templateId());
        log.info("领券成功 userId={} templateId={} couponId={}", userId, req.templateId(), coupon.getId());
        return Result.ok(coupon);
    }

    /** 我的券包；{@code status} 为空返回全部（0 未使用 / 1 已使用 / 2 已过期） */
    @GetMapping("/api/coupon/mine")
    public Result<List<UserCoupon>> mine(@RequestParam(required = false) Integer status) {
        return Result.ok(couponService.myCoupons(StpUtil.getLoginIdAsLong(), status));
    }
}
