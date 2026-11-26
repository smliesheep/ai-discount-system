package com.discount.ai.ai.support;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 当前对话的 SSE 发射器注册表。
 *
 * <p><b>为什么需要它</b>：工具方法由 Spring AI 在响应式流中调用，
 * 工具内部拿不到 HTTP 层的 {@link SseEmitter}；而"工具调用过程可视化"
 * 要求把 {@code tool_call / tool_result} 事件实时推给前端。
 * 因此以 conversationId 为键注册发射器，工具侧按会话查回来推送。
 *
 * <p>生命周期：对话开始注册，对话结束（或异常）注销，避免内存泄漏。
 */
@Slf4j
@Component
public class ToolEventBus {

    private final Map<String, SseEmitter> emitters = new ConcurrentHashMap<>();

    public void register(String conversationId, SseEmitter emitter) {
        if (conversationId != null && emitter != null) {
            emitters.put(conversationId, emitter);
        }
    }

    public void unregister(String conversationId) {
        if (conversationId != null) {
            emitters.remove(conversationId);
        }
    }

    public SseEmitter get(String conversationId) {
        return conversationId == null ? null : emitters.get(conversationId);
    }

    public int size() {
        return emitters.size();
    }
}
