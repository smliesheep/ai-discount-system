package com.discount.ai.ai.mcp;

import com.discount.ai.service.product.ProductService;
import com.discount.ai.service.promotion.PromotionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MCP 服务端装配（见《开发设计文档》7.6.2）。
 *
 * <p>把 {@link McpPromotionServer} 暴露的工具注册为 {@link ToolCallbackProvider}，
 * MCP 服务端自动装配会把它对外发布，供其他 AI 应用通过 MCP 协议调用。
 *
 * <p><b>默认关闭</b>：{@code spring.ai.mcp.server.enabled} 默认为 true，
 * 但对外暴露能力属于"需要显式决策"的事——一旦开启，任何能访问该端点的客户端
 * 都能调用这些工具。因此这里用 {@code app.mcp.server.enabled}（默认 false）
 * 控制本 Bean 是否注册；不注册时服务端即使起来也没有工具可调，等于关闭。
 */
@Slf4j
@Configuration
@ConditionalOnProperty(name = "app.mcp.server.enabled", havingValue = "true")
public class McpServerConfig {

    @Bean
    public ToolCallbackProvider promotionMcpTools(PromotionService promotionService,
                                                  ProductService productService) {
        McpPromotionServer server = new McpPromotionServer(promotionService, productService);
        ToolCallbackProvider provider = MethodToolCallbackProvider.builder()
                .toolObjects(server)
                .build();
        log.info("MCP 服务端已启用，对外暴露工具 {} 个（只读：优惠计算 / 商品查询 / 有效优惠列表）",
                provider.getToolCallbacks().length);
        return provider;
    }
}
