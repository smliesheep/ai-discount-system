package com.discount.ai.common.cache;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 缓存自动装配。
 *
 * <p>{@code app.cache.type}：
 * <ul>
 *   <li>{@code local}（默认）：进程内缓存，无需 Redis；</li>
 *   <li>{@code redis}：使用 Redis，连接异常自动降级。</li>
 * </ul>
 */
@Slf4j
@Configuration
public class CacheAutoConfiguration {

    @Bean
    @ConditionalOnProperty(name = "app.cache.type", havingValue = "redis")
    public CacheService redisCacheService(ObjectProvider<StringRedisTemplate> templateProvider) {
        StringRedisTemplate template = templateProvider.getIfAvailable();
        if (template == null) {
            log.warn("app.cache.type=redis 但未配置 StringRedisTemplate，回退为本地缓存");
            return new LocalCacheService();
        }
        log.info("缓存后端: Redis");
        return new RedisCacheService(template);
    }

    @Bean
    @ConditionalOnMissingBean(CacheService.class)
    public CacheService localCacheService() {
        return new LocalCacheService();
    }
}
