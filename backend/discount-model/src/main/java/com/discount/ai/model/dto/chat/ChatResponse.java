package com.discount.ai.model.dto.chat;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

/**
 * 非流式对话响应（矩阵 S1-1 的脚本验收入口）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatResponse implements Serializable {

    private String conversationId;
    private Long sessionId;
    private String content;
    private List<ToolCallView> toolCalls;
    private UsageView usage;
    private Integer latencyMs;
}
