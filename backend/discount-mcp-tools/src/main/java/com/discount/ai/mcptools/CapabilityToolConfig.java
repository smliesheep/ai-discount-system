package com.discount.ai.mcptools;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.discount.ai.ai.tool.PdfGenerateTool;
import com.discount.ai.ai.tool.ResourceDownloadTool;
import com.discount.ai.ai.tool.WebPageFetchTool;
import com.discount.ai.ai.tool.WebSearchTool;

/**
 * 把四项外部能力注册为 MCP 工具。
 *
 * <p>这四个能力原先作为本地 {@code @Tool} 编译进智能体，现改为独立进程经 MCP 暴露：
 * <ul>
 *   <li>{@code webSearch}：全网检索（含免密钥备用通道）；</li>
 *   <li>{@code webPageFetch}：抓取指定网页正文（带域名白名单与 SSRF 防护）；</li>
 *   <li>{@code pdfGenerate}：生成 PDF 报告并返回签名下载链接；</li>
 *   <li>{@code resourceDownload}：按 URL 下载资源到沙箱并返回签名链接。</li>
 * </ul>
 *
 * <p>MCP 服务端自动装配会把本 Provider 里的工具对外发布（默认 SSE 端点 {@code /sse}）。
 */
@Slf4j
@Configuration
public class CapabilityToolConfig {

    @Bean
    public ToolCallbackProvider capabilityToolCallbacks(WebSearchTool webSearchTool,
                                                        WebPageFetchTool webPageFetchTool,
                                                        PdfGenerateTool pdfGenerateTool,
                                                        ResourceDownloadTool resourceDownloadTool) {
        ToolCallbackProvider provider = MethodToolCallbackProvider.builder()
                .toolObjects(webSearchTool, webPageFetchTool, pdfGenerateTool, resourceDownloadTool)
                .build();
        log.info("外部能力 MCP 工具已注册 {} 个: {}", provider.getToolCallbacks().length,
                java.util.Arrays.stream(provider.getToolCallbacks())
                        .map(c -> c.getToolDefinition().name()).toList());
        return provider;
    }
}
