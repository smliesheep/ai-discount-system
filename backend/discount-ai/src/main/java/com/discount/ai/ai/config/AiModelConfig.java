package com.discount.ai.ai.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;

import java.util.ArrayList;
import java.util.List;

/**
 * AI 模型装配与启动自检。
 *
 * <p><b>双 Provider 设计</b>（见《开发设计文档》7.1）：
 * <ul>
 *   <li><b>DeepSeek</b>（默认）：走 OpenAI 兼容协议，配置项
 *       {@code spring.ai.openai.*}，{@code spring.ai.openai.chat.enabled=true}；</li>
 *   <li><b>通义千问</b>：走 DashScope 原生协议，配置项 {@code spring.ai.dashscope.*}，
 *       {@code spring.ai.dashscope.chat.enabled=true}。</li>
 * </ul>
 * 两者通过 {@code *.chat.enabled} 互斥启用：Spring AI 的 {@code ChatClient.Builder}
 * 标注了 {@code @ConditionalOnSingleCandidate(ChatModel.class)}，同存两个 ChatModel 会导致
 * 该 Bean 不创建，进而整个 AI 链路启动失败。因此同一时刻只允许一个 chat 后端启用。
 *
 * <p><b>Embedding</b> 用通义千问 {@code text-embedding-v3}（DeepSeek 未提供 embedding 接口），
 * 由 {@code spring.ai.dashscope.embedding.enabled=true} 提供。
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class AiModelConfig {

    private final AiProperties props;

    /**
     * 主对话客户端：记忆 + RAG + 工具。
     *
     * <p><b>Advisor 顺序</b>（栈式，值小者先处理请求）：
     * <ol>
     *   <li>{@code MessageChatMemoryAdvisor}：先把历史消息拼入 Prompt，RAG 才能做指代消解；</li>
     *   <li>{@code RetrievalAugmentationAdvisor}（可选）：基于完整上下文改写检索。</li>
     * </ol>
     *
     * <p><b>工具为何放在 defaultOptions 而不是 .toolCallbacks()</b>：
     * 实测（用本地抓包服务落盘请求体验证）发现，{@code prompt().toolCallbacks(...)}
     * 这一路径下工具回调<b>没有</b>被并入发往模型 options，请求里不存在 {@code tools} 字段，
     * 模型于是只能把工具名当文本"演"出来；而把工具回调放进 {@code OpenAiChatOptions}
     * 后，请求中会出现标准的 {@code tools}/{@code function} 定义（实测 {@code tools=True function=True}）。
     * 本项目还需要按意图动态裁剪工具集，因此这里保持 defaultOptions 不绑定工具，
     * 由 {@code ReActAgentService} 通过 {@code ChatClientRequestSpec.options(...)} 注入
     * 本次请求的工具回调（见该类中 withTools 的用法）。
     */
    @Bean
    public ChatClient shoppingChatClient(ChatClient.Builder builder,
                                         org.springframework.ai.chat.memory.ChatMemory chatMemory,
                                         ObjectProvider<Advisor> ragAdvisorProvider) {
        List<Advisor> advisors = new ArrayList<>();
        // 记忆 Advisor 必须排在最前：先把历史消息拼入 Prompt，RAG 才能做指代消解
        advisors.add(org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor
                .builder(chatMemory).build());
        // RAG Advisor 可选：未配置 Embedding Provider 时不装配，智能体退化为纯工具模式
        Advisor ragAdvisor = ragAdvisorProvider.getIfAvailable();
        if (ragAdvisor != null) {
            advisors.add(ragAdvisor);
        } else {
            log.warn("未装配 RAG Advisor（缺少 Embedding Provider），知识库检索增强不可用；"
                    + "可配置 DASHSCOPE_API_KEY 后设置 AI_EMBEDDING_PROVIDER=qwen 开启");
        }

        return builder
                .defaultSystem(AgentPromptTemplate.SHOPPING_ASSISTANT)
                .defaultAdvisors(advisors.toArray(new Advisor[0]))
                .build();
    }

    /**
     * 轻任务客户端：意图识别 / 查询改写 / 多查询扩展。
     *
     * <p>必须低温度。若复用主客户端的高随机性配置，改写结果会发散，
     * 直接拉低检索命中率（见《开发设计文档》7.3.4 的温度要求）。
     */
    @Bean
    public ChatClient.Builder cheapChatClientBuilder(ChatModel chatModel) {
        return ChatClient.builder(chatModel)
                .defaultOptions(org.springframework.ai.chat.prompt.ChatOptions.builder()
                        .temperature(0.0)
                        .build());
    }

    /**
     * 启动自检：把当前生效的 Provider 与关键配置打到日志，
     * 便于"配置写错但应用照常启动"这类问题被立刻发现。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void reportAiSetup() {
        log.info("""
                        
                        ================ AI 配置自检 ================
                        对话 Provider   : {}
                        主模型          : {}
                        降级模型        : {}
                        轻任务模型      : {}
                        记忆窗口        : {} 条消息
                        RAG topK/阈值   : {} / {}
                        多查询扩展      : {}（{} 个查询）
                        查询重写        : {}
                        工具调用轮次上限: {}
                        ===========================================""",
                props.getActiveProvider(), props.getModels().getPrimary(),
                props.getModels().getFallback(), props.getModels().getCheap(),
                props.getMemory().getMaxMessages(),
                props.getRag().getTopK(), props.getRag().getSimilarityThreshold(),
                props.getRag().isMultiQueryEnabled() ? "启用" : "关闭", props.getRag().getMultiQueryCount(),
                props.getRag().isRewriteEnabled() ? "启用" : "关闭",
                props.getChat().getMaxToolRounds());
    }
}
