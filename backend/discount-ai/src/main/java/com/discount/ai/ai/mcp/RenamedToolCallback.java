package com.discount.ai.ai.mcp;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

/**
 * 把 MCP 工具回调<b>重命名</b>为原始工具名（例如 {@code webSearch}）。
 *
 * <p><b>为什么需要这层包装</b>：Spring AI 1.0.1 的 MCP 客户端会给外部工具名加上
 * "客户端名_连接名_" 前缀（实测为
 * {@code ai_discount_shop_mcp_client_capability_tools_webSearch}）。
 * 这带来两个实际问题：
 * <ol>
 *   <li>系统提示词里写的是 {@code webSearch}，模型按名字调用会失败；</li>
 *   <li>名字冗长且随配置变化，日志与前端展示都很难读。</li>
 * </ol>
 * Spring AI 1.0.2 才提供 {@code McpToolNamePrefixGenerator}，本项目锁定 1.0.1，
 * 因此在这里用委托包装的方式把名字还原为服务端原始名。
 *
 * <p><b>只改名字，不改行为</b>：{@code call} 与元数据全部委托给原回调，
 * 仍然走 MCP 协议，只是对外呈现的名字更干净。
 */
final class RenamedToolCallback implements ToolCallback {

    private final ToolCallback delegate;
    private final String name;
    private final ToolDefinition definition;

    RenamedToolCallback(ToolCallback delegate, String name) {
        this.delegate = delegate;
        this.name = name;
        ToolDefinition origin = delegate.getToolDefinition();
        this.definition = ToolDefinition.builder()
                .name(name)
                .description(origin.description())
                .inputSchema(origin.inputSchema())
                .build();
    }

    String originalName() {
        return delegate.getToolDefinition().name();
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return definition;
    }

    @Override
    public ToolMetadata getToolMetadata() {
        return delegate.getToolMetadata();
    }

    @Override
    public String call(String toolInput) {
        return delegate.call(toolInput);
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        return delegate.call(toolInput, toolContext);
    }

    @Override
    public String toString() {
        return "RenamedToolCallback{" + name + " <- " + delegate.getToolDefinition().name() + "}";
    }
}
