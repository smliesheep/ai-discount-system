package com.discount.ai.ai.chat;

import com.discount.ai.common.util.DateUtils;
import com.discount.ai.dao.mapper.AiChatSessionMapper;
import com.discount.ai.dao.mapper.AiChatMessageMapper;
import com.discount.ai.model.entity.AiChatSession;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * AI 会话服务（见《开发设计文档》7.2.2）。
 *
 * <p><b>会话标识规则</b>：{@code conversationId = userId:sessionKey}。
 * 这个规则承担两个职责：
 * <ol>
 *   <li>同一用户可开多个并行会话（不同 sessionKey）；</li>
 *   <li>不同用户即使 sessionKey 相同也绝不串号——这是多用户隔离的基础，
 *       也是验收项 S2-3（会话隔离）的实现依据。</li>
 * </ol>
 *
 * <p>该 conversationId 同时作为 Spring AI {@code ChatMemory} 的键，
 * 因此"记忆隔离"与"会话隔离"天然一致，不需要两套标识。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatSessionService {

    private static final int TITLE_MAX_LEN = 30;

    private final AiChatSessionMapper sessionMapper;
    private final AiChatMessageMapper messageMapper;

    /**
     * 确保会话存在并返回 conversationId。
     *
     * @param userId       当前登录用户
     * @param sessionKey   前端传入的会话标识，为空则新建
     * @param firstQuestion 首轮问题，用于生成会话标题
     */
    @Transactional
    public AiChatSession ensureSession(Long userId, String sessionKey, String firstQuestion) {
        String key = (sessionKey == null || sessionKey.isBlank())
                ? UUID.randomUUID().toString().replace("-", "")
                : sessionKey;
        String conversationId = userId + ":" + key;

        AiChatSession exist = sessionMapper.selectOne(Wrappers.<AiChatSession>lambdaQuery()
                .eq(AiChatSession::getConversationId, conversationId)
                .last("LIMIT 1"));

        if (exist == null) {
            AiChatSession session = new AiChatSession();
            session.setUserId(userId);
            session.setSessionKey(key);
            session.setConversationId(conversationId);
            session.setTitle(buildTitle(firstQuestion));
            session.setMessageCount(1);
            session.setLastActiveAt(LocalDateTime.now());
            session.setStatus(1);
            sessionMapper.insert(session);
            log.debug("新建会话 id={} conversationId={}", session.getId(), conversationId);
            return session;
        }

        sessionMapper.update(null, Wrappers.<AiChatSession>lambdaUpdate()
                .eq(AiChatSession::getId, exist.getId())
                .setSql("message_count = message_count + 1")
                .set(AiChatSession::getLastActiveAt, LocalDateTime.now()));
        // 标题为占位时，用本次问题补一个更可读的标题
        if (exist.getTitle() == null || exist.getTitle().isBlank()) {
            exist.setTitle(buildTitle(firstQuestion));
            sessionMapper.updateById(exist);
        }
        return exist;
    }

    /**
     * 会话归属校验。
     *
     * <p>任何按 sessionId 查询/删除的接口都必须先过这里，
     * 否则通过遍历 id 就能读到他人对话（越权）。
     */
    public AiChatSession mustOwn(Long userId, Long sessionId) {
        AiChatSession session = sessionMapper.selectById(sessionId);
        if (session == null || !session.getUserId().equals(userId)) {
            throw new com.discount.ai.common.exception.BizException(
                    com.discount.ai.common.result.ResultCode.FORBIDDEN);
        }
        return session;
    }

    public AiChatSession getByConversationId(String conversationId) {
        return sessionMapper.selectOne(Wrappers.<AiChatSession>lambdaQuery()
                .eq(AiChatSession::getConversationId, conversationId)
                .last("LIMIT 1"));
    }

    /** 删除会话：同时清理消息留痕与 ChatMemory（记忆清理由调用方负责，见 ChatMessageService） */
    @Transactional
    public void deleteSession(Long userId, Long sessionId) {
        mustOwn(userId, sessionId);
        sessionMapper.deleteById(sessionId);
        messageMapper.delete(Wrappers.<com.discount.ai.model.entity.AiChatMessage>lambdaQuery()
                .eq(com.discount.ai.model.entity.AiChatMessage::getSessionId, sessionId));
    }

    private String buildTitle(String question) {
        if (question == null || question.isBlank()) {
            return "新会话 " + DateUtils.fileStamp();
        }
        String t = question.strip().replaceAll("\\s+", " ");
        return t.length() <= TITLE_MAX_LEN ? t : t.substring(0, TITLE_MAX_LEN) + "…";
    }
}
