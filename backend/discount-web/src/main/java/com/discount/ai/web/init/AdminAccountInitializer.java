package com.discount.ai.web.init;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.discount.ai.dao.mapper.SysUserMapper;
import com.discount.ai.model.entity.SysUser;
import com.discount.ai.service.user.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 管理员账号初始化。
 *
 * <p>为什么放在应用启动而不是 SQL 脚本里：BCrypt 密文每盐值不同，
 * 写死在 SQL 里既不安全也不好维护。这里在启动时把 admin 的初始口令
 * 编码后写入数据库（仅当当前值不是合法 BCrypt 密文时，避免覆盖已改的密码）。
 */
@Slf4j
@Component
@Order(1)
@RequiredArgsConstructor
public class AdminAccountInitializer implements ApplicationRunner {

    private final SysUserMapper userMapper;
    private final UserService userService;

    @Value("${app.init.admin-username:admin}")
    private String adminUsername;

    @Value("${app.init.admin-default-password:Admin@123}")
    private String defaultPassword;

    @Override
    public void run(ApplicationArguments args) {
        SysUser admin = userMapper.selectOne(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getUsername, adminUsername)
                .last("LIMIT 1"));
        if (admin == null) {
            log.warn("未找到管理员账号 {}（请确认已执行 sql/data-init.sql）", adminUsername);
            return;
        }
        String pwd = admin.getPassword();
        // BCrypt 密文固定以 $2a$ / $2b$ / $2y$ 开头且长度为 60
        boolean alreadyHashed = pwd != null && pwd.length() == 60 && pwd.startsWith("$2");
        if (alreadyHashed) {
            log.info("管理员账号 {} 口令已是 BCrypt 密文，跳过初始化", adminUsername);
            return;
        }
        userService.changePassword(admin.getId(), defaultPassword);
        log.warn("管理员账号 {} 初始口令已写入（默认 {}）——首次登录后请立即修改", adminUsername, defaultPassword);
    }
}
