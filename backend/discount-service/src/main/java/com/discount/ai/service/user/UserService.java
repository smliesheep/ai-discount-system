package com.discount.ai.service.user;

import com.discount.ai.model.dto.auth.LoginResult;
import com.discount.ai.model.dto.auth.UserInfoView;
import com.discount.ai.model.entity.SysUser;

/**
 * 用户与认证服务。
 */
public interface UserService {

    /** 注册，返回用户 id */
    Long register(String username, String password, String nickname, String phone);

    /** 登录，返回 token 与用户信息 */
    LoginResult login(String username, String password, String ip);

    /** 刷新 token */
    LoginResult refresh(String token);

    void logout(String token);

    SysUser getByIdOrThrow(Long userId);

    /** 返回脱敏后的用户信息 */
    UserInfoView profile(Long userId);

    void updateProfile(Long userId, String nickname, String email, String avatarUrl);

    /** 校验 BCrypt 口令（工具类，供启动初始化使用） */
    String encodePassword(String raw);

    /** 管理员改密 */
    void changePassword(Long userId, String rawPassword);
}
