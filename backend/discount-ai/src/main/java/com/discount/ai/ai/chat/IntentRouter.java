package com.discount.ai.ai.chat;

import com.discount.ai.ai.config.AgentPromptTemplate;
import com.discount.ai.model.dto.chat.ShoppingIntent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.stereotype.Component;

/**
 * 意图识别（结构化输出，见《开发设计文档》7.1.4）。
 *
 * <p>把用户口语提问解析为 {@link ShoppingIntent}，用于：
 * 工具集裁剪（省 token、减少误调用）、向量检索的元信息过滤、模型档位选择。
 *
 * <p><b>自愈设计</b>：LLM 输出非法 JSON 是常态（多一句解释、包了 markdown 代码块）。
 * 这里先按严格格式解析，失败则带着"上一次为什么失败"重试一次；
 * 仍失败则降级为 {@link ShoppingIntent#fallback()}——<b>绝不让意图识别失败阻断主对话</b>。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IntentRouter {

    private final ChatClient.Builder cheapChatClientBuilder;

    private final BeanOutputConverter<ShoppingIntent> converter =
            new BeanOutputConverter<>(ShoppingIntent.class);

    public ShoppingIntent route(String question) {
        if (question == null || question.isBlank()) {
            return ShoppingIntent.fallback();
        }
        try {
            return parseOnce(buildPrompt(question, null));
        } catch (Exception first) {
            log.debug("意图识别首次解析失败，尝试自愈重试: {}", first.getMessage());
            try {
                return parseOnce(buildPrompt(question,
                        "上一次输出无法解析（" + first.getMessage() + "）。请严格只输出合法 JSON 对象，"
                                + "不要包含解释文字、不要使用 markdown 代码块。"));
            } catch (Exception second) {
                log.warn("意图识别两次均失败，降级为默认意图: {}", second.getMessage());
                return ShoppingIntent.fallback();
            }
        }
    }

    private String buildPrompt(String question, String retryHint) {
        String p = AgentPromptTemplate.INTENT_ROUTER.replace("{question}", question)
                + "\n" + converter.getFormat();
        return retryHint == null ? p : p + "\n\n补充要求：" + retryHint;
    }

    private ShoppingIntent parseOnce(String prompt) {
        String raw = cheapChatClientBuilder.build()
                .prompt()
                .user(prompt)
                .call()
                .content();
        if (raw == null || raw.isBlank()) {
            throw new IllegalStateException("模型返回空内容");
        }
        // 容错：剥掉可能出现的 markdown 代码块包裹
        String cleaned = raw.strip()
                .replaceAll("^```(?:json)?\\s*", "")
                .replaceAll("```\\s*$", "")
                .strip();
        ShoppingIntent intent = converter.convert(cleaned);
        if (intent == null) {
            throw new IllegalStateException("转换结果为 null");
        }
        // 补默认值，保证下游不必判空
        if (intent.getIntent() == null || intent.getIntent().isBlank()) {
            intent.setIntent("OTHER");
        }
        if (intent.getNeedDocument() == null) {
            intent.setNeedDocument(false);
        }
        if (intent.getNeedWebSearch() == null) {
            intent.setNeedWebSearch(false);
        }
        log.debug("意图识别结果: intent={} keywords={} budget={} needDoc={} needWeb={}",
                intent.getIntent(), intent.getKeywords(), intent.getBudgetMax(),
                intent.getNeedDocument(), intent.getNeedWebSearch());
        return intent;
    }
}
