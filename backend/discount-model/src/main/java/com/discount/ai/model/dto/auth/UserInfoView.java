package com.discount.ai.model.dto.auth;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 用户信息视图（对外返回）。
 *
 * <p>职责：认证/个人中心接口的出参载体。<b>phone 与 email 必须已脱敏</b>
 * （由 {@code MaskUtils} 处理），此对象不允许承载明文手机号、邮箱与任何口令字段。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserInfoView implements Serializable {

    private Long id;
    private String username;
    private String nickname;
    /** 脱敏后手机号：138****8888 */
    private String phone;
    /** 脱敏后邮箱：ab***@example.com */
    private String email;
    private String avatarUrl;
    /** USER / ADMIN */
    private String roleCode;
    /** 注册时间，epoch 毫秒（前端 new Date(createTime) 可直接使用） */
    private Long createTime;
}
