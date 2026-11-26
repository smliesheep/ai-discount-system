package com.discount.ai.web.controller.chat;

import cn.dev33.satoken.stp.StpUtil;
import com.discount.ai.ai.agent.ReActAgentService;
import com.discount.ai.ai.chat.ChatMessageService;
import com.discount.ai.ai.chat.ChatSessionService;
import com.discount.ai.ai.chat.IntentRouter;
import com.discount.ai.common.result.PageResult;
import com.discount.ai.common.result.Result;
import com.discount.ai.web.annotation.RateLimit;
import com.discount.ai.model.dto.chat.ChatRequest;
import com.discount.ai.model.dto.chat.ChatResponse;
import com.discount.ai.model.dto.chat.ShoppingIntent;
import com.discount.ai.model.entity.AiChatMessage;
import com.discount.ai.model.entity.AiChatSession;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.discount.ai.dao.mapper.AiChatSessionMapper;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * AI 对话接口（见《开发设计文档》8.2.5）。
 *
 * <p>两个入口：
 * <ul>
 *   <li>{@code POST /api/ai/chat/stream}：SSE 流式，前端主用；</li>
 *   <li>{@code POST /api/ai/chat}：非流式，脚本/自动化验收入口（矩阵 S1-1）。</li>
 * </ul>
 *
 * <p><b>SSE 超时设置</b>：含工具调用的多步任务可能持续较久，
 * 因此 emitter 超时给到 180s（与 {@code app.ai.chat.stream-timeout-ms} 一致），
 * 避免"复杂任务进行到一半连接被服务端掐断"。
 */
@Slf4j
@RestController
@RequestMapping("/api/ai/chat")
@RequiredArgsConstructor
public class ChatController {

    /** SSE 通道超时（毫秒）；含工具的多步任务需要留足时间 */
    private static final long SSE_TIMEOUT_MS = 180_000L;

    private final ReActAgentService agentService;
    private final ChatSessionService sessionService;
    private final ChatMessageService messageService;
    private final IntentRouter intentRouter;
    private final AiChatSessionMapper sessionMapper;
    /** 延迟获取 ChatMemory，避免与其它 Bean 形成构造期循环依赖 */
    private final org.springframework.beans.factory.ObjectProvider<ChatMemory> chatMemoryProvider;

    /**
     * 流式对话。
     *
     * <p>注意：流式响应一旦建立（HTTP 200 + text/event-stream），
     * 后续的模型异常无法再用 HTTP 状态码表达，因此错误统一走 SSE 的 {@code error} 事件。
     */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @RateLimit(count = 20, seconds = 60)
    public SseEmitter stream(@Valid @RequestBody ChatRequest request) {
        Long userId = StpUtil.getLoginIdAsLong();
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        // 客户端断开时不做特殊处理，ReActAgentService 内部对发送失败已做降噪
        emitter.onTimeout(() -> log.debug("SSE 超时 conversation 请求被回收"));
        agentService.streamAnswer(userId, request.getSessionKey(), request.getQuestion(), emitter);
        return emitter;
    }

    /** 非流式对话（便于脚本验收与对接第三方） */
    @PostMapping
    @RateLimit(count = 30, seconds = 60)
    public Result<ChatResponse> chat(@Valid @RequestBody ChatRequest request) {
        Long userId = StpUtil.getLoginIdAsLong();
        return Result.ok(agentService.answer(userId, request.getSessionKey(), request.getQuestion()));
    }

    /** 单独的意图识别接口：便于前端做交互提示与调试 */
    @PostMapping("/intent")
    public Result<ShoppingIntent> intent(@Valid @RequestBody ChatRequest request) {
        return Result.ok(intentRouter.route(request.getQuestion()));
    }

    /** 我的会话列表（按最近活跃倒序） */
    @GetMapping("/sessions")
    public Result<PageResult<AiChatSession>> sessions(@RequestParam(defaultValue = "1") long pageNum,
                                                      @RequestParam(defaultValue = "20") long pageSize) {
        Long userId = StpUtil.getLoginIdAsLong();
        var page = sessionMapper.selectPage(
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(pageNum, Math.min(pageSize, 100)),
                Wrappers.<AiChatSession>lambdaQuery()
                        .eq(AiChatSession::getUserId, userId)
                        .orderByDesc(AiChatSession::getLastActiveAt));
        return Result.ok(com.discount.ai.dao.util.PageUtils.toResult(page));
    }

    /**
     * 会话消息（含工具调用过程）。
     * 归属校验必须做，否则遍历 sessionId 就能读到他人对话。
     */
    @GetMapping("/sessions/{sessionId}/messages")
    public Result<List<AiChatMessage>> messages(@PathVariable Long sessionId) {
        Long userId = StpUtil.getLoginIdAsLong();
        sessionService.mustOwn(userId, sessionId);
        return Result.ok(messageService.listBySession(sessionId));
    }

    /**
     * 删除会话：同时清理消息留痕与模型记忆。
     *
     * <p>记忆清理不可省——否则用户"删除会话"后新开同名会话，
     * 模型仍会带着旧上下文回答，属于明显的隐私与体验缺陷。
     */
    @DeleteMapping("/sessions/{sessionId}")
    public Result<Void> deleteSession(@PathVariable Long sessionId) {
        Long userId = StpUtil.getLoginIdAsLong();
        AiChatSession session = sessionService.mustOwn(userId, sessionId);
        sessionService.deleteSession(userId, sessionId);
        try {
            ChatMemory memory = chatMemoryProvider.getIfAvailable();
            if (memory != null) {
                memory.clear(session.getConversationId());
            }
        } catch (Exception e) {
            log.warn("清理会话记忆失败 conversationId={}: {}", session.getConversationId(), e.getMessage());
        }
        return Result.ok();
    }
}
