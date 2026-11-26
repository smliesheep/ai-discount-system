package com.discount.ai.web.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 权限码校验注解（见《开发设计文档》7.7.2）。
 *
 * <p>由 {@link com.discount.ai.web.aspect.PermissionAspect} 拦截：
 * 取当前登录用户的角色，按 {@code RedisKeys.permission(role)} 缓存其权限码集合（TTL 5 分钟），
 * 不含所需权限码则抛 {@code BizException(ResultCode.FORBIDDEN)}（A0301 / HTTP 403）。
 *
 * <p>用法：{@code @RequirePermission("kb:write")}。
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RequirePermission {

    /** 权限码，如 {@code kb:write}、{@code promotion:write} */
    String value();
}
