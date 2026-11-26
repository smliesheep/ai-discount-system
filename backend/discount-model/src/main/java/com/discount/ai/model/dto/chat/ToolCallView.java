package com.discount.ai.model.dto.chat;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 工具调用视图：SSE 的 tool_call / tool_result 事件体，也是前端工具卡片的数据源。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolCallView implements Serializable {

    private String name;
    private String callId;
    /** 第几轮工具调用 */
    private Integer round;
    /** 入参（JSON 字符串，已脱敏） */
    private String args;
    /** 出参摘要（截断） */
    private String result;
    private Boolean success;
    private Integer costMs;
    private String error;
}
