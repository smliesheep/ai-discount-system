package com.discount.ai.web.aspect;

import cn.dev33.satoken.stp.StpUtil;
import com.discount.ai.common.cache.CacheService;
import com.discount.ai.common.constant.RedisKeys;
import com.discount.ai.common.exception.BizException;
import com.discount.ai.common.result.ResultCode;
import com.discount.ai.dao.mapper.SysUserMapper;
import com.discount.ai.web.annotation.RequirePermission;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 权限校验切面：拦截 {@link RequirePermission}。
 *
 * <p><b>校验流程</b>
 * <ol>
 *   <li>从 Sa-Token 会话取角色码 {@code StpUtil.getSession().get("roleCode", "USER")}，
 *       登录接口写入该值（见 {@code AuthController#login} 与 {@code #refresh}）；</li>
 *   <li>用 {@link CacheService} 按 {@link RedisKeys#permission(String)} 读取权限码集合，TTL 5 分钟；</li>
 *   <li>未命中则查库（{@code SysUserMapper#selectPermCodesByRole}）并回填缓存；</li>
 *   <li>集合不含所需权限码时 {@code log.warn} 并抛 {@link ResultCode#FORBIDDEN}。</li>
 * </ol>
 *
 * <p>缓存为「负缓存」：角色确实没有任何权限时不写缓存（{@code addToSet} 空集合无意义），
 * 避免把空集合与「未命中」混淆。
 *
 * <p>{@code @Order(10)}：权限判定先于限流与幂等，未授权请求不应消耗限流额度或幂等标记。
 */
@Slf4j
@Aspect
@Component
@Order(10)
@RequiredArgsConstructor
public class PermissionAspect {

    /** 权限码集合缓存时长 */
    private static final Duration CACHE_TTL = Duration.ofMinutes(5);

    /** 角色码会话键 */
    public static final String SESSION_ROLE_KEY = "roleCode";

    /** 缺省角色：普通用户 */
    private static final String DEFAULT_ROLE = "USER";

    private final SysUserMapper sysUserMapper;
    private final CacheService cacheService;

    @Around("@annotation(requirePermission)")
    public Object check(ProceedingJoinPoint pjp, RequirePermission requirePermission) throws Throwable {
        // 未登录时 StpUtil.getSession() 会抛 NotLoginException，由 GlobalExceptionHandler 转 401
        String role = StpUtil.getSession().get(SESSION_ROLE_KEY, DEFAULT_ROLE);
        if (role == null || role.isBlank()) {
            role = DEFAULT_ROLE;
        }
        String required = requirePermission.value();

        Set<String> perms = permissionCodesOf(role);
        if (!perms.contains(required)) {
            log.warn("权限拒绝 userId={} role={} perm={} method={}",
                    StpUtil.getLoginIdAsLong(), role, required, pjp.getSignature().toShortString());
            throw new BizException(ResultCode.FORBIDDEN,
                    "缺少权限：" + required);
        }
        return pjp.proceed();
    }

    /** 读取角色权限码：缓存优先，未命中查库回填 */
    private Set<String> permissionCodesOf(String role) {
        String cacheKey = RedisKeys.permission(role);
        try {
            Set<String> cached = cacheService.membersOfSet(cacheKey);
            if (cached != null && !cached.isEmpty()) {
                return cached;
            }
        } catch (Exception e) {
            // 缓存故障不能变成「无权限」以外的行为：降级为查库
            log.warn("权限缓存读取失败 role={}: {}", role, e.getMessage());
        }

        List<String> codes = queryPermCodes(role);
        if (codes.isEmpty()) {
            return Collections.emptySet();
        }
        try {
            cacheService.addToSet(cacheKey, CACHE_TTL, codes.toArray(new String[0]));
        } catch (Exception e) {
            log.warn("权限缓存回填失败 role={}: {}", role, e.getMessage());
        }
        return Set.copyOf(codes);
    }

    /** 查库获取权限码；数据库异常视为「无权限」（安全优先，不放开） */
    private List<String> queryPermCodes(String role) {
        try {
            List<String> codes = sysUserMapper.selectPermCodesByRole(role);
            return codes == null ? Collections.emptyList() : codes;
        } catch (Exception e) {
            log.error("权限码查询失败 role={}: {}", role, e.getMessage(), e);
            return Collections.emptyList();
        }
    }
}
