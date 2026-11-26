package com.discount.ai.web.aspect;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;

import java.lang.reflect.Method;

/**
 * 切面公共 key 生成工具：限流与幂等都需要稳定的「方法签名」。
 *
 * <p>不用 {@code Signature#toShortString()} 的原因：它包含方法参数类型列表，
 * 一旦入参类型调整（例如 DTO 改名）缓存 key 与幂等 key 会漂移；
 * 这里只取「声明类简单名.方法名」，既稳定又可读。
 */
final class AspectKeys {

    private AspectKeys() {
    }

    /** 形如 {@code CouponController.receive} */
    static String signature(ProceedingJoinPoint pjp) {
        Method method = methodOf(pjp);
        Class<?> declaring = method.getDeclaringClass();
        return declaring.getSimpleName() + "." + method.getName();
    }

    /** 取目标方法（处理 CGLIB 代理下的桥接方法） */
    static Method methodOf(ProceedingJoinPoint pjp) {
        MethodSignature signature = (MethodSignature) pjp.getSignature();
        Method method = signature.getMethod();
        if (method.getDeclaringClass().isInterface()) {
            try {
                return pjp.getTarget().getClass()
                        .getMethod(method.getName(), method.getParameterTypes());
            } catch (NoSuchMethodException e) {
                return method;
            }
        }
        return method;
    }
}
