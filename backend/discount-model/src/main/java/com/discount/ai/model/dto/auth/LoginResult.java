package com.discount.ai.model.dto.auth;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 登录/刷新结果。
 *
 * <p>职责：承载 Sa-Token 签发的访问令牌与登录用户信息，
 * 供前端写入请求头（默认头名以 {@link #tokenName} 为准）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LoginResult implements Serializable {

    /** 访问令牌 */
    private String token;

    /** 令牌请求头名（Sa-Token 默认 satoken） */
    private String tokenName;

    /** 令牌过期时间，epoch 秒；-1 表示永不过期 */
    private Long expireAt;

    /** 脱敏后的用户信息 */
    private UserInfoView userInfo;
}
