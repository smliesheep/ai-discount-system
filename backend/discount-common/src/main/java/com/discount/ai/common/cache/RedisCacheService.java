package com.discount.ai.common.cache;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.Collections;
import java.util.Set;

/**
 * Redis 缓存实现。
 *
 * <p>关键设计：所有方法内部捕获异常并降级到 {@link LocalCacheService}。
 * 这样 Redis 短暂不可用时，AI 对话、检索等核心链路继续可用，
 * 仅限流/幂等的跨实例语义暂时退化为单机语义（记 WARN 日志便于告警）。
 */
@Slf4j
@RequiredArgsConstructor
public class RedisCacheService implements CacheService {

    private final StringRedisTemplate redis;
    private final LocalCacheService fallback = new LocalCacheService();

    private java.util.concurrent.atomic.AtomicBoolean degraded =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    @Override
    public void set(String key, String value, Duration ttl) {
        try {
            if (ttl == null || ttl.isZero() || ttl.isNegative()) {
                redis.opsForValue().set(key, value);
            } else {
                redis.opsForValue().set(key, value, ttl);
            }
            recovered();
        } catch (Exception e) {
            degrade(e);
            fallback.set(key, value, ttl);
        }
    }

    @Override
    public String get(String key) {
        try {
            String v = redis.opsForValue().get(key);
            recovered();
            return v;
        } catch (Exception e) {
            degrade(e);
            return fallback.get(key);
        }
    }

    @Override
    public boolean delete(String key) {
        try {
            return Boolean.TRUE.equals(redis.delete(key));
        } catch (Exception e) {
            degrade(e);
            return fallback.delete(key);
        }
    }

    @Override
    public boolean setIfAbsent(String key, String value, Duration ttl) {
        try {
            Boolean ok = (ttl == null || ttl.isZero() || ttl.isNegative())
                    ? redis.opsForValue().setIfAbsent(key, value)
                    : redis.opsForValue().setIfAbsent(key, value, ttl);
            recovered();
            return Boolean.TRUE.equals(ok);
        } catch (Exception e) {
            degrade(e);
            return fallback.setIfAbsent(key, value, ttl);
        }
    }

    @Override
    public long increment(String key, Duration ttlOnCreate) {
        try {
            Long v = redis.opsForValue().increment(key);
            if (v != null && v == 1L && ttlOnCreate != null && !ttlOnCreate.isZero()) {
                redis.expire(key, ttlOnCreate);
            }
            recovered();
            return v == null ? 0L : v;
        } catch (Exception e) {
            degrade(e);
            return fallback.increment(key, ttlOnCreate);
        }
    }

    @Override
    public long getCounter(String key) {
        try {
            String v = redis.opsForValue().get(key);
            return v == null ? 0L : Long.parseLong(v);
        } catch (Exception e) {
            degrade(e);
            return fallback.getCounter(key);
        }
    }

    @Override
    public void addToSet(String key, Duration ttl, String... values) {
        try {
            redis.opsForSet().add(key, values);
            if (ttl != null && !ttl.isZero()) {
                redis.expire(key, ttl);
            }
            recovered();
        } catch (Exception e) {
            degrade(e);
            fallback.addToSet(key, ttl, values);
        }
    }

    @Override
    public Set<String> membersOfSet(String key) {
        try {
            Set<String> members = redis.opsForSet().members(key);
            recovered();
            return members == null ? Collections.emptySet() : members;
        } catch (Exception e) {
            degrade(e);
            Set<String> local = fallback.membersOfSet(key);
            return local == null ? Collections.emptySet() : local;
        }
    }

    @Override
    public boolean ping() {
        try {
            String pong = redis.getConnectionFactory().getConnection().ping();
            recovered();
            return pong != null;
        } catch (Exception e) {
            degrade(e);
            return false;
        }
    }

    @Override
    public String backendName() {
        return degraded.get() ? "redis(degraded->local)" : "redis";
    }

    private void degrade(Exception e) {
        if (degraded.compareAndSet(false, true)) {
            log.warn("Redis 不可用，已降级为本地缓存（限流/幂等退化为单机语义）: {}", e.getMessage());
        }
    }

    private void recovered() {
        if (degraded.compareAndSet(true, false)) {
            log.info("Redis 已恢复，缓存回到分布式语义");
        }
    }
}
