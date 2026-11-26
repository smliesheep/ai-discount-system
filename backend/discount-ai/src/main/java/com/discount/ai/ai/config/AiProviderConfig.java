package com.discount.ai.ai.config;

import com.alibaba.cloud.ai.dashscope.api.DashScopeApi;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.alibaba.cloud.ai.dashscope.embedding.DashScopeEmbeddingModel;
import com.alibaba.cloud.ai.dashscope.embedding.DashScopeEmbeddingOptions;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * 模型 Provider 显式装配（见《开发设计文档》4.3 与 7.1）。
 *
 * <p><b>为什么不用官方自动装配</b>：实测 Spring AI 1.0.1 的
 * {@code PgVectorStoreAutoConfiguration} 与 Spring AI Alibaba 的 DashScope 系列自动装配
 * <b>并不遵守</b> {@code spring.ai.model.*} 选择器：
 * <ul>
 *   <li>DashScope 的 agent/embedding 等装配只要 Key 为空就抛
 *       "DashScope API key must be set"，导致启动失败；</li>
 *   <li>同时启用两个 Provider 时会出现两个 {@code ChatModel}，
 *       而 {@code ChatClient.Builder} 标注了 {@code @ConditionalOnSingleCandidate}，
 *       结果该 Bean 不创建、整条 AI 链路启动失败。</li>
 * </ul>
 * 因此这里改为显式装配：由 {@code app.provider.chat} / {@code app.provider.embedding}
 * 决定装配哪一个，语义清晰、失败点集中，且"未配置的 Provider 不会拖垮启动"。
 *
 * <p>支持的取值：
 * <ul>
 *   <li>{@code deepseek}：OpenAI 兼容协议，默认指向 https://api.deepseek.com</li>
 *   <li>{@code qwen}：DashScope 原生协议（通义千问）</li>
 *   <li>{@code openai}：标准 OpenAI 或其他 OpenAI 兼容网关（通过 base-url 指定）</li>
 *   <li>{@code none}：不装配（用于"无 Key 也要能启动"的降级场景）</li>
 * </ul>
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class AiProviderConfig {

    private final AiProperties props;

    // ========================================================================
    // 对话模型
    // ========================================================================

    /** 通义千问对话模型 */
    @Bean
    @Primary
    @ConditionalOnProperty(name = "app.provider.chat", havingValue = "qwen")
    public ChatModel dashScopeChatModel(
            @org.springframework.beans.factory.annotation.Value("${spring.ai.dashscope.api-key:}") String apiKey,
            @org.springframework.beans.factory.annotation.Value("${spring.ai.dashscope.base-url:https://dashscope.aliyuncs.com}") String baseUrl) {
        requireKey(apiKey, "qwen", "DASHSCOPE_API_KEY");
        DashScopeApi api = DashScopeApi.builder().apiKey(apiKey).baseUrl(baseUrl).build();
        DashScopeChatOptions options = DashScopeChatOptions.builder()
                .withModel(props.getModels().getPrimary())
                .withTemperature(0.3)
                .build();
        log.info("对话 Provider = qwen（通义千问），模型 = {}", props.getModels().getPrimary());
        return DashScopeChatModel.builder().dashScopeApi(api).defaultOptions(options).build();
    }

    /** DeepSeek（OpenAI 兼容协议）对话模型 */
    @Bean
    @Primary
    @ConditionalOnProperty(name = "app.provider.chat", havingValue = "deepseek")
    public ChatModel deepSeekChatModel(
            @org.springframework.beans.factory.annotation.Value("${spring.ai.openai.api-key:}") String apiKey,
            @org.springframework.beans.factory.annotation.Value("${spring.ai.openai.base-url:https://api.deepseek.com}") String baseUrl) {
        requireKey(apiKey, "deepseek", "DEEPSEEK_API_KEY");
        log.info("对话 Provider = deepseek（OpenAI 兼容协议），base-url = {}，模型 = {}",
                baseUrl, props.getModels().getPrimary());
        return buildOpenAiChatModel(apiKey, baseUrl, props.getModels().getPrimary());
    }

    /** 标准 OpenAI 或其它 OpenAI 兼容网关 */
    @Bean
    @Primary
    @ConditionalOnProperty(name = "app.provider.chat", havingValue = "openai")
    public ChatModel openAiChatModel(
            @org.springframework.beans.factory.annotation.Value("${spring.ai.openai.api-key:}") String apiKey,
            @org.springframework.beans.factory.annotation.Value("${spring.ai.openai.base-url:https://api.openai.com}") String baseUrl) {
        requireKey(apiKey, "openai", "OPENAI_API_KEY");
        log.info("对话 Provider = openai，base-url = {}，模型 = {}", baseUrl, props.getModels().getPrimary());
        return buildOpenAiChatModel(apiKey, baseUrl, props.getModels().getPrimary());
    }

    /**
     * 工具调用管理器（必须在模型装配之前声明，供 {@link #buildOpenAiChatModel} 引用）。
     *
     * <p><b>为什么必须显式提供</b>：本项目的 ChatModel 是手动装配的（排除了官方自动装配），
     * 而"把工具定义写入请求的 tools 字段"正是由 {@code ToolCallingManager} 在
     * {@code resolveToolDefinitions} 中完成的。缺少它时模型收不到工具定义，
     * 只能把工具名当普通文本"演"出来，工具永远不会被真正执行。
     */
    @Bean
    public org.springframework.ai.model.tool.ToolCallingManager toolCallingManager() {
        return org.springframework.ai.model.tool.DefaultToolCallingManager.builder().build();
    }

    private ChatModel buildOpenAiChatModel(String apiKey, String baseUrl, String model) {
        OpenAiApi api = OpenAiApi.builder().apiKey(apiKey).baseUrl(baseUrl).build();
        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .model(model)
                .temperature(0.3)
                // 显式打开"内部工具执行"：为 false 时 ChatModel 不会把 ToolCallback
                // 解析成工具定义。注意：真正让工具出现在请求 tools 字段里的关键，
                // 是调用侧通过 options(...) 传入 ToolCallingChatOptions（见 ReActAgentService）。
                .internalToolExecutionEnabled(true)
                .build();
        return OpenAiChatModel.builder()
                .openAiApi(api)
                .defaultOptions(options)
                .toolCallingManager(toolCallingManager())
                .build();
    }

    // ========================================================================
    // 向量化模型（RAG 必需）
    // ========================================================================

    /**
     * 通义千问 Embedding。
     *
     * <p>注意：DeepSeek 未提供 embedding 接口，因此用 DeepSeek 做对话时，
     * RAG 仍需要这里的 DashScope Key。没有该 Key 时把
     * {@code app.provider.embedding} 设为 {@code none}，系统正常启动但关闭向量检索。
     */
    @Bean
    @ConditionalOnProperty(name = "app.provider.embedding", havingValue = "qwen")
    public EmbeddingModel dashScopeEmbeddingModel(
            @org.springframework.beans.factory.annotation.Value("${spring.ai.dashscope.api-key:}") String apiKey,
            @org.springframework.beans.factory.annotation.Value("${spring.ai.dashscope.base-url:https://dashscope.aliyuncs.com}") String baseUrl,
            @org.springframework.beans.factory.annotation.Value("${spring.ai.dashscope.embedding.options.model:text-embedding-v3}") String model) {
        requireKey(apiKey, "qwen", "DASHSCOPE_API_KEY");
        DashScopeApi api = DashScopeApi.builder().apiKey(apiKey).baseUrl(baseUrl).build();
        DashScopeEmbeddingOptions options = DashScopeEmbeddingOptions.builder()
                .withModel(model)
                .withDimensions(props.getRag().getDimensions())
                .build();
        log.info("向量化 Provider = qwen（{}，{} 维）", model, props.getRag().getDimensions());
        return new DashScopeEmbeddingModel(api, MetadataMode.EMBED, options);
    }

    /**
     * OpenAI 或兼容网关的 Embedding。
     *
     * <p>{@code app.provider.embedding-base-url} 允许 Embedding 走与对话不同的地址，
     * 用途有两个：对接 OpenAI 兼容的 embedding 网关；或在本地联调时指向确定性的
     * mock embedding 服务（见 {@code tools/MockEmbeddingServer.java}），
     * 以便在没有真实 Embedding Key 的情况下验证 RAG 流水线机制。
     */
    @Bean
    @ConditionalOnProperty(name = "app.provider.embedding", havingValue = "openai")
    public EmbeddingModel openAiEmbeddingModel(
            @org.springframework.beans.factory.annotation.Value("${spring.ai.openai.api-key:}") String apiKey,
            @org.springframework.beans.factory.annotation.Value("${spring.ai.openai.base-url:https://api.openai.com}") String chatBaseUrl,
            @org.springframework.beans.factory.annotation.Value("${app.provider.embedding-base-url:}") String embeddingBaseUrl,
            @org.springframework.beans.factory.annotation.Value("${spring.ai.openai.embedding.options.model:text-embedding-3-small}") String model) {
        requireKey(apiKey, "openai", "OPENAI_API_KEY");
        String baseUrl = (embeddingBaseUrl == null || embeddingBaseUrl.isBlank()) ? chatBaseUrl : embeddingBaseUrl;
        OpenAiApi api = OpenAiApi.builder().apiKey(apiKey).baseUrl(baseUrl).build();
        OpenAiEmbeddingOptions options = OpenAiEmbeddingOptions.builder()
                .model(model)
                .dimensions(props.getRag().getDimensions())
                .build();
        log.info("向量化 Provider = openai（{}，{} 维，base-url={}）",
                model, props.getRag().getDimensions(), baseUrl);
        return new OpenAiEmbeddingModel(api, MetadataMode.EMBED, options);
    }

    /**
     * Key 缺失时的处理：<b>启动失败并给出可操作的提示</b>，而不是启动成功后在第一次对话时
     * 报一个难以定位的 401。这里选择"快速失败 + 明确指引"，
     * 因为选择某个 Provider 就意味着该 Provider 是必需的。
     */
    private void requireKey(String apiKey, String provider, String envName) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("""
                    未配置 %s 的 API Key，但 app.provider 指定了它。
                    解决方式（任选其一）：
                      1) 设置环境变量 %s=你的Key；
                      2) 若只想跑通非 AI 功能，把该 Provider 设为 none（例如 AI_CHAT_PROVIDER=none）；
                      3) 切换到另一个已配置 Key 的 Provider。
                    """.formatted(provider, envName));
        }
    }
}
