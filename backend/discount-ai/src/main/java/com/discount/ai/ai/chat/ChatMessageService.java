package com.discount.ai.ai.chat;

import com.discount.ai.common.constant.AiConstants;
import com.discount.ai.dao.mapper.AiChatMessageMapper;
import com.discount.ai.model.entity.AiChatMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 会话消息留痕服务（见《开发设计文档》7.2.4）。
 *
 * <p><b>与 Spring AI 记忆表的分工</b>：
 * <ul>
 *   <li>{@code SPRING_AI_CHAT_MEMORY}：<b>给模型看</b>的记忆窗口，受 {@code maxMessages}
 *       限制，且 Spring AI 1.0.x <b>不保存工具调用中间消息</b>；</li>
 *   <li>{@code ai_chat_message}（本服务）：<b>给人看</b>的全量留痕，含工具过程、
 *       token 与耗时，用于历史回看与问题排查。</li>
 * </ul>
 *
 * <p><b>兜底机制</b>：由于记忆窗口不含工具调用，多步任务中模型可能"忘记"自己刚调用过什么。
 * 本服务提供 {@link #buildToolDigest(List)} 把上一轮工具执行结果压缩成一段文本，
 * 由调用方作为 system 消息追加到 Prompt，从而在不依赖 Spring AI 内部实现的前提下补齐上下文。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatMessageService {

    /** 单条留痕内容上限，防止超大工具出参把表撑爆 */
    private static final int MAX_CONTENT_LEN = 20000;

    private final AiChatMessageMapper messageMapper;

    /** 追加一条消息，自动分配 msg_index（会话内递增，用于回放） */
    @Transactional
    public AiChatMessage append(Long sessionId, String conversationId, String role,
                                String content, String toolName,
                                String toolInput, String toolOutput,
                                Integer promptTokens, Integer completionTokens, Integer latencyMs) {
        AiChatMessage msg = new AiChatMessage();
        msg.setSessionId(sessionId);
        msg.setConversationId(conversationId);
        msg.setRole(role);
        msg.setContent(truncate(content));
        msg.setToolName(toolName);
        msg.setToolInput(truncate(toolInput));
        msg.setToolOutput(truncate(toolOutput));
        msg.setPromptTokens(promptTokens);
        msg.setCompletionTokens(completionTokens);
        msg.setLatencyMs(latencyMs);
        msg.setMsgIndex(nextIndex(sessionId));
        messageMapper.insert(msg);
        return msg;
    }

    public void saveUser(Long sessionId, String conversationId, String question) {
        append(sessionId, conversationId, AiConstants.ROLE_USER, question,
                null, null, null, null, null, null);
    }

    public void saveAssistant(Long sessionId, String conversationId, String content,
                              Integer promptTokens, Integer completionTokens, Integer latencyMs) {
        append(sessionId, conversationId, AiConstants.ROLE_ASSISTANT, content,
                null, null, null, promptTokens, completionTokens, latencyMs);
    }

    /** 工具调用留痕（每条工具调用一条记录，便于前端回看调用过程） */
    public void saveTool(Long sessionId, String conversationId, String toolName,
                         String toolInput, String toolOutput, boolean success, int costMs) {
        append(sessionId, conversationId, AiConstants.ROLE_TOOL, toolOutput,
                toolName, toolInput, toolOutput, null, null,
                success ? costMs : -costMs);   // 负值标记失败，便于 SQL 侧快速筛失败调用
    }

    /**
     * 把上一轮工具执行结果压缩成一段可读摘要。
     *
     * <p>返回 null 表示没有工具调用，调用方无需追加 Prompt。
     */
    public String buildToolDigest(List<ToolExecution> executions) {
        if (executions == null || executions.isEmpty()) {
            return null;
        }
        String body = executions.stream()
                .map(e -> "- %s：%s → %s".formatted(
                        e.toolName(),
                        e.success() ? "成功" : "失败(" + e.error() + ")",
                        com.discount.ai.common.util.MaskUtils.truncate(e.summary(), 200)))
                .collect(Collectors.joining("\n"));
        return "【上一轮已执行的工具调用（供你参考，不必重复调用）】\n" + body;
    }

    public List<AiChatMessage> listBySession(Long sessionId) {
        return messageMapper.selectList(
                com.baomidou.mybatisplus.core.toolkit.Wrappers.<AiChatMessage>lambdaQuery()
                        .eq(AiChatMessage::getSessionId, sessionId)
                        .orderByAsc(AiChatMessage::getMsgIndex));
    }

    private Integer nextIndex(Long sessionId) {
        Integer max = messageMapper.selectMaxMsgIndex(sessionId);
        return (max == null ? 0 : max) + 1;
    }

    private String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() <= MAX_CONTENT_LEN ? s : s.substring(0, MAX_CONTENT_LEN) + "...(truncated)";
    }

    /** 一次工具执行的摘要（用于构造工具上下文兜底消息） */
    public record ToolExecution(String toolName, boolean success, String error, String summary) {
    }
}
