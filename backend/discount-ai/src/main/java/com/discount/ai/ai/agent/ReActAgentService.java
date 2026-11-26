package com.discount.ai.ai.agent;

import com.discount.ai.ai.chat.ChatMessageService;
import com.discount.ai.ai.chat.ChatSessionService;
import com.discount.ai.ai.chat.IntentRouter;
import com.discount.ai.ai.config.AiProperties;
import com.discount.ai.ai.observe.TokenUsageRecorder;
import com.discount.ai.ai.observe.ToolCallRecorder;
import com.discount.ai.ai.support.SseEventPublisher;
import com.discount.ai.ai.support.ToolEventBus;
import com.discount.ai.common.constant.AiConstants;
import com.discount.ai.common.exception.BizException;
import com.discount.ai.common.result.ResultCode;
import com.discount.ai.model.dto.chat.ChatResponse;
import com.discount.ai.model.dto.chat.ShoppingIntent;
import com.discount.ai.model.entity.AiChatSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Flux;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * ReAct 智能体核心（见《开发设计文档》7.4）。
 *
 * <p><b>为什么不需要手写 Thought/Action 解析</b>：Spring AI 的工具调用（function calling）
 * 已内建"模型决定调用工具 → 框架执行 → 结果回灌模型 → 继续推理"的循环。
 * 本类的职责因此收敛为四件事：
 * <ol>
 *   <li><b>上下文准备</b>：把 conversationId / sessionId / userId 放进 {@code ToolContext}
 *       （工具侧靠它做数据隔离，见 {@code ToolContextHelper}）；</li>
 *   <li><b>工具集裁剪</b>：按意图决定暴露哪些工具，减少误调用与 token 消耗；</li>
 *   <li><b>过程外化</b>：把工具调用与文本增量实时推给前端（SSE）；</li>
 *   <li><b>留痕与计量</b>：全量消息落库、token 记账、配额校验。</li>
 * </ol>
 *
 * <p><b>降级策略</b>：模型侧异常（限流/超时/欠费）统一转成 SSE 的 error 事件与友好文案，
 * 绝不把 5xx 抛给已经建立连接的流式请求——客户端此时无法通过 HTTP 状态码感知失败。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReActAgentService {

    private final ChatClient shoppingChatClient;
    private final org.springframework.ai.chat.model.ChatModel chatModel;
    private final ToolRegistry toolRegistry;
    private final IntentRouter intentRouter;
    private final ChatSessionService sessionService;
    private final ChatMessageService messageService;
    private final TokenUsageRecorder tokenRecorder;
    private final ToolCallRecorder toolCallRecorder;
    private final SseEventPublisher publisher;
    private final ToolEventBus toolEventBus;
    private final AiProperties props;

    // ========================================================================
    // 流式对话
    // ========================================================================

    /**
     * 流式回答：以 SSE 逐步推送文本与工具事件。
     *
     * @param userId     当前登录用户（由 Controller 从鉴权上下文取得）
     * @param sessionKey 会话标识，为空表示新建会话
     * @param question   用户问题
     * @param emitter    SSE 通道
     */
    public void streamAnswer(Long userId, String sessionKey, String question, SseEmitter emitter) {
        long start = System.currentTimeMillis();

        // 0. 配额前置校验：避免"聊到一半才失败"
        tokenRecorder.checkQuota(userId);

        // 1. 会话准备（会话隔离规则 conversationId = userId:sessionKey）
        AiChatSession session = sessionService.ensureSession(userId, sessionKey, question);
        String conversationId = session.getConversationId();
        toolEventBus.register(conversationId, emitter);

        try {
            publisher.session(emitter, conversationId, session.getId(), 1);
            messageService.saveUser(session.getId(), conversationId, question);

            // 2. 意图识别（失败自动降级，不阻断对话）
            ShoppingIntent intent = intentRouter.route(question);

            // 3. 工具集按意图裁剪
            ToolCallback[] tools = props.getChat().isToolsEnabled()
                    ? toolRegistry.forIntent(intent)
                    : new ToolCallback[0];
            log.debug("对话开始 conversationId={} 意图={} 暴露工具数={}",
                    conversationId, intent == null ? "-" : intent.getIntent(), tools.length);

            // 4. 组装请求：记忆（Advisor 内部处理）+ 工具上下文
            Map<String, Object> toolContext = new HashMap<>();
            toolContext.put(AiConstants.CTX_CONVERSATION_ID, conversationId);
            toolContext.put(AiConstants.CTX_SESSION_ID, session.getId());
            toolContext.put(AiConstants.CTX_USER_ID, userId);

            StringBuilder buffer = new StringBuilder();
            AtomicReference<Usage> usageRef = new AtomicReference<>();

            Flux<String> flux = shoppingChatClient.prompt()
                    .user(question)
                    .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId))
                    .options(buildOptionsWithTools(tools))
                    .toolContext(toolContext)
                    .stream()
                    .chatResponse()
                    .doOnNext(cr -> {
                        // 文本增量 -> SSE
                        String delta = extractText(cr);
                        if (delta != null && !delta.isEmpty()) {
                            buffer.append(delta);
                            publisher.message(emitter, delta);
                        }
                        // 记录最后一次 usage（流式响应通常在末帧带 token 统计）
                        if (cr != null && cr.getMetadata() != null && cr.getMetadata().getUsage() != null) {
                            usageRef.set(cr.getMetadata().getUsage());
                        }
                    })
                    .map(cr -> extractText(cr) == null ? "" : extractText(cr));

            // 阻塞直到流结束（Controller 线程已让出给 SSE 异步处理）
            flux.blockLast();

            long cost = System.currentTimeMillis() - start;
            Integer pTok = usageOf(usageRef.get(), true);
            Integer cTok = usageOf(usageRef.get(), false);

            messageService.saveAssistant(session.getId(), conversationId, buffer.toString(),
                    pTok, cTok, (int) cost);
            tokenRecorder.record(userId, conversationId, props.getModels().getPrimary(),
                    AiConstants.SCENE_CHAT, pTok, cTok);

            publisher.done(emitter, pTok, cTok, cost);
            emitter.complete();
            log.info("对话完成 conversationId={} 耗时={}ms prompt={} completion={} chars={}",
                    conversationId, cost, pTok, cTok, buffer.length());

        } catch (Exception e) {
            String msg = friendlyMessage(e);
            log.error("对话失败 conversationId={}: {}", conversationId, e.getMessage(), e);
            publisher.error(emitter, ResultCode.MODEL_UNAVAILABLE.getCode(), msg);
            try {
                emitter.complete();
            } catch (Exception ignore) {
                // 客户端可能已断开
            }
        } finally {
            toolEventBus.unregister(conversationId);
        }
    }

    // ========================================================================
    // 非流式对话（矩阵 S1-1 的脚本验收入口）
    // ========================================================================

    public ChatResponse answer(Long userId, String sessionKey, String question) {
        long start = System.currentTimeMillis();
        tokenRecorder.checkQuota(userId);

        AiChatSession session = sessionService.ensureSession(userId, sessionKey, question);
        String conversationId = session.getConversationId();
        messageService.saveUser(session.getId(), conversationId, question);

        ShoppingIntent intent = intentRouter.route(question);
        ToolCallback[] tools = props.getChat().isToolsEnabled()
                ? toolRegistry.forIntent(intent)
                : new ToolCallback[0];

        Map<String, Object> toolContext = new HashMap<>();
        toolContext.put(AiConstants.CTX_CONVERSATION_ID, conversationId);
        toolContext.put(AiConstants.CTX_SESSION_ID, session.getId());
        toolContext.put(AiConstants.CTX_USER_ID, userId);

        try {
            // 用 var 承接：ChatClient.ChatClientRequestSpec 是嵌套接口，写全名冗长
            var spec = shoppingChatClient.prompt()
                    .user(question)
                    .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId))
                    .options(buildOptionsWithTools(tools))
                    .toolContext(toolContext);

            org.springframework.ai.chat.client.ChatClientResponse resp = spec.call().chatClientResponse();
            org.springframework.ai.chat.model.ChatResponse chatResponse = resp == null ? null : resp.chatResponse();
            String content = chatResponse == null || chatResponse.getResult() == null
                    || chatResponse.getResult().getOutput() == null
                    ? ""
                    : String.valueOf(chatResponse.getResult().getOutput().getText());

            Usage usage = chatResponse == null || chatResponse.getMetadata() == null
                    ? null : chatResponse.getMetadata().getUsage();
            Integer pTok = usageOf(usage, true);
            Integer cTok = usageOf(usage, false);
            int cost = (int) (System.currentTimeMillis() - start);

            messageService.saveAssistant(session.getId(), conversationId, content, pTok, cTok, cost);
            tokenRecorder.record(userId, conversationId, props.getModels().getPrimary(),
                    AiConstants.SCENE_CHAT, pTok, cTok);

            return ChatResponse.builder()
                    .conversationId(conversationId)
                    .sessionId(session.getId())
                    .content(content)
                    .toolCalls(toolCallRecorder.drain(conversationId))
                    .usage(com.discount.ai.model.dto.chat.UsageView.builder()
                            .promptTokens(pTok).completionTokens(cTok)
                            .totalTokens((pTok == null ? 0 : pTok) + (cTok == null ? 0 : cTok))
                            .build())
                    .latencyMs(cost)
                    .build();
        } catch (Exception e) {
            log.error("非流式对话失败 conversationId={}: {}", conversationId, e.getMessage(), e);
            throw new BizException(ResultCode.MODEL_UNAVAILABLE, friendlyMessage(e));
        }
    }

    // ========================================================================
    // 内部工具方法
    // ========================================================================

    /**
     * 构造携带工具回调的请求 options。
     *
     * <p><b>为什么要这么做</b>：实测（本地抓包服务落盘请求体）发现
     * {@code ChatClient.prompt().toolCallbacks(...)} 这条路径下，工具回调
     * <b>不会</b>被并入发往模型的 options，请求里没有 {@code tools} 字段，
     * 模型只能把工具名当文本"演"出来，工具永不执行。
     * 而把工具回调放进 {@code ChatOptions} 后，请求中会出现标准的
     * {@code tools} / {@code function} 定义（隔离实验实测 tools=True function=True）。
     *
     * <p>这里不绑定具体 Provider 的 options 类型时用 {@code ChatOptions.builder()}，
     * 对 OpenAI 兼容协议（DeepSeek/OpenAI）与 DashScope 均由各自的 ChatModel 处理；
     * 若当前模型是 OpenAI 兼容实现，则额外打开内部工具执行。
     */
    private org.springframework.ai.chat.prompt.ChatOptions buildOptionsWithTools(ToolCallback[] tools) {
        // 必须用 ToolCallingChatOptions 而不是基类 ChatOptions：
        // 工具回调（toolCallbacks）与"启用内部工具执行"都定义在 ToolCallingChatOptions 上，
        // 基类 Builder 没有这两个方法。
        var opts = org.springframework.ai.model.tool.ToolCallingChatOptions.builder()
                .model(props.getModels().getPrimary())
                .temperature(0.3)
                .internalToolExecutionEnabled(true);
        if (tools != null && tools.length > 0) {
            opts.toolCallbacks(java.util.Arrays.asList(tools));
        }
        return opts.build();
    }

    private String extractText(org.springframework.ai.chat.model.ChatResponse cr) {        if (cr == null || cr.getResult() == null || cr.getResult().getOutput() == null) {
            return null;
        }
        Object text = cr.getResult().getOutput().getText();
        return text == null ? null : text.toString();
    }

    private Integer usageOf(Usage usage, boolean prompt) {
        if (usage == null) {
            return null;
        }
        try {
            Number n = prompt ? usage.getPromptTokens() : usage.getCompletionTokens();
            return n == null ? null : n.intValue();
        } catch (Exception e) {
            return null;
        }
    }

    /** 把底层异常翻译成用户能看懂的话术（不暴露堆栈与内部细节） */
    private String friendlyMessage(Exception e) {
        String m = e.getMessage() == null ? "" : e.getMessage();
        String lower = m.toLowerCase();
        if (lower.contains("401") || lower.contains("unauthorized") || lower.contains("api key")) {
            return "AI 服务鉴权失败，请检查 API Key 配置";
        }
        if (lower.contains("429") || lower.contains("rate limit") || lower.contains("throttl")) {
            return "AI 服务当前请求过于频繁，请稍后重试";
        }
        if (lower.contains("402") || lower.contains("insufficient") || lower.contains("balance")) {
            return "AI 服务额度不足，请联系管理员";
        }
        if (lower.contains("timeout") || lower.contains("timed out")) {
            return "AI 服务响应超时，请稍后重试或简化你的问题";
        }
        return "AI 服务暂时不可用，请稍后重试";
    }
}
