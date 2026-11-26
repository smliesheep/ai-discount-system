package com.discount.ai.service.coupon.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.discount.ai.common.exception.BizException;
import com.discount.ai.common.result.PageResult;
import com.discount.ai.common.result.ResultCode;
import com.discount.ai.common.util.HashUtils;
import com.discount.ai.dao.mapper.CouponTemplateMapper;
import com.discount.ai.dao.mapper.UserCouponMapper;
import com.discount.ai.dao.util.PageUtils;
import com.discount.ai.model.entity.CouponTemplate;
import com.discount.ai.model.entity.UserCoupon;
import com.discount.ai.service.coupon.CouponService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 券服务实现。
 *
 * <p><b>职责</b>：券模板查询、领券（并发安全 + 限领校验）、券包查询、
 * 核销、过期批处理、下单前归属校验。
 *
 * <p><b>并发安全</b>：领券不采用"先查库存再更新"的两步写法，而是把额度判断下沉到 SQL
 * （{@link CouponTemplateMapper#increaseIssuedIfAvailable}）由数据库原子完成，
 * 影响行数为 0 即视为已领完并抛 {@link ResultCode#COUPON_SOLD_OUT}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CouponServiceImpl implements CouponService {

    /** 券模板启用状态 */
    private static final int TEMPLATE_ENABLED = 1;
    /** 券：未使用 */
    private static final int COUPON_UNUSED = 0;
    /** 券：已使用 */
    private static final int COUPON_USED = 1;
    /** 券：已过期 */
    private static final int COUPON_EXPIRED = 2;

    /** 未指定有效天数时的兜底值 */
    private static final int DEFAULT_VALID_DAYS = 30;

    /** 单页最大条数 */
    private static final int MAX_PAGE_SIZE = 100;

    private final CouponTemplateMapper couponTemplateMapper;
    private final UserCouponMapper userCouponMapper;

    @Override
    public PageResult<CouponTemplate> pageTemplates(long pageNum, long pageSize) {
        long safePageNum = Math.max(pageNum, 1L);
        long safePageSize = Math.min(Math.max(pageSize, 1L), MAX_PAGE_SIZE);
        Page<CouponTemplate> page = new Page<>(safePageNum, safePageSize);
        Page<CouponTemplate> result = couponTemplateMapper.selectPage(page,
                new LambdaQueryWrapper<CouponTemplate>()
                        .orderByDesc(CouponTemplate::getId));
        return PageUtils.toResult(result);
    }

    @Override
    public List<CouponTemplate> listAvailableTemplates() {
        LocalDateTime now = LocalDateTime.now();
        return couponTemplateMapper.selectList(new LambdaQueryWrapper<CouponTemplate>()
                .eq(CouponTemplate::getStatus, TEMPLATE_ENABLED)
                // 未配置有效期视为长期有效；配置了则必须覆盖当前时刻
                .and(w -> w.isNull(CouponTemplate::getEffectiveFrom)
                        .or().le(CouponTemplate::getEffectiveFrom, now))
                .and(w -> w.isNull(CouponTemplate::getEffectiveTo)
                        .or().ge(CouponTemplate::getEffectiveTo, now))
                .orderByAsc(CouponTemplate::getId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserCoupon receive(Long userId, Long templateId) {
        if (userId == null || templateId == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "用户与券模板不能为空");
        }
        CouponTemplate template = couponTemplateMapper.selectById(templateId);
        if (template == null) {
            throw BizException.notFound();
        }
        if (template.getStatus() == null || template.getStatus() != TEMPLATE_ENABLED) {
            throw new BizException(ResultCode.NOT_FOUND, "该优惠券已下架");
        }
        LocalDateTime now = LocalDateTime.now();
        if (template.getEffectiveFrom() != null && template.getEffectiveFrom().isAfter(now)) {
            throw new BizException(ResultCode.PARAM_INVALID, "该优惠券尚未开始发放");
        }
        if (template.getEffectiveTo() != null && template.getEffectiveTo().isBefore(now)) {
            throw new BizException(ResultCode.NOT_FOUND, "该优惠券已过发放期");
        }

        // 1. 原子扣减发放额度：影响行数为 0 说明已领完
        int issued = couponTemplateMapper.increaseIssuedIfAvailable(templateId);
        if (issued == 0) {
            log.info("领券失败-已领完 userId={} templateId={}", userId, templateId);
            throw new BizException(ResultCode.COUPON_SOLD_OUT);
        }

        // 2. 限领校验
        int perUserLimit = template.getPerUserLimit() == null ? 1 : template.getPerUserLimit();
        if (perUserLimit > 0) {
            Long received = userCouponMapper.selectCount(new LambdaQueryWrapper<UserCoupon>()
                    .eq(UserCoupon::getUserId, userId)
                    .eq(UserCoupon::getTemplateId, templateId));
            if (received != null && received >= perUserLimit) {
                log.info("领券失败-超出限领 userId={} templateId={} limit={}", userId, templateId, perUserLimit);
                // 抛出异常回滚本次已扣减的额度
                throw new BizException(ResultCode.PARAM_INVALID,
                        "该优惠券每人限领 " + perUserLimit + " 张");
            }
        }

        // 3. 落 user_coupon，expire_at = now + valid_days
        int validDays = template.getValidDays() == null || template.getValidDays() <= 0
                ? DEFAULT_VALID_DAYS : template.getValidDays();
        UserCoupon coupon = new UserCoupon();
        coupon.setUserId(userId);
        coupon.setTemplateId(templateId);
        coupon.setBizNo(buildBizNo(userId, templateId));
        coupon.setStatus(COUPON_UNUSED);
        coupon.setReceivedAt(now);
        coupon.setExpireAt(now.plusDays(validDays));
        try {
            userCouponMapper.insert(coupon);
        } catch (DuplicateKeyException e) {
            // uk_biz_no 唯一索引兜底：并发下同一次请求重复落库时，回查既有券，保证幂等语义
            log.warn("领券命中幂等唯一索引 userId={} templateId={} bizNo={}", userId, templateId, coupon.getBizNo());
            UserCoupon exists = userCouponMapper.selectOne(new LambdaQueryWrapper<UserCoupon>()
                    .eq(UserCoupon::getUserId, userId)
                    .eq(UserCoupon::getTemplateId, templateId)
                    .orderByDesc(UserCoupon::getId)
                    .last("LIMIT 1"));
            if (exists != null) {
                return exists;
            }
            throw new BizException(ResultCode.DUPLICATE_REQUEST, "请勿重复领取", e);
        }
        log.info("领券成功 userId={} templateId={} userCouponId={} expireAt={}",
                userId, templateId, coupon.getId(), coupon.getExpireAt());
        return coupon;
    }

    @Override
    public List<UserCoupon> myCoupons(Long userId, Integer status) {
        if (userId == null) {
            return List.of();
        }
        return userCouponMapper.selectList(new LambdaQueryWrapper<UserCoupon>()
                .eq(UserCoupon::getUserId, userId)
                .eq(status != null, UserCoupon::getStatus, status)
                .orderByDesc(UserCoupon::getId));
    }

    @Override
    public List<UserCoupon> usableCoupons(Long userId) {
        if (userId == null) {
            return List.of();
        }
        return userCouponMapper.selectList(new LambdaQueryWrapper<UserCoupon>()
                .eq(UserCoupon::getUserId, userId)
                .eq(UserCoupon::getStatus, COUPON_UNUSED)
                .gt(UserCoupon::getExpireAt, LocalDateTime.now())
                .orderByAsc(UserCoupon::getExpireAt));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markUsed(List<Long> userCouponIds, Long orderId) {
        if (userCouponIds == null || userCouponIds.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        int rows = userCouponMapper.update(null, new LambdaUpdateWrapper<UserCoupon>()
                .set(UserCoupon::getStatus, COUPON_USED)
                .set(UserCoupon::getUsedAt, now)
                .set(UserCoupon::getOrderId, orderId)
                .in(UserCoupon::getId, userCouponIds)
                .eq(UserCoupon::getStatus, COUPON_UNUSED));
        log.info("核销券 orderId={} 请求={} 实际核销={}", orderId, userCouponIds.size(), rows);
    }

    @Override
    public int expireOutdated() {
        LocalDateTime now = LocalDateTime.now();
        int rows = userCouponMapper.update(null, new LambdaUpdateWrapper<UserCoupon>()
                .set(UserCoupon::getStatus, COUPON_EXPIRED)
                .eq(UserCoupon::getStatus, COUPON_UNUSED)
                .lt(UserCoupon::getExpireAt, now));
        if (rows > 0) {
            log.info("过期券批处理完成 rows={}", rows);
        }
        return rows;
    }

    @Override
    public void validateOwnership(Long userId, List<Long> userCouponIds) {
        if (userCouponIds == null || userCouponIds.isEmpty()) {
            return;
        }
        List<Long> ids = userCouponIds.stream()
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return;
        }
        List<UserCoupon> coupons = userCouponMapper.selectList(new LambdaQueryWrapper<UserCoupon>()
                .in(UserCoupon::getId, ids));
        if (coupons.size() != ids.size()) {
            throw BizException.notFound();
        }
        LocalDateTime now = LocalDateTime.now();
        List<UserCoupon> valid = new ArrayList<>();
        for (UserCoupon c : coupons) {
            // 越权防护：券必须属于当前用户
            if (!java.util.Objects.equals(c.getUserId(), userId)) {
                log.warn("越权用券拦截 userId={} couponId={} owner={}", userId, c.getId(), c.getUserId());
                throw BizException.forbidden();
            }
            if (c.getStatus() == null || c.getStatus() != COUPON_UNUSED) {
                throw new BizException(ResultCode.PARAM_INVALID, "券已使用或已失效：" + c.getId());
            }
            if (c.getExpireAt() == null || c.getExpireAt().isBefore(now)) {
                throw new BizException(ResultCode.PARAM_INVALID, "券已过期：" + c.getId());
            }
            valid.add(c);
        }
        log.debug("券归属校验通过 userId={} count={}", userId, valid.size());
    }

    /** 幂等键：用户 + 模板 + 唯一随机串的摘要，长度可控且天然唯一 */
    private static String buildBizNo(Long userId, Long templateId) {
        String seed = userId + ":" + templateId + ":" + System.currentTimeMillis()
                + ":" + UUID.randomUUID();
        return "UC" + HashUtils.shortHash(seed).toUpperCase(java.util.Locale.ROOT);
    }
}
