package com.discount.ai.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** token 用量 ai_token_usage（配额与成本控制） */
@Data
@TableName("ai_token_usage")
public class AiTokenUsage implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String conversationId;
    private String model;
    /** CHAT / INTENT / RAG_REWRITE / RAG_EXPAND / EMBED */
    private String scene;
    private Integer promptTokens;
    private Integer completionTokens;
    private Integer totalTokens;
    private BigDecimal costEstimate;
    /** 按天聚合用 */
    private LocalDate usageDate;
    private LocalDateTime createTime;
}
