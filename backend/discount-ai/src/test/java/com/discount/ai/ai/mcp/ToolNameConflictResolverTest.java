package com.discount.ai.ai.mcp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MCP 工具名冲突解析单元测试（对应矩阵 S5-3 与文档 7.6.3）。
 *
 * <p>冲突策略是"本地优先、远端改名保留"。这里用轻量 stub 代替真实 MCP 客户端，
 * 从而在没有外部 MCP Server 的环境下也能验证合并逻辑——
 * 这是文档 14.6.9 中"MCP 客户端未接真实 Server"这一缺口的可控验证方式。
 */
class ToolNameConflictResolverTest {

    private final ToolNameConflictResolver resolver = new ToolNameConflictResolver();

    /** 最小 ToolCallback stub：只关心名字，不关心执行 */
    private static ToolCallback tool(String name) {
        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return ToolDefinition.builder()
                        .name(name)
                        .description("stub:" + name)
                        .inputSchema("{}")
                        .build();
            }

            @Override
            public String call(String toolInput) {
                return "called:" + name;
            }
        };
    }

    private static List<String> names(ToolCallback[] callbacks) {
        return Arrays.stream(callbacks).map(c -> c.getToolDefinition().name()).toList();
    }

    @Test
    @DisplayName("无冲突时本地与远端工具全部保留")
    void noConflictKeepsAll() {
        ToolCallback[] merged = resolver.resolve(
                List.of(tool("productQuery"), tool("promotionCalc")),
                List.of(tool("partnerPrice"), tool("logisticsTrack")));

        assertEquals(4, merged.length);
        assertTrue(names(merged).containsAll(
                List.of("productQuery", "promotionCalc", "partnerPrice", "logisticsTrack")));
    }

    @Test
    @DisplayName("重名时本地工具优先保留原名，远端工具加 mcp_ 前缀")
    void localWinsAndRemoteRenamed() {
        ToolCallback[] merged = resolver.resolve(
                List.of(tool("productQuery")),
                List.of(tool("productQuery")));

        List<String> mergedNames = names(merged);
        assertEquals(2, mergedNames.size(), "两个工具都应保留（远端改名而非丢弃）");
        assertTrue(mergedNames.contains("productQuery"), "本地工具保留原名");
        assertTrue(mergedNames.contains("mcp_productQuery"), "远端工具加前缀，实际=" + mergedNames);
    }

    @Test
    @DisplayName("改名的远端工具仍可正常调用（描述与执行未被破坏）")
    void renamedToolStillCallable() {
        ToolCallback[] merged = resolver.resolve(
                List.of(tool("productQuery")),
                List.of(tool("productQuery")));

        ToolCallback renamed = Arrays.stream(merged)
                .filter(c -> c.getToolDefinition().name().equals("mcp_productQuery"))
                .findFirst().orElseThrow();

        assertNotNull(renamed.getToolDefinition().description());
        assertTrue(renamed.getToolDefinition().description().contains("productQuery"),
                "描述应被保留，实际=" + renamed.getToolDefinition().description());
        assertEquals("called:productQuery", renamed.call("{}"),
                "底层实现仍应被正确委托（用原名调用原对象）");
    }

    @Test
    @DisplayName("多个重名工具各自改名，互不覆盖")
    void multipleConflicts() {
        ToolCallback[] merged = resolver.resolve(
                List.of(tool("a"), tool("b")),
                List.of(tool("a"), tool("b"), tool("c")));

        List<String> mergedNames = names(merged);
        assertEquals(5, mergedNames.size());
        assertTrue(mergedNames.containsAll(List.of("a", "b", "c", "mcp_a", "mcp_b")),
                "实际=" + mergedNames);
    }

    @Test
    @DisplayName("本地为空时远端工具原样保留（不改名）")
    void noLocalKeepsRemoteNames() {
        ToolCallback[] merged = resolver.resolve(List.of(), List.of(tool("x"), tool("y")));
        assertEquals(List.of("x", "y"), names(merged));
    }

    @Test
    @DisplayName("远端为空时本地工具不受影响")
    void noRemoteReturnsLocal() {
        ToolCallback[] merged = resolver.resolve(List.of(tool("x")), List.of());
        assertEquals(List.of("x"), names(merged));
    }
}
