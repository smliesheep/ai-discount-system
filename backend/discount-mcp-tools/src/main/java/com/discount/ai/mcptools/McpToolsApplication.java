package com.discount.ai.mcptools;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;

import com.discount.ai.ai.config.AiProperties;

/**
 * 外部能力 MCP 服务（独立进程，默认端口 8090）。
 *
 * <p><b>为什么单独做成一个应用</b>：联网搜索、网页抓取、PDF 生成、资源下载
 * 都是"外部能力"，按《开发设计文档》7.6 的约定，它们应当通过
 * <b>MCP 协议</b>标准化接入，而不是编译进主应用的智能体里。这样做带来三个好处：
 * <ol>
 *   <li><b>可替换</b>：换成第三方 MCP Server（如某个比价服务）时，主应用无需改代码；</li>
 *   <li><b>可隔离</b>：外部抓取/下载是高风险操作（SSRF、超大文件、超时），
 *       放在独立进程里崩溃或卡死不会拖垮交易主链路；</li>
 *   <li><b>可独立扩容/限流</b>：抓取是 IO 密集型，可以单独部署。</li>
 * </ol>
 *
 * <p><b>组件扫描范围刻意收窄</b>：只装载"能力实现"及其依赖（dao / service / support），
 * <b>不</b>扫描 {@code com.discount.ai.ai.config}、{@code agent}、{@code observe}，
 * 因为那些是主应用的智能体装配（需要 ChatModel、会话记忆等），
 * 本服务只提供工具，不需要对话能力。
 */
@SpringBootApplication(exclude = {
        // 本服务不调用大模型：排除模型自动装配，避免因缺少 API Key 而启动失败
        com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeChatAutoConfiguration.class,
        com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeEmbeddingAutoConfiguration.class,
        com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeAgentAutoConfiguration.class,
        com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeImageAutoConfiguration.class,
        com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeVideoAutoConfiguration.class,
        com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeAudioSpeechAutoConfiguration.class,
        com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeAudioTranscriptionAutoConfiguration.class,
        com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeRerankAutoConfiguration.class,
        org.springframework.ai.model.openai.autoconfigure.OpenAiChatAutoConfiguration.class,
        org.springframework.ai.model.openai.autoconfigure.OpenAiEmbeddingAutoConfiguration.class,
        org.springframework.ai.model.openai.autoconfigure.OpenAiImageAutoConfiguration.class,
        // 语音/转写/审核等自动装配同样要求 API Key，本服务一概不用
        org.springframework.ai.model.openai.autoconfigure.OpenAiAudioSpeechAutoConfiguration.class,
        org.springframework.ai.model.openai.autoconfigure.OpenAiAudioTranscriptionAutoConfiguration.class,
        org.springframework.ai.model.openai.autoconfigure.OpenAiModerationAutoConfiguration.class,
        // 不做 RAG，排除向量库自动装配
        org.springframework.ai.vectorstore.pgvector.autoconfigure.PgVectorStoreAutoConfiguration.class
})
@EnableConfigurationProperties(AiProperties.class)
@MapperScan("com.discount.ai.dao.mapper")
@ComponentScan(
        basePackages = {
                "com.discount.ai.mcptools",
                "com.discount.ai.dao",
                "com.discount.ai.common",
                "com.discount.ai.service",
                "com.discount.ai.ai.tool",
                "com.discount.ai.ai.support",
                // 观测切面也放在这里：工具迁到独立进程后，主应用的切面看不到这些调用，
                // 若不装载，ai_tool_invocation_log 将完全丢失联网/PDF/下载的调用记录。
                "com.discount.ai.ai.observe"
        },
        excludeFilters = @ComponentScan.Filter(
                type = FilterType.REGEX,
                pattern = "com\\.discount\\.ai\\.ai\\.tool\\.(ProductQueryTool|PromotionCalcTool|OrderQueryTool)"
        ))
public class McpToolsApplication {

    public static void main(String[] args) {
        SpringApplication.run(McpToolsApplication.class, args);
    }
}
