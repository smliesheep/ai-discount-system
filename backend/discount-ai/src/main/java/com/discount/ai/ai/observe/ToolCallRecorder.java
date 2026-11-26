package com.discount.ai.ai.observe;

import com.discount.ai.ai.support.SseEventPublisher;
import com.discount.ai.ai.support.ToolEventBus;
import com.discount.ai.common.util.JsonUtils;
import com.discount.ai.common.util.MaskUtils;
import com.discount.ai.dao.mapper.AiToolInvocationLogMapper;
import com.discount.ai.model.dto.chat.ToolCallView;
import com.discount.ai.model.entity.AiToolInvocationLog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 工具调用记录与过程外化（见《开发设计文档》7.5.8）。
 *
 * <p>一次工具调用会产生三份产物，本类统一负责：
 * <ol>
 *   <li><b>落库</b>：{@code ai_tool_invocation_log}（可观测性核心表，含耗时与成败）；</li>
 *   <li><b>SSE 推送</b>：{@code tool_call}/{@code tool_result} 事件，驱动前端"工具卡片"；</li>
 *   <li><b>过程缓冲</b>：供非流式接口在响应里一次性返回工具调用清单。</li>
 * </ol>
 *
 * <p>落库失败只告警不抛异常——工具调用记录属于观测能力，
 * 不应因为日志表写失败而让用户的购物咨询失败。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ToolCallRecorder {

    private static final int DIGEST_MAX = 1000;

    private final AiToolInvocationLogMapper logMapper;
    private final SseEventPublisher publisher;
    private final ToolEventBus eventBus;

    /** conversationId -> 本次请求的工具调用清单（非流式接口用，取走后清空） */
    private final Map<String, List<ToolCallView>> buffers = new ConcurrentHashMap<>();

    public void record(String conversationId, Long sessionId, Long userId,
                       String toolName, String argsJson, String resultDigest,
                       boolean success, String errorMsg, int costMs, String callId) {
        // 1. 落库
        try {
            AiToolInvocationLog entity = new AiToolInvocationLog();
            entity.setConversationId(conversationId);
            entity.setSessionId(sessionId);
            entity.setUserId(userId);
            entity.setToolName(toolName);
            entity.setArgsJson(MaskUtils.truncate(MaskUtils.sanitizeForLog(argsJson), DIGEST_MAX));
            entity.setResultDigest(MaskUtils.truncate(resultDigest, DIGEST_MAX));
            entity.setSuccess(success ? 1 : 0);
            entity.setErrorMsg(MaskUtils.truncate(errorMsg, 500));
            entity.setDurationMs(costMs);
            logMapper.insert(entity);
        } catch (Exception e) {
            log.warn("工具调用日志落库失败 tool={}: {}", toolName, e.getMessage());
        }

        // 2. 组装视图（SSE 与缓冲共用）
        // callId 由 notifyStart 生成并传入，必须与 tool_call 事件保持一致——
        // 前端严格按 callId 把 tool_result 回填到已有卡片上，一旦不一致，
        // 结果会另起一张新卡片，而原来那张永远停在"执行中"，最终被标记为失败。
        ToolCallView view = ToolCallView.builder()
                .name(toolName)
                .callId(callId != null ? callId : newCallId(conversationId, toolName))
                .args(MaskUtils.truncate(MaskUtils.sanitizeForLog(argsJson), DIGEST_MAX))
                .result(MaskUtils.truncate(resultDigest, DIGEST_MAX))
                .success(success)
                .costMs(costMs)
                .error(errorMsg)
                .build();

        // 3. SSE：有活跃连接时才推
        SseEmitter emitter = eventBus.get(conversationId);
        if (emitter != null) {
            publisher.toolResult(emitter, toolName, view.getCallId(), success,
                    view.getResult(), costMs, errorMsg);
        }

        // 4. 缓冲（非流式接口读取）
        if (conversationId != null) {
            buffers.computeIfAbsent(conversationId, k -> Collections.synchronizedList(new ArrayList<>()))
                    .add(view);
        }

        log.debug("工具调用记录 tool={} success={} cost={}ms", toolName, success, costMs);
    }

    /**
     * 推送 {@code tool_call} 事件（在工具真正开始执行前调用，让前端立刻出现"执行中"卡片）。
     *
     * @return 本次调用的 callId。<b>调用方必须把它传给 {@link #record}</b>，
     *         这样 {@code tool_call} 与 {@code tool_result} 才能被前端配对到同一张卡片上。
     */
    public String notifyStart(String conversationId, String toolName, String argsJson, int round) {
        String callId = newCallId(conversationId, toolName);
        SseEmitter emitter = eventBus.get(conversationId);
        if (emitter != null) {
            publisher.toolCall(emitter, toolName, callId, round,
                    MaskUtils.truncate(MaskUtils.sanitizeForLog(argsJson), DIGEST_MAX));
        }
        return callId;
    }

    /**
     * 生成一次工具调用的唯一标识。
     *
     * <p>用 {@code nanoTime} 而不是"轮次"：同一轮内可能多次调用同一个工具，
     * 用轮次会让这些卡片互相覆盖；而每次调用必须独立成卡。
     */
    private String newCallId(String conversationId, String toolName) {
        return (conversationId == null ? "-" : conversationId) + ":" + toolName + ":" + System.nanoTime();
    }

    /** 取走并清空某会话累积的工具调用视图 */
    public List<ToolCallView> drain(String conversationId) {
        if (conversationId == null) {
            return List.of();
        }
        List<ToolCallView> list = buffers.remove(conversationId);
        return list == null ? List.of() : List.copyOf(list);
    }

    /** 序列化入参，供工具切面调用 */
    public String toJson(Object args) {
        return JsonUtils.toJson(args);
    }
}
