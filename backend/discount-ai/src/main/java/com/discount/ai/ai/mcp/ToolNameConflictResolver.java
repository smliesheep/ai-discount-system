package com.discount.ai.ai.mcp;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 工具名冲突解析（见《开发设计文档》7.6.3）。
 *
 * <p><b>冲突来源</b>：外部 MCP Server 与本地 {@code @Tool} 可能重名
 * （例如外部也提供一个 {@code productQuery}）。若不处理，
 * 模型侧会出现两个同名工具，行为不确定且排障困难。
 *
 * <p><b>策略：本地优先，远端改名保留</b>
 * <ul>
 *   <li>本地工具经过完整测试与安全校验（越权防护、白名单、路径校验），可信度更高，保留原名；</li>
 *   <li>远端重名工具加 {@code mcp_} 前缀而不是直接丢弃——保留可用性，
 *       同时让名字本身表明"这是外部工具"，便于审计。</li>
 * </ul>
 */
@Slf4j
@Component
public class ToolNameConflictResolver {

    public static final String REMOTE_PREFIX = "mcp_";

    /**
     * 合并本地与远端工具，解决重名。
     *
     * @param local  本地工具（优先）
     * @param remote 远端 MCP 工具
     * @return 合并后的工具数组（本地在前）
     */
    public ToolCallback[] resolve(List<ToolCallback> local, List<ToolCallback> remote) {
        Set<String> localNames = new LinkedHashSet<>();
        for (ToolCallback cb : local) {
            localNames.add(cb.getToolDefinition().name());
        }

        List<ToolCallback> merged = new ArrayList<>(local);
        Set<String> used = new LinkedHashSet<>(localNames);

        for (ToolCallback cb : remote) {
            String name = cb.getToolDefinition().name();
            if (!used.contains(name)) {
                merged.add(cb);
                used.add(name);
                continue;
            }
            String renamed = REMOTE_PREFIX + name;
            if (used.contains(renamed)) {
                log.warn("MCP 工具名冲突且加前缀后仍冲突，已丢弃: {}（建议在 MCP Server 侧重命名）", name);
                continue;
            }
            log.warn("MCP 工具名与本地工具冲突，远端工具已改名: {} -> {}", name, renamed);
            merged.add(rename(cb, renamed));
            used.add(renamed);
        }
        return merged.toArray(new ToolCallback[0]);
    }

    /**
     * 给工具改名。
     *
     * <p>Spring AI 的 {@link ToolCallback} 是接口，没有统一的改名方法，
     * 这里用装饰器方式实现，避免依赖具体实现类（不同版本实现类会变）。
     */
    private ToolCallback rename(ToolCallback delegate, String newName) {
        return new ToolCallback() {
            @Override
            public org.springframework.ai.tool.definition.ToolDefinition getToolDefinition() {
                var def = delegate.getToolDefinition();
                return org.springframework.ai.tool.definition.ToolDefinition.builder()
                        .name(newName)
                        .description(def.description())
                        .inputSchema(def.inputSchema())
                        .build();
            }

            @Override
            public String call(String toolInput) {
                return delegate.call(toolInput);
            }

            @Override
            public String call(String toolInput, org.springframework.ai.chat.model.ToolContext toolContext) {
                return delegate.call(toolInput, toolContext);
            }
        };
    }
}
