package com.discount.ai.common.cache;

import java.time.Duration;
import java.util.Set;

/**
 * 缓存抽象。
 *
 * <p>设计原因：Redis 是生产形态（限流、幂等、权限缓存、SSE 事件缓冲都需要共享状态），
 * 但本机开发环境可能没有 Redis。若直接把 Redis 调用写死在业务代码里，
 * 没有 Redis 时应用会启动失败或功能不可用。
 *
 * <p>因此抽象为接口，提供两种实现：
 * <ul>
 *   <li>{@link RedisCacheService}：Redis 实现（{@code app.cache.type=redis}），
 *       连接异常时自动降级到本地实现，保证 AI 对话等核心链路不中断；</li>
 *   <li>{@link LocalCacheService}：进程内实现（默认），单机开发/演示可用。</li>
 * </ul>
 *
 * <p>切换方式：{@code app.cache.type=redis|local}。
 */
public interface CacheService {

    // ---------------- 字符串 ----------------

    void set(String key, String value, Duration ttl);

    String get(String key);

    boolean delete(String key);

    /** 仅当 key 不存在时写入；返回 true 表示本次写入成功（用于幂等） */
    boolean setIfAbsent(String key, String value, Duration ttl);

    // ---------------- 计数 ----------------

    /** 自增并返回当前值；首次写入时设置 TTL */
    long increment(String key, Duration ttlOnCreate);

    long getCounter(String key);

    // ---------------- 集合（角色权限） ----------------

    void addToSet(String key, Duration ttl, String... values);

    Set<String> membersOfSet(String key);

    // ---------------- 连通性 ----------------

    /** 探活：用于 /api/ai/kb/health */
    boolean ping();

    String backendName();
}
