package com.discount.ai.web;

import com.discount.ai.ai.config.AiProperties;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * AI 智能电商优惠系统 - 应用启动类。
 *
 * <p>组件扫描范围 {@code com.discount.ai} 覆盖全部模块：
 * common（通用）、model（模型）、dao（持久）、service（业务）、ai（AI 能力）、web（接口）。
 *
 * <p><b>排除的自动装配（全部原因相同：不服从 Provider 选择就强行初始化/注册 Bean）</b>：
 * <ul>
 *   <li><b>DashScope 系列</b>（chat/embedding/agent/image/video/audio/rerank）：
 *       这些自动装配不看 {@code ai.provider.*}，只要 API Key 为空就抛
 *       "DashScope API key must be set" 导致启动失败；</li>
 *   <li><b>OpenAI 系列</b>（chat/embedding）：会与 DashScope 同时注册 ChatModel，
 *       而 {@code ChatClient.Builder} 标注 {@code @ConditionalOnSingleCandidate(ChatModel.class)}，
 *       两个候选会导致该 Bean 不创建、整条 AI 链路启动失败；</li>
 *   <li><b>PgVectorStoreAutoConfiguration</b>：没有 EmbeddingModel 时启动失败。</li>
 * </ul>
 * 本项目的 ChatModel / EmbeddingModel / VectorStore 全部由
 * {@code AiProviderConfig} 与 {@code VectorStoreConfig} 按显式选择器装配。
 */
@SpringBootApplication(
        scanBasePackages = "com.discount.ai",
        exclude = {
                // ---- Spring AI Alibaba: DashScope ----
                com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeChatAutoConfiguration.class,
                com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeEmbeddingAutoConfiguration.class,
                com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeAgentAutoConfiguration.class,
                com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeImageAutoConfiguration.class,
                com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeVideoAutoConfiguration.class,
                com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeAudioSpeechAutoConfiguration.class,
                com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeAudioTranscriptionAutoConfiguration.class,
                com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeRerankAutoConfiguration.class,
                // ---- Spring AI: OpenAI 兼容 ----
                org.springframework.ai.model.openai.autoconfigure.OpenAiChatAutoConfiguration.class,
                org.springframework.ai.model.openai.autoconfigure.OpenAiEmbeddingAutoConfiguration.class,
                // ---- Spring AI: 向量库 ----
                org.springframework.ai.vectorstore.pgvector.autoconfigure.PgVectorStoreAutoConfiguration.class
        })
@MapperScan("com.discount.ai.dao.mapper")
@EnableConfigurationProperties(AiProperties.class)
@EnableScheduling
@EnableAsync
public class AiShopApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiShopApplication.class, args);
    }
}
