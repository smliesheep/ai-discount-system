package com.discount.ai.web.aspect;

import cn.dev33.satoken.stp.StpUtil;
import com.discount.ai.common.cache.CacheService;
import com.discount.ai.common.constant.RedisKeys;
import com.discount.ai.common.exception.BizException;
import com.discount.ai.common.result.ResultCode;
import com.discount.ai.common.util.HashUtils;
import com.discount.ai.common.util.JsonUtils;
import com.discount.ai.web.annotation.Idempotent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.context.expression.MethodBasedEvaluationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.core.annotation.Order;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.time.Duration;

/**
 * 幂等切面：拦截 {@link Idempotent}。
 *
 * <p><b>实现要点</b>
 * <ol>
 *   <li>业务键：注解 {@link Idempotent#keySpel()} 非空时用 Spring SpEL 求值
 *       （{@code #req.templateId} 形式，靠 {@link MethodBasedEvaluationContext} 绑定参数名）；
 *       为空时退化为「入参 JSON 的 SHA-256 短摘要」（{@link HashUtils#shortHash}），
 *       这样同一个请求体重复提交会被识别为同一次操作。</li>
 *   <li>占位：{@code CacheService.setIfAbsent(RedisKeys.idempotent(userId, 方法签名, bizKey), "1", ttl)}，
 *       返回 false 即重复提交，抛 {@link ResultCode#DUPLICATE_REQUEST}（A0409）。</li>
 *   <li><b>失败释放</b>：业务方法抛异常时必须 {@code delete(key)}，
 *       否则一次失败会把该业务键锁死到 TTL 结束，用户无法重试。</li>
 * </ol>
 *
 * <p>{@code @Order(30)}：在权限与限流之后；被拒绝的请求不会留下幂等标记。
 */
@Slf4j
@Aspect
@Component
@Order(30)
@RequiredArgsConstructor
public class IdempotentAspect {

    /** SpEL 解析器（线程安全，可复用） */
    private static final ExpressionParser SPEL_PARSER = new SpelExpressionParser();

    /** 参数名发现器：让 {@code #req.xxx} 能按方法参数名解析 */
    private static final ParameterNameDiscoverer PARAM_NAME_DISCOVERER = new DefaultParameterNameDiscoverer();

    /** 匿名用户占位 id */
    private static final long ANONYMOUS_ID = -1L;

    /** SpEL 求值为空时的占位业务键 */
    private static final String EMPTY_BIZ_KEY = "-";

    private final CacheService cacheService;

    @Around("@annotation(idempotent)")
    public Object check(ProceedingJoinPoint pjp, Idempotent idempotent) throws Throwable {
        long userId = currentUserId();
        String bizKey = resolveBizKey(pjp, idempotent.keySpel());
        int expireSeconds = Math.max(idempotent.expireSeconds(), 1);
        String key = RedisKeys.idempotent(userId, AspectKeys.signature(pjp), bizKey);

        boolean acquired = cacheService.setIfAbsent(key, "1", Duration.ofSeconds(expireSeconds));
        if (!acquired) {
            log.warn("重复提交已拦截 userId={} key={} method={}",
                    userId, key, pjp.getSignature().toShortString());
            throw new BizException(ResultCode.DUPLICATE_REQUEST);
        }

        try {
            return pjp.proceed();
        } catch (Throwable e) {
            // 关键：失败必须释放，否则用户在整个 TTL 内都无法重试
            try {
                cacheService.delete(key);
                log.info("幂等标记已释放 userId={} key={} cause={}", userId, key, e.getClass().getSimpleName());
            } catch (Exception releaseError) {
                log.warn("幂等标记释放失败 userId={} key={}: {}", userId, key, releaseError.getMessage());
            }
            throw e;
        }
    }

    /**
     * 业务键：SpEL 优先，空则用入参 JSON 的 SHA-256 短摘要。
     *
     * <p>SpEL 解析失败按参数错误处理——静默退化会让「指定键」的语义失效，
     * 反而制造更难排查的重复提交。
     */
    private String resolveBizKey(ProceedingJoinPoint pjp, String keySpel) {
        if (keySpel == null || keySpel.isBlank()) {
            return digestOf(pjp.getArgs());
        }
        Method method = AspectKeys.methodOf(pjp);
        StandardEvaluationContext context = new MethodBasedEvaluationContext(
                pjp.getTarget(), method, pjp.getArgs(), PARAM_NAME_DISCOVERER);
        try {
            Expression expression = SPEL_PARSER.parseExpression(keySpel);
            Object value = expression.getValue(context, Object.class);
            return value == null ? EMPTY_BIZ_KEY : String.valueOf(value);
        } catch (Exception e) {
            log.error("幂等表达式解析失败 spel={} method={}: {}",
                    keySpel, pjp.getSignature().toShortString(), e.getMessage());
            throw new BizException(ResultCode.PARAM_INVALID, "幂等键表达式无法解析：" + keySpel);
        }
    }

    /** 入参 JSON 摘要；序列化失败时退回参数个数（仍然可用，且不会 NPE） */
    private String digestOf(Object[] args) {
        String json = null;
        try {
            json = JsonUtils.toJson(args);
        } catch (Exception e) {
            log.warn("幂等入参序列化失败: {}", e.getMessage());
        }
        if (json == null || json.isBlank()) {
            return "argc" + (args == null ? 0 : args.length);
        }
        String hash = HashUtils.shortHash(json);
        return hash == null ? "argc" + args.length : hash;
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
