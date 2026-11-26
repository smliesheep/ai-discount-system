package com.discount.ai.service.user.impl;

import cn.dev33.satoken.stp.SaTokenInfo;
import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.discount.ai.common.exception.BizException;
import com.discount.ai.common.result.ResultCode;
import com.discount.ai.common.util.MaskUtils;
import com.discount.ai.dao.mapper.SysUserMapper;
import com.discount.ai.model.dto.auth.LoginResult;
import com.discount.ai.model.dto.auth.UserInfoView;
import com.discount.ai.model.entity.SysUser;
import com.discount.ai.service.user.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 用户与认证服务实现。
 *
 * <p><b>职责</b>：注册（唯一性 + BCrypt 加密）、登录/刷新/登出（Sa-Token 签发令牌）、
 * 个人信息查询与修改。安全要点：
 * <ol>
 *   <li>登录时"用户名不存在"与"密码错误"返回<b>同一个错误码</b> {@link ResultCode#BAD_CREDENTIALS}，
 *       且两种情况都执行一次 BCrypt 校验，避免用户名枚举与响应时间差侧信道；</li>
 *   <li>对外返回的 {@link UserInfoView} 一律经 {@code MaskUtils} 脱敏，绝不带出口令字段；</li>
 *   <li>口令只存 BCrypt 哈希，明文不入库、不进日志。</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    /** 角色：普通用户 */
    private static final String ROLE_USER = "USER";
    /** 账号状态：正常 */
    private static final int STATUS_ENABLED = 1;

    /** 口令最短长度 */
    private static final int MIN_PASSWORD_LENGTH = 6;

    /**
     * 用户名不存在时用来"陪跑"一次 BCrypt 校验的哈希（明文为 password），
     * 目的是让两种失败分支的耗时接近，防止通过响应时间枚举用户名。
     */
    private static final String DUMMY_HASH =
            "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";

    private final SysUserMapper sysUserMapper;

    /**
     * BCrypt 编码器：直接持有实例而不依赖外部 Bean，避免与认证配置模块（另一人负责）耦合。
     * 单例线程安全。
     */
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    // ------------------------------------------------------------------
    // 注册 / 登录 / 令牌
    // ------------------------------------------------------------------

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long register(String username, String password, String nickname, String phone) {
        String name = username == null ? "" : username.trim();
        if (!StringUtils.hasText(name)) {
            throw new BizException(ResultCode.PARAM_INVALID, "用户名不能为空");
        }
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            throw new BizException(ResultCode.PARAM_INVALID, "密码长度不能少于 " + MIN_PASSWORD_LENGTH + " 位");
        }
        if (phone != null && StringUtils.hasText(phone) && !phone.trim().matches("\\d{6,20}")) {
            throw new BizException(ResultCode.PARAM_INVALID, "手机号格式不正确");
        }
        // 唯一性校验（并发下仍以 sys_user 唯一索引兜底）
        Long exists = sysUserMapper.selectCount(Wrappers.<SysUser>lambdaQuery().eq(SysUser::getUsername, name));
        if (exists != null && exists > 0) {
            throw new BizException(ResultCode.USERNAME_EXISTS);
        }

        SysUser user = new SysUser();
        user.setUsername(name);
        user.setPassword(passwordEncoder.encode(password));
        user.setNickname(StringUtils.hasText(nickname) ? nickname.trim() : name);
        user.setPhone(StringUtils.hasText(phone) ? phone.trim() : null);
        user.setRoleCode(ROLE_USER);
        user.setStatus(STATUS_ENABLED);
        try {
            sysUserMapper.insert(user);
        } catch (DuplicateKeyException e) {
            // 并发注册撞唯一索引
            throw new BizException(ResultCode.USERNAME_EXISTS);
        }
        log.info("用户注册成功 userId={} username={}", user.getId(), name);
        return user.getId();
    }

    @Override
    public LoginResult login(String username, String password, String ip) {
        String name = username == null ? "" : username.trim();
        if (!StringUtils.hasText(name) || !StringUtils.hasText(password)) {
            throw new BizException(ResultCode.BAD_CREDENTIALS);
        }
        SysUser user = sysUserMapper.selectOne(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getUsername, name)
                .last("LIMIT 1"));

        // 用户不存在：仍做一次 BCrypt 校验（等耗时），并且返回与密码错误相同的错误码
        if (user == null) {
            passwordEncoder.matches(password, DUMMY_HASH);
            log.info("登录失败（用户不存在） username={} ip={}", name, ip);
            throw new BizException(ResultCode.BAD_CREDENTIALS);
        }
        if (user.getStatus() == null || user.getStatus() != STATUS_ENABLED) {
            throw new BizException(ResultCode.ACCOUNT_DISABLED);
        }
        if (!StringUtils.hasText(user.getPassword()) || !passwordEncoder.matches(password, user.getPassword())) {
            log.info("登录失败（密码错误） userId={} ip={}", user.getId(), ip);
            throw new BizException(ResultCode.BAD_CREDENTIALS);
        }

        StpUtil.login(user.getId());
        LoginResult result = buildLoginResult(user);
        log.info("登录成功 userId={} username={} ip={}", user.getId(), name, ip);
        return result;
    }

    @Override
    public LoginResult refresh(String token) {
        if (!StringUtils.hasText(token)) {
            throw new BizException(ResultCode.TOKEN_NOT_REFRESHABLE);
        }
        Object loginId = StpUtil.getLoginIdByToken(token);
        if (loginId == null) {
            throw new BizException(ResultCode.TOKEN_NOT_REFRESHABLE);
        }
        Long userId;
        try {
            userId = Long.valueOf(String.valueOf(loginId));
        } catch (NumberFormatException e) {
            throw new BizException(ResultCode.TOKEN_NOT_REFRESHABLE);
        }
        SysUser user = getByIdOrThrow(userId);
        if (user.getStatus() == null || user.getStatus() != STATUS_ENABLED) {
            throw new BizException(ResultCode.ACCOUNT_DISABLED);
        }

        // 重新签发：StpUtil.login 会生成新 token 并写入当前请求上下文
        StpUtil.login(userId);
        String newToken = StpUtil.getTokenValue();

        // 令牌轮换：旧 token 立即失效（失败不影响刷新结果）
        if (StringUtils.hasText(newToken) && !newToken.equals(token)) {
            try {
                StpUtil.logoutByTokenValue(token);
            } catch (Exception e) {
                log.warn("旧令牌注销失败（忽略） userId={}: {}", userId, MaskUtils.sanitizeForLog(e.getMessage()));
            }
        }
        LoginResult result = buildLoginResult(user, newToken);
        log.info("令牌刷新成功 userId={}", userId);
        return result;
    }

    @Override
    public void logout(String token) {
        try {
            if (StringUtils.hasText(token)) {
                // Sa-Token 1.39 提供 logoutByTokenValue(String)；若版本不含该方法，可退化为 StpUtil.logout()
                StpUtil.logoutByTokenValue(token);
            } else {
                StpUtil.logout();
            }
        } catch (Exception e) {
            // 登出必须幂等：令牌已失效/非法不视为业务失败，仅记录
            log.warn("登出忽略异常: {}", MaskUtils.sanitizeForLog(e.getMessage()));
        }
    }

    // ------------------------------------------------------------------
    // 用户信息
    // ------------------------------------------------------------------

    @Override
    public SysUser getByIdOrThrow(Long userId) {
        if (userId == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ResultCode.NOT_FOUND, "用户不存在或已注销");
        }
        return user;
    }

    @Override
    public UserInfoView profile(Long userId) {
        return toView(getByIdOrThrow(userId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateProfile(Long userId, String nickname, String email, String avatarUrl) {
        SysUser user = getByIdOrThrow(userId);
        boolean changed = false;

        SysUser update = new SysUser();
        update.setId(user.getId());
        if (nickname != null) {
            if (!StringUtils.hasText(nickname)) {
                throw new BizException(ResultCode.PARAM_INVALID, "昵称不能为空");
            }
            update.setNickname(nickname.trim());
            changed = true;
        }
        if (email != null) {
            String mail = email.trim();
            if (StringUtils.hasText(mail) && !mail.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
                throw new BizException(ResultCode.PARAM_INVALID, "邮箱格式不正确");
            }
            update.setEmail(StringUtils.hasText(mail) ? mail : null);
            changed = true;
        }
        if (avatarUrl != null) {
            update.setAvatarUrl(StringUtils.hasText(avatarUrl) ? avatarUrl.trim() : null);
            changed = true;
        }
        if (!changed) {
            throw new BizException(ResultCode.PARAM_INVALID, "没有需要更新的内容");
        }
        // updateById 默认忽略 null 字段，这里只更新用户主动传入的字段
        sysUserMapper.updateById(update);
        log.info("用户资料更新 userId={}", userId);
    }

    @Override
    public String encodePassword(String raw) {
        return passwordEncoder.encode(raw);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void changePassword(Long userId, String rawPassword) {
        SysUser user = getByIdOrThrow(userId);
        if (rawPassword == null || rawPassword.length() < MIN_PASSWORD_LENGTH) {
            throw new BizException(ResultCode.PARAM_INVALID, "密码长度不能少于 " + MIN_PASSWORD_LENGTH + " 位");
        }
        SysUser update = new SysUser();
        update.setId(user.getId());
        update.setPassword(passwordEncoder.encode(rawPassword));
        sysUserMapper.updateById(update);
        log.info("用户口令已更新 userId={}", userId);
    }

    // ------------------------------------------------------------------
    // 内部方法
    // ------------------------------------------------------------------

    /** 组装登录结果：令牌取自当前上下文 */
    private LoginResult buildLoginResult(SysUser user) {
        return buildLoginResult(user, StpUtil.getTokenValue());
    }

    private LoginResult buildLoginResult(SysUser user, String token) {
        String tokenName = null;
        long expireAt = -1L;
        try {
            SaTokenInfo info = StpUtil.getTokenInfo();
            if (info != null) {
                tokenName = info.getTokenName();
                // getTokenTimeout() 单位是秒，-1 表示永不过期；换算成 epoch 秒
                long timeout = info.getTokenTimeout();
                expireAt = timeout > 0 ? System.currentTimeMillis() / 1000 + timeout : -1L;
            }
        } catch (Exception e) {
            log.warn("获取令牌信息失败 userId={}: {}", user.getId(), MaskUtils.sanitizeForLog(e.getMessage()));
        }
        return LoginResult.builder()
                .token(token)
                .tokenName(tokenName)
                .expireAt(expireAt)
                .userInfo(toView(user))
                .build();
    }

    /** 实体 → 对外视图（手机号、邮箱脱敏，epoch 毫秒） */
    private UserInfoView toView(SysUser user) {
        if (user == null) {
            return null;
        }
        return UserInfoView.builder()
                .id(user.getId())
                .username(user.getUsername())
                .nickname(user.getNickname())
                .phone(MaskUtils.phone(user.getPhone()))
                .email(MaskUtils.email(user.getEmail()))
                .avatarUrl(user.getAvatarUrl())
                .roleCode(user.getRoleCode())
                .createTime(toEpochMilli(user.getCreateTime()))
                .build();
    }

    private Long toEpochMilli(LocalDateTime time) {
        return time == null ? null : time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }
}
