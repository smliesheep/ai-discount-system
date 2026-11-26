package com.discount.ai.web.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Arrays;
import java.util.List;

/**
 * 全局跨域配置（见《开发设计文档》7.7.1）。
 *
 * <p><b>生产注意</b>：一旦开启 {@code allowCredentials(true)}，
 * 就<b>不能</b>使用 {@code allowedOrigins("*")}——浏览器会直接拒绝该响应。
 * 因此这里只接受显式白名单，由 {@code app.cors.allowed-origins} 配置
 * （生产在 application-prod.yml 里覆盖为真实域名）。
 */
@Slf4j
@Configuration
public class CorsConfig implements WebMvcConfigurer {

    @Value("${app.cors.allowed-origins:http://localhost:5173}")
    private String allowedOrigins;

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        List<String> origins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();

        if (origins.contains("*")) {
            throw new IllegalStateException(
                    "app.cors.allowed-origins 不能为 '*'（allowCredentials=true 时浏览器会拒绝）。请配置具体域名。");
        }

        registry.addMapping("/**")
                .allowedOrigins(origins.toArray(new String[0]))
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS", "PATCH")
                .allowedHeaders("*")
                // 前端需要读取文件名做下载，必须显式暴露
                .exposedHeaders("Content-Disposition", "Content-Type", "Content-Length")
                .allowCredentials(true)
                .maxAge(3600);

        log.info("CORS 白名单: {}", origins);
    }
}
