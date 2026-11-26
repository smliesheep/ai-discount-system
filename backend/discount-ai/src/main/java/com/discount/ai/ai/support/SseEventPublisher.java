package com.discount.ai.ai.support;

import com.discount.ai.common.constant.AiConstants;
import com.discount.ai.common.util.JsonUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * SSE 事件推送（协议见《开发设计文档》8.3）。
 *
 * <p>事件类型：{@code session / tool_call / tool_result / message / done / error}。
 * 每个事件都带 {@code id}，用于客户端断线后通过 {@code Last-Event-ID} 续传；
 * 同时发送 {@code X-Accel-Buffering: no} 由 Nginx 侧关闭缓冲（见部署配置），
 * 服务端这里通过立即 flush 保证"逐字出现"而不是攒批。
 */
@Slf4j
@Component
public class SseEventPublisher {

    /** 事件序号，保证 SSE 的 id 单调递增，便于续传定位 */
    private final AtomicLong eventSeq = new AtomicLong();

    public void session(SseEmitter emitter, String conversationId, Long sessionId, int msgIndex) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("conversationId", conversationId);
        data.put("sessionId", sessionId);
        data.put("msgIndex", msgIndex);
        send(emitter, AiConstants.SSE_SESSION, data);
    }

    /** 回答文本增量 */
    public void message(SseEmitter emitter, String delta) {
        if (delta == null || delta.isEmpty()) {
            return;
        }
        send(emitter, AiConstants.SSE_MESSAGE, Map.of("delta", delta));
    }

    public void toolCall(SseEmitter emitter, String name, String callId, int round, String args) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", name);
        data.put("callId", callId);
        data.put("round", round);
        data.put("args", args);
        send(emitter, AiConstants.SSE_TOOL_CALL, data);
    }

    public void toolResult(SseEmitter emitter, String name, String callId, boolean success,
                           String result, Integer costMs, String error) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", name);
        data.put("callId", callId);
        data.put("success", success);
        data.put("result", result);
        data.put("costMs", costMs);
        if (error != null) {
            data.put("error", error);
        }
        send(emitter, AiConstants.SSE_TOOL_RESULT, data);
    }

    public void done(SseEmitter emitter, Integer promptTokens, Integer completionTokens, long latencyMs) {
        Map<String, Object> usage = new LinkedHashMap<>();
        usage.put("promptTokens", promptTokens);
        usage.put("completionTokens", completionTokens);
        usage.put("totalTokens", (promptTokens == null ? 0 : promptTokens)
                + (completionTokens == null ? 0 : completionTokens));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("finish", true);
        data.put("usage", usage);
        data.put("latencyMs", latencyMs);
        send(emitter, AiConstants.SSE_DONE, data);
    }

    public void error(SseEmitter emitter, String code, String message) {
        send(emitter, AiConstants.SSE_ERROR, Map.of("code", code, "message", message));
    }

    /**
     * 发送事件。客户端已断开时只记录 debug 日志——这不是服务端错误，
     * 不应把"用户关掉了页面"升级成异常打断正在进行的流程。
     */
    public void send(SseEmitter emitter, String event, Object data) {
        if (emitter == null) {
            return;
        }
        try {
            emitter.send(SseEmitter.event()
                    .id(String.valueOf(eventSeq.incrementAndGet()))
                    .name(event)
                    .data(JsonUtils.toJson(data), MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            log.debug("SSE 发送失败（客户端可能已断开）: event={} reason={}", event, e.getMessage());
        } catch (Exception e) {
            log.warn("SSE 发送异常: event={} reason={}", event, e.getMessage());
        }
    }
}
