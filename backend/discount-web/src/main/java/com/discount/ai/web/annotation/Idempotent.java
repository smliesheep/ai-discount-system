package com.discount.ai.web.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 幂等注解（见《开发设计文档》7.7.6）。
 *
 * <p>由 {@link com.discount.ai.web.aspect.IdempotentAspect} 拦截：
 * 以 {@code RedisKeys.idempotent(userId, 方法签名, bizKey)} 做 {@code setIfAbsent}，
 * 重复请求抛 {@code BizException(ResultCode.DUPLICATE_REQUEST)}（A0409）；
 * 业务方法抛异常时释放该键，保证失败后可以重试。
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Idempotent {

    /**
     * SpEL 表达式（形如 {@code #req.templateId}）用于提取业务键；
     * 留空则退化为「入参 JSON 的 SHA-256 短摘要」。
     */
    String keySpel() default "";

    /** 幂等标记保留秒数 */
    int expireSeconds() default 10;
}
