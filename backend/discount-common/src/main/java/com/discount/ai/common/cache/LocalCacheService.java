package com.discount.ai.common.cache;

import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 进程内缓存实现（默认）。
 *
 * <p>适用：单机开发、演示、单元测试。生产多实例部署必须切换为
 * {@code app.cache.type=redis}，否则限流与幂等无法跨实例生效。
 */
@Slf4j
public class LocalCacheService implements CacheService {

    private record Entry(String value, long expireAt, Long counter) {
        boolean expired() {
            return expireAt > 0 && System.currentTimeMillis() > expireAt;
        }
    }

    private final Map<String, Entry> store = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> sets = new ConcurrentHashMap<>();

    public LocalCacheService() {
        log.warn("缓存后端: 本地内存（app.cache.type=local）。多实例部署请切换为 redis。");
    }

    @Override
    public void set(String key, String value, Duration ttl) {
        store.put(key, new Entry(value, expireAt(ttl), null));
    }

    @Override
    public String get(String key) {
        Entry e = store.get(key);
        if (e == null) {
            return null;
        }
        if (e.expired()) {
            store.remove(key);
            return null;
        }
        return e.value();
    }

    @Override
    public boolean delete(String key) {
        sets.remove(key);
        return store.remove(key) != null;
    }

    @Override
    public boolean setIfAbsent(String key, String value, Duration ttl) {
        long now = System.currentTimeMillis();
        Entry existing = store.get(key);
        if (existing != null && existing.expired()) {
            store.remove(key, existing);
        }
        Entry created = new Entry(value, expireAt(ttl), null);
        // computeIfAbsent 保证原子性
        return store.compute(key, (k, cur) -> {
            if (cur == null) {
                return created;
            }
            return cur;
        }) == created;
    }

    @Override
    public long increment(String key, Duration ttlOnCreate) {
        long now = System.currentTimeMillis();
        Entry updated = store.compute(key, (k, cur) -> {
            if (cur == null || cur.expired()) {
                return new Entry(null, expireAt(ttlOnCreate), 1L);
            }
            return new Entry(cur.value(), cur.expireAt(),
                    (cur.counter() == null ? 0L : cur.counter()) + 1);
        });
        return updated.counter() == null ? 0L : updated.counter();
    }

    @Override
    public long getCounter(String key) {
        Entry e = store.get(key);
        if (e == null || e.expired() || e.counter() == null) {
            return 0L;
        }
        return e.counter();
    }

    @Override
    public void addToSet(String key, Duration ttl, String... values) {
        Set<String> set = sets.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet());
        for (String v : values) {
            set.add(v);
        }
        // 集合 TTL 由下次调用覆盖；本地实现仅记录大致过期时间，简化处理
    }

    @Override
    public Set<String> membersOfSet(String key) {
        return sets.get(key);
    }

    @Override
    public boolean ping() {
        return true;
    }

    @Override
    public String backendName() {
        return "local";
    }

    private static long expireAt(Duration ttl) {
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            return 0L;
        }
        return System.currentTimeMillis() + ttl.toMillis();
    }
}
