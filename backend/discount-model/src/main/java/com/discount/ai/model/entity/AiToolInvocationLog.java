package com.discount.ai.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 工具调用日志 ai_tool_invocation_log（可观测性核心表） */
@Data
@TableName("ai_tool_invocation_log")
public class AiToolInvocationLog implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long sessionId;
    private String conversationId;
    private Long userId;
    private String toolName;
    /** 脱敏后入参 JSON */
    private String argsJson;
    /** 出参摘要（截断） */
    private String resultDigest;
    private Integer success;
    private String errorMsg;
    private Integer durationMs;
    /** 第几轮工具调用 */
    private Integer roundIndex;
    private LocalDateTime createTime;
}
