package com.discount.ai.web.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.discount.ai.common.result.Result;
import com.discount.ai.model.dto.auth.LoginResult;
import com.discount.ai.model.dto.web.AuthDtos;
import com.discount.ai.model.entity.SysUser;
import com.discount.ai.service.user.UserService;
import com.discount.ai.web.aspect.PermissionAspect;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证接口。
 *
 * <p><b>角色写入会话是本控制器的关键副作用</b>：{@code PermissionAspect} 从
 * {@code StpUtil.getSession().get("roleCode", "USER")} 读取当前角色，
 * 因此登录与刷新成功后必须把 {@code SysUser.roleCode} 写进会话；
 * 否则管理端接口会一律按 USER 判定而返回 A0301。
 */
@Slf4j
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final UserService userService;

    /** 注册；返回用户 id */
    @PostMapping("/register")
    public Result<Long> register(@Valid @RequestBody AuthDtos.RegisterReq req) {
        Long userId = userService.register(req.username(), req.password(), req.nickname(), req.phone());
        return Result.ok(userId);
    }

    /** 登录；签发令牌并把角色码写入 Sa-Token 会话 */
    @PostMapping("/login")
    public Result<LoginResult> login(@Valid @RequestBody AuthDtos.LoginReq req, HttpServletRequest request) {
        LoginResult result = userService.login(req.username(), req.password(), clientIp(request));
        syncSession(result);
        return Result.ok(result);
    }

    /** 刷新令牌（旧令牌作废）；同样刷新会话中的角色码 */
    @PostMapping("/refresh")
    public Result<LoginResult> refresh(@Valid @RequestBody AuthDtos.RefreshReq req) {
        LoginResult result = userService.refresh(req.token());
        syncSession(result);
        return Result.ok(result);
    }

    /**
     * 登出：同时清会话与令牌。
     *
     * <p>读一遍会话里的角色码再登出，是因为登出后 {@code StpUtil.getSession()} 不再可用，
     * 这里把信息写进日志便于排查「登录态丢失」类问题。
     */
    @PostMapping("/logout")
    public Result<Void> logout() {
        Long userId = currentUserId();
        Object role = null;
        try {
            role = StpUtil.getSession().get(PermissionAspect.SESSION_ROLE_KEY);
        } catch (Exception e) {
            log.debug("登出读取会话失败（忽略）: {}", e.getMessage());
        }
        StpUtil.logout();
        log.info("用户登出 userId={} role={}", userId, role);
        return Result.ok();
    }

    // ------------------------------------------------------------------
    // 内部方法
    // ------------------------------------------------------------------

    /** 把登录结果的用户信息中的角色码写入当前令牌对应的会话 */
    private void syncSession(LoginResult result) {
        if (result == null || result.getUserInfo() == null) {
            return;
        }
        String roleCode = result.getUserInfo().getRoleCode();
        if (roleCode == null || roleCode.isBlank()) {
            // 兜底：回查用户表，避免角色缺失导致权限切面按 USER 误判
            SysUser user = userService.getByIdOrThrow(currentUserId());
            roleCode = user.getRoleCode();
        }
        StpUtil.getSession().set(PermissionAspect.SESSION_ROLE_KEY, roleCode);
        log.debug("会话角色已同步 userId={} role={}", result.getUserInfo().getId(), roleCode);
    }

    /** 当前登录用户 id；未登录返回 null（登录/注册等公开接口不会走到这里） */
    private Long currentUserId() {
        try {
            Object loginId = StpUtil.getLoginIdDefaultNull();
            if (loginId == null) {
                return null;
            }
            return Long.valueOf(String.valueOf(loginId));
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 取客户端 IP：{@code X-Forwarded-For} 可能被伪造，仅用于日志与风控线索，
     * 不参与任何安全判定。
     */
    private String clientIp(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
