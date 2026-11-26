package com.discount.ai.web.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.discount.ai.common.result.Result;
import com.discount.ai.model.dto.auth.UserInfoView;
import com.discount.ai.model.dto.web.AuthDtos;
import com.discount.ai.service.user.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户中心接口。用户 id 一律取自 Sa-Token 登录态，绝不接受前端传入的 userId，
 * 从接口形状上杜绝横向越权。
 */
@RestController
@RequestMapping("/api/user")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    /** 个人信息（手机号、邮箱已脱敏） */
    @GetMapping("/profile")
    public Result<UserInfoView> profile() {
        return Result.ok(userService.profile(StpUtil.getLoginIdAsLong()));
    }

    /** 修改昵称 / 邮箱 / 头像；三个字段均可选 */
    @PutMapping("/profile")
    public Result<Void> updateProfile(@Valid @RequestBody AuthDtos.ProfileUpdateReq req) {
        userService.updateProfile(StpUtil.getLoginIdAsLong(),
                req.nickname(), req.email(), req.avatarUrl());
        return Result.ok();
    }
}
