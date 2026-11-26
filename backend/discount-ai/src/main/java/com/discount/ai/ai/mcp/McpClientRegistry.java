package com.discount.ai.ai.mcp;

import io.modelcontextprotocol.client.McpSyncClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.mcp.SyncMcpToolCallback;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 客户端注册表（见《开发设计文档》7.6.1）。
 *
 * <p><b>职责</b>：把已连接的外部 MCP Server 暴露的工具收集起来，
 * 供智能体使用，并提供"当前有哪些 MCP 工具、来自哪个 Server"的可观测视图。
 *
 * <p><b>为什么要容错</b>：外部 MCP Server 属于第三方依赖，可能未配置、未启动、
 * 连接超时或中途断开。<b>任何 MCP 侧的异常都不得影响本地工具与主对话链路</b>，
 * 因此这里全程用 {@link ObjectProvider} 延迟获取 + 逐个捕获异常，
 * 拿不到就返回空列表并记 WARN，让智能体退化为"仅本地工具"。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpClientRegistry {

    /** MCP 客户端可能一个都没有（未启用/未配置），因此用 ObjectProvider */
    private final ObjectProvider<List<McpSyncClient>> mcpSyncClientsProvider;

    /** 是否已启用 MCP 客户端（由 spring.ai.mcp.client.enabled 决定） */
    public boolean isEnabled() {
        return !clients().isEmpty();
    }

    /** 当前已建立的 MCP 客户端连接数 */
    public int connectionCount() {
        return clients().size();
    }

    /**
     * 收集全部 MCP 工具回调。
     *
     * <p>每个工具的 name 前缀加上来源 Server，便于在日志与前端区分"这个是外部工具"。
     */
    public List<ToolCallback> toolCallbacks() {
        List<ToolCallback> out = new ArrayList<>();
        for (McpSyncClient client : clients()) {
            String server = serverName(client);
            try {
                List<io.modelcontextprotocol.spec.McpSchema.Tool> tools = client.listTools().tools();
                if (tools == null || tools.isEmpty()) {
                    log.info("MCP Server [{}] 未提供任何工具", server);
                    continue;
                }
                for (var tool : tools) {
                    // Spring AI 1.0.1 会给工具名加 "客户端名_连接名_" 前缀，
                    // 这里还原为服务端原始名（webSearch / pdfGenerate …），
                    // 使系统提示词里的调用名与实际工具名一致。
                    ToolCallback raw = new SyncMcpToolCallback(client, tool);
                    String bare = tool.name();
                    String actual = raw.getToolDefinition().name();
                    out.add(bare == null || bare.isBlank() || bare.equals(actual)
                            ? raw : new RenamedToolCallback(raw, bare));
                }
                log.info("MCP Server [{}] 提供 {} 个工具: {}", server, tools.size(),
                        tools.stream().map(io.modelcontextprotocol.spec.McpSchema.Tool::name).toList());
            } catch (Exception e) {
                log.warn("获取 MCP Server [{}] 工具失败，已跳过该 Server: {}", server, e.getMessage());
            }
        }
        return out;
    }

    /** 工具名 -> 来源 Server，用于诊断接口与冲突处理 */
    public Map<String, String> toolSources() {
        Map<String, String> map = new LinkedHashMap<>();
        for (ToolCallback cb : toolCallbacks()) {
            map.put(cb.getToolDefinition().name(), "mcp");
        }
        return map;
    }

    /** 连接状态摘要，供 /api/ai/mcp/tools 展示 */
    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", isEnabled());
        m.put("connectionCount", connectionCount());
        List<String> servers = new ArrayList<>();
        for (McpSyncClient c : clients()) {
            servers.add(serverName(c));
        }
        m.put("servers", servers);
        m.put("toolCount", toolCallbacks().size());
        return m;
    }

    private List<McpSyncClient> clients() {
        try {
            List<McpSyncClient> list = mcpSyncClientsProvider.getIfAvailable();
            return list == null ? List.of() : list;
        } catch (Exception e) {
            log.debug("MCP 客户端不可用: {}", e.getMessage());
            return List.of();
        }
    }

    /** 尽力取到 Server 名称；取不到时用类名兜底，避免日志里出现 null */
    private String serverName(McpSyncClient client) {
        try {
            var info = client.getClientInfo();
            if (info != null && info.name() != null && !info.name().isBlank()) {
                return info.name();
            }
        } catch (Exception ignore) {
            // 忽略：不同 MCP 客户端实现暴露信息的方式不同
        }
        return client.getClass().getSimpleName();
    }
}
