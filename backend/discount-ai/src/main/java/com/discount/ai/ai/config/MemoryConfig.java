package com.discount.ai.ai.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 对话记忆装配（见《开发设计文档》7.2）。
 *
 * <p>使用 Spring AI 自动配置的 JDBC 仓储（表 {@code SPRING_AI_CHAT_MEMORY}，
 * 由 {@code spring.ai.chat.memory.repository.jdbc.initialize-schema=always} 建表），
 * 因此**重启不丢上下文**，满足验收项 S2-2。
 *
 * <p>窗口大小 {@code maxMessages} 按**轮次边界**淘汰（Spring AI 内部保证整轮淘汰），
 * 因此实际保留条数可能略少于配置值。
 *
 * <p><b>已知限制</b>：Spring AI 1.0.x 的记忆不保存工具调用中间消息，
 * 且 {@code JdbcChatMemoryRepository} 会过滤 {@code ToolResponseMessage}。
 * 本系统的兜底方案是把"工具执行摘要"作为 system 消息写入 {@code ai_chat_message}，
 * 需要时由 {@code ChatMessageService} 重建（见 7.2.4）。
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class MemoryConfig {

    @Bean
    public ChatMemory chatMemory(ChatMemoryRepository repository, AiProperties props) {
        int maxMessages = props.getMemory().getMaxMessages();
        log.info("对话记忆: MessageWindowChatMemory(maxMessages={}, repository={})",
                maxMessages, repository.getClass().getSimpleName());
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(repository)
                .maxMessages(maxMessages)
                .build();
    }
}
