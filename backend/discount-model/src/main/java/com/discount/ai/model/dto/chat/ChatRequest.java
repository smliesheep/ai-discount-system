package com.discount.ai.model.dto.chat;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.io.Serializable;

/**
 * 对话请求。
 *
 * <p>{@code sessionKey} 为空时由服务端生成新会话，便于前端"新对话"按钮直接发请求。
 */
@Data
public class ChatRequest implements Serializable {

    /** 前端生成的会话标识；同一 key 复用同一上下文 */
    private String sessionKey;

    @NotBlank(message = "不能为空")
    private String question;
}
