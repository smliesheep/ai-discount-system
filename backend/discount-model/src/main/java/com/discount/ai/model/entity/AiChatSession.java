package com.discount.ai.model.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** AI 会话 ai_chat_session */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_chat_session")
public class AiChatSession extends BaseEntity {

    private Long userId;
    /** 前端生成的会话标识 */
    private String sessionKey;
    /** = userId:sessionKey，与 ChatMemory 的 conversationId 对齐 */
    private String conversationId;
    private String title;
    private Integer messageCount;
    private LocalDateTime lastActiveAt;
    /** 1 活跃 0 归档 */
    private Integer status;
}
