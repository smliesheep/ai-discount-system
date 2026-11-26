package com.discount.ai.model.dto.chat;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * token 用量视图（对应 SSE 的 done 事件与 ai_token_usage 表）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UsageView implements Serializable {

    private Integer promptTokens;
    private Integer completionTokens;
    private Integer totalTokens;
}
