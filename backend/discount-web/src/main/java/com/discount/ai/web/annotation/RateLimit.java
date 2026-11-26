package com.discount.ai.web.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 接口限流注解（见《开发设计文档》7.7.5）。
 *
 * <p>由 {@link com.discount.ai.web.aspect.RateLimitAspect} 拦截：以固定窗口计数，
 * 计数键为 {@code RedisKeys.rateLimit(key)}，超出 {@link #count()} 抛
 * {@code BizException(ResultCode.RATE_LIMIT_EXCEEDED)}（A0429 / HTTP 429）。
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimit {

    /** 窗口内允许的最大次数 */
    int count() default 10;

    /** 窗口长度（秒） */
    int seconds() default 60;

    /** 自定义计数键；为空则用「方法签名:userId」 */
    String key() default "";
}
