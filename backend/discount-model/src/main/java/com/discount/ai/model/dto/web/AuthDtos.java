package com.discount.ai.model.dto.web;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 认证与用户中心接口的请求体（web 层入参）。
 *
 * <p>集中定义为 {@code record}：
 * <ul>
 *   <li>不可变，天然线程安全，避免 Controller 里出现可被复写的可变入参；</li>
 *   <li>Lombok 不参与，参数校验注解直接落在组件上，{@code @Valid} 可正常生效。</li>
 * </ul>
 *
 * <p>对应接口：{@code /api/auth/register|login|refresh}、{@code /api/user/profile}。
 */
public final class AuthDtos {

    private AuthDtos() {
    }

    /** POST /api/auth/register */
    public record RegisterReq(
            @NotBlank(message = "用户名不能为空")
            @Size(min = 3, max = 32, message = "长度需在 3-32 之间")
            @Pattern(regexp = "^[A-Za-z0-9_]+$", message = "只允许字母、数字与下划线")
            String username,

            @NotBlank(message = "密码不能为空")
            @Size(min = 6, max = 64, message = "长度需在 6-64 之间")
            String password,

            @Size(max = 32, message = "长度不能超过 32")
            String nickname,

            @Pattern(regexp = "^$|^\\d{6,20}$", message = "格式不正确")
            String phone) {
    }

    /** POST /api/auth/login */
    public record LoginReq(
            @NotBlank(message = "用户名不能为空")
            String username,

            @NotBlank(message = "密码不能为空")
            String password) {
    }

    /** POST /api/auth/refresh */
    public record RefreshReq(
            @NotBlank(message = "令牌不能为空")
            String token) {
    }

    /** PUT /api/user/profile（三个字段均可选，至少传一个由服务层校验） */
    public record ProfileUpdateReq(
            @Size(max = 32, message = "长度不能超过 32")
            String nickname,

            @Email(message = "邮箱格式不正确")
            @Size(max = 128, message = "长度不能超过 128")
            String email,

            @Size(max = 512, message = "长度不能超过 512")
            String avatarUrl) {
    }
}
