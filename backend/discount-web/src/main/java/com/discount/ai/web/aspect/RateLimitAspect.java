package com.discount.ai.web.aspect;

import cn.dev33.satoken.stp.StpUtil;
import com.discount.ai.common.cache.CacheService;
import com.discount.ai.common.constant.RedisKeys;
import com.discount.ai.common.exception.BizException;
import com.discount.ai.common.result.ResultCode;
import com.discount.ai.web.annotation.RateLimit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 限流切面：拦截 {@link RateLimit}。
 *
 * <p>固定窗口计数：计数键 {@code RedisKeys.rateLimit(key)}，
 * {@code key} 取注解 {@link RateLimit#key()}，为空则用「方法签名:userId」；
 * 首次写入时设置 TTL（窗口长度），窗口内计数超过 {@link RateLimit#count()} 即拒绝。
 *
 * <p>基于 {@link CacheService#increment(String, Duration)} 实现，因此
 * {@code app.cache.type=local} 时是单机限流，{@code =redis} 时是集群限流。
 *
 * <p>{@code @Order(20)}：在权限校验之后、幂等标记之前。
 */
@Slf4j
@Aspect
@Component
@Order(20)
@RequiredArgsConstructor
public class RateLimitAspect {

    /** 无法识别用户时使用的占位 id（未登录请求不应到达受保护接口） */
    private static final long ANONYMOUS_ID = -1L;

    private final CacheService cacheService;

    @Around("@annotation(rateLimit)")
    public Object check(ProceedingJoinPoint pjp, RateLimit rateLimit) throws Throwable {
        long userId = currentUserId();
        String key = rateLimit.key() == null || rateLimit.key().isBlank()
                ? AspectKeys.signature(pjp) + ":" + userId
                : rateLimit.key() + ":" + userId;

        int seconds = Math.max(rateLimit.seconds(), 1);
        long current = cacheService.increment(RedisKeys.rateLimit(key), Duration.ofSeconds(seconds));
        if (current > rateLimit.count()) {
            log.warn("限流触发 key={} count={}/{} method={}",
                    key, current, rateLimit.count(), pjp.getSignature().toShortString());
            throw new BizException(ResultCode.RATE_LIMIT_EXCEEDED);
        }
        return pjp.proceed();
    }

    /** 当前登录用户 id；未登录返回占位值（不抛异常，保持切面职责单一） */
    private long currentUserId() {
        try {
            return StpUtil.getLoginIdAsLong();
        } catch (Exception e) {
            return ANONYMOUS_ID;
        }
    }
}
