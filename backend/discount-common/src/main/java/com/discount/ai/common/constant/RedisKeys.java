package com.discount.ai.common.constant;

/**
 * Redis key 命名规范（所有 key 统一在此定义，避免散落）。
 */
public final class RedisKeys {

    private RedisKeys() {
    }

    private static final String PREFIX = "aidis:";

    /** 角色权限集合（AOP 权限校验缓存） */
    public static String permission(String roleCode) {
        return PREFIX + "perm:" + roleCode;
    }

    /** 限流计数 */
    public static String rateLimit(String key) {
        return PREFIX + "rl:" + key;
    }

    /** 幂等标记 */
    public static String idempotent(Long userId, String method, String bizKey) {
        return PREFIX + "idem:" + userId + ":" + method + ":" + bizKey;
    }

    /** 联网搜索结果缓存（避免模型重复搜索烧配额） */
    public static String webSearch(String queryHash) {
        return PREFIX + "ws:" + queryHash;
    }

    /** SSE 断线续传的事件缓冲 */
    public static String sseEvents(String conversationId) {
        return PREFIX + "sse:" + conversationId;
    }

    /** 用户当日 token 用量（配额控制，快速读取） */
    public static String tokenQuota(Long userId, String date) {
        return PREFIX + "tok:" + userId + ":" + date;
    }

    /** MCP 远端服务熔断计数 */
    public static String mcpCircuit(String serverName) {
        return PREFIX + "mcp:cb:" + serverName;
    }

    /** ETL 互斥锁（防止并发全量重建） */
    public static String etlLock() {
        return PREFIX + "etl:lock";
    }
}
