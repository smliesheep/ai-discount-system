package com.discount.ai.ai.support;

import com.discount.ai.common.constant.AiConstants;
import org.springframework.ai.chat.model.ToolContext;

/**
 * 工具执行上下文读取。
 *
 * <p><b>为什么用 Spring AI 的 {@link ToolContext} 而不是 ThreadLocal</b>：
 * 工具是在响应式流（{@code Flux}）里被调用的，线程可能发生切换，
 * ThreadLocal 在工具方法里不可靠。{@code ToolContext} 由 Spring AI 显式传递，
 * 是官方支持的上下文机制。
 *
 * <p>同时保留一个进程内的"当前会话发射器"注册表（见 {@link ToolEventBus}），
 * 用于把工具调用过程实时推给前端 SSE。
 */
public final class ToolContextHelper {

    private ToolContextHelper() {
    }

    public static String conversationId(ToolContext ctx) {
        return str(ctx, AiConstants.CTX_CONVERSATION_ID);
    }

    public static Long sessionId(ToolContext ctx) {
        Object v = ctx == null ? null : ctx.getContext().get(AiConstants.CTX_SESSION_ID);
        return asLong(v);
    }

    public static Long userId(ToolContext ctx) {
        Object v = ctx == null ? null : ctx.getContext().get(AiConstants.CTX_USER_ID);
        return asLong(v);
    }

    private static String str(ToolContext ctx, String key) {
        Object v = ctx == null ? null : ctx.getContext().get(key);
        return v == null ? null : String.valueOf(v);
    }

    private static Long asLong(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(v));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
