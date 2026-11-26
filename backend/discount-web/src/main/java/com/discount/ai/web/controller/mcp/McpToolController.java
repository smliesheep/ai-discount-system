package com.discount.ai.web.controller.mcp;

import com.discount.ai.ai.agent.ToolRegistry;
import com.discount.ai.ai.mcp.McpClientRegistry;
import com.discount.ai.ai.mcp.ToolNameConflictResolver;
import com.discount.ai.common.result.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 工具清单接口（见《开发设计文档》8.2.7 第 43 条）。
 *
 * <p>作用：把"当前智能体到底能用哪些工具、分别来自本地还是外部 MCP"变成可查询的事实。
 * 这一条在排障时价值很高——工具不生效时，最常见的疑问就是
 * "工具到底注册了没有、是不是被 MCP 覆盖了"。
 */
@RestController
@RequestMapping("/api/ai/mcp")
@RequiredArgsConstructor
public class McpToolController {

    private final ToolRegistry toolRegistry;
    private final McpClientRegistry mcpRegistry;
    private final ToolNameConflictResolver conflictResolver;

    /** 工具清单：来源（local / mcp）与描述 */
    @GetMapping("/tools")
    public Result<Map<String, Object>> tools() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mcpStatus", mcpRegistry.status());

        List<Map<String, Object>> list = new ArrayList<>();
        for (ToolCallback cb : toolRegistry.all()) {
            var def = cb.getToolDefinition();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", def.name());
            // 加了 mcp_ 前缀说明是发生过名字冲突的远端工具
            item.put("source", def.name().startsWith(ToolNameConflictResolver.REMOTE_PREFIX)
                    ? "mcp(renamed)" : "local");
            item.put("description", def.description() == null ? ""
                    : def.description().strip().substring(0, Math.min(120, def.description().strip().length())));
            list.add(item);
        }
        out.put("toolCount", list.size());
        out.put("tools", list);
        return Result.ok(out);
    }

    /** MCP 连接状态（不含工具明细，用于健康检查与前端状态灯） */
    @GetMapping("/status")
    public Result<Map<String, Object>> status() {
        return Result.ok(mcpRegistry.status());
    }
}
