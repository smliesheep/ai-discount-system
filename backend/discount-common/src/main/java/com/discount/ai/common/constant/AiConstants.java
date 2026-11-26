package com.discount.ai.common.constant;

/**
 * AI 相关常量。
 */
public final class AiConstants {

    private AiConstants() {
    }

    // ---------- SSE 事件名（见《开发设计文档》8.3） ----------
    public static final String SSE_SESSION = "session";
    public static final String SSE_MESSAGE = "message";
    public static final String SSE_TOOL_CALL = "tool_call";
    public static final String SSE_TOOL_RESULT = "tool_result";
    public static final String SSE_DONE = "done";
    public static final String SSE_ERROR = "error";

    // ---------- 消息角色 ----------
    public static final String ROLE_USER = "user";
    public static final String ROLE_ASSISTANT = "assistant";
    public static final String ROLE_SYSTEM = "system";
    public static final String ROLE_TOOL = "tool";

    // ---------- token 用量场景 ----------
    public static final String SCENE_CHAT = "CHAT";
    public static final String SCENE_INTENT = "INTENT";
    public static final String SCENE_RAG_REWRITE = "RAG_REWRITE";
    public static final String SCENE_RAG_EXPAND = "RAG_EXPAND";
    public static final String SCENE_EMBED = "EMBED";

    // ---------- 文档类型 ----------
    public static final String DOC_TYPE_PROMOTION = "PROMOTION";
    public static final String DOC_TYPE_COUPON = "COUPON";
    public static final String DOC_TYPE_PRODUCT = "PRODUCT";
    public static final String DOC_TYPE_POLICY = "POLICY";
    public static final String DOC_TYPE_MANUAL = "MANUAL";

    // ---------- 元信息键（见《开发设计文档》6.3.1） ----------
    public static final String META_DOC_KEY = "docKey";
    public static final String META_DOC_TYPE = "docType";
    public static final String META_VERSION = "version";
    public static final String META_SOURCE_TABLE = "sourceTable";
    public static final String META_TITLE = "title";
    public static final String META_CHUNK_INDEX = "chunkIndex";
    public static final String META_CATEGORY_ID = "categoryId";
    public static final String META_BRAND = "brand";
    public static final String META_PRICE = "price";
    public static final String META_PROMO_TYPE = "promoType";
    public static final String META_STACKABLE = "stackable";
    public static final String META_EFFECTIVE_FROM = "effectiveFrom";
    public static final String META_EFFECTIVE_TO = "effectiveTo";

    // ---------- ETL ----------
    public static final String ETL_FULL = "FULL";
    public static final String ETL_INCREMENTAL = "INCREMENTAL";
    public static final String ETL_STATUS_RUNNING = "RUNNING";
    public static final String ETL_STATUS_SUCCESS = "SUCCESS";
    public static final String ETL_STATUS_FAILED = "FAILED";

    // ---------- 会话上下文键（ToolContext） ----------
    public static final String CTX_CONVERSATION_ID = "conversationId";
    public static final String CTX_USER_ID = "userId";
    public static final String CTX_SESSION_ID = "sessionId";
}
