package com.discount.ai.service.coupon;

import com.discount.ai.common.result.PageResult;
import com.discount.ai.model.entity.CouponTemplate;
import com.discount.ai.model.entity.UserCoupon;

import java.util.List;

/**
 * 券服务：领券（幂等）、券包查询、过期处理。
 */
public interface CouponService {

    PageResult<CouponTemplate> pageTemplates(long pageNum, long pageSize);

    List<CouponTemplate> listAvailableTemplates();

    /**
     * 领取优惠券。幂等由 {@code @Idempotent} + user_coupon.uk_biz_no 唯一索引双重保证。
     *
     * @return 领取到的用户券
     */
    UserCoupon receive(Long userId, Long templateId);

    /** 我的券包 */
    List<UserCoupon> myCoupons(Long userId, Integer status);

    /** 可用券（未使用且未过期） */
    List<UserCoupon> usableCoupons(Long userId);

    /** 标记已使用 */
    void markUsed(List<Long> userCouponIds, Long orderId);

    /** 过期处理：把 expire_at < now 的未使用券置为已过期；返回处理条数 */
    int expireOutdated();

    /** 校验券归属与可用性（下单时调用，防止用他人券） */
    void validateOwnership(Long userId, List<Long> userCouponIds);
}
