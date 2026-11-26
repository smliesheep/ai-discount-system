package com.discount.ai.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 会话消息全量留痕 ai_chat_message。
 *
 * <p>与 Spring AI 的 SPRING_AI_CHAT_MEMORY 表分工不同：
 * 后者"给模型看"（受 maxMessages 限制、不含工具消息），本表"给人看"（全量含工具过程）。
 */
@Data
@TableName("ai_chat_message")
public class AiChatMessage implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long sessionId;
    private String conversationId;
    /** user / assistant / system / tool */
    private String role;
    private String content;
    private String toolName;
    private String toolInput;
    private String toolOutput;
    /** 会话内顺序，用于回放 */
    private Integer msgIndex;
    private Integer promptTokens;
    private Integer completionTokens;
    private Integer latencyMs;
    private LocalDateTime createTime;
}
