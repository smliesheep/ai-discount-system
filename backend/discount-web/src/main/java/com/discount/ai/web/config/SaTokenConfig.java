package com.discount.ai.web.config;

import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.stp.StpUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Sa-Token 鉴权配置（见《开发设计文档》7.7.4）。
 *
 * <p>鉴权策略：除放行清单外，所有接口都需要登录态。
 * 放行清单刻意收窄——商品/类目浏览、登录注册、文件下载（走签名校验）、
 * 健康检查与接口文档是唯一公开的部分。
 */
@Slf4j
@Configuration
public class SaTokenConfig implements WebMvcConfigurer {

    /** 公开路径：不需要登录态 */
    private static final String[] PUBLIC_PATHS = {
            // 认证
            "/api/auth/login",
            "/api/auth/register",
            "/api/auth/refresh",
            // 公开浏览
            "/api/category/**",
            "/api/product/list",
            "/api/product/*",
            "/api/promotion/rules",
            "/api/coupon/templates",
            // 文件下载：自带签名校验（见 FileController）
            "/api/file/**",
            // 健康检查与文档
            "/api/ai/kb/health",
            // MCP 协议端点：MCP 客户端（MCP Inspector / 第三方 AI 应用）不携带登录态，
            // 协议端点本身无法走 Sa-Token 鉴权。
            // 安全边界：对外暴露的工具全部只读（优惠计算/商品查询/有效优惠列表），
            // 且 app.mcp.server.enabled=false（默认）时根本不注册任何工具。
            // 生产环境如需限制访问，请在基础设施层控制（Nginx IP 白名单 / 内网 ACL / 网关鉴权），
            // 而不是依赖应用层 token。
            "/mcp/**",
            "/actuator/**",
            "/error",
            "/favicon.ico",
            // 静态资源（若前端由本服务托管）
            "/", "/index.html", "/assets/**", "/static/**"
    };

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new SaInterceptor(handle -> StpUtil.checkLogin()))
                .addPathPatterns("/**")
                .excludePathPatterns(PUBLIC_PATHS);
        log.info("Sa-Token 拦截器已注册，公开路径 {} 条", PUBLIC_PATHS.length);
    }

    /*
     * 关于 JWT 模式（重要，勿随意加回）：
     *
     * 这里刻意**不**手工注册 `@Bean StpLogicJwtForSimple`。
     * 实测教训：手工声明 StpLogic Bean 只是放进 Spring 容器，Sa-Token 的
     * 全局逻辑仍走默认 UUID 实现，于是出现"登录签发的是 JWT 字符串、
     * 校验却按 UUID 处理"的错配——表现为同一个 token 在部分接口通过、
     * 部分接口被判未登录（极难定位）。
     *
     * 正确做法是使用官方 starter 的配置项（见 application.yml）：
     *   sa-token.token-style: jwt        # 纯 JWT 模式
     *   sa-token.jwt-secret-key: <>=32位>
     * 由 `sa-token-jwt` 依赖 + Spring Boot 自动装配接管，token 无状态、可水平扩展。
     */
}
