package com.discount.ai.ai.agent;

import com.discount.ai.model.dto.chat.ShoppingIntent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 工具注册与按意图裁剪（见《开发设计文档》7.4.2）。
 *
 * <p><b>为什么要裁剪</b>：把全部工具一次性交给模型有三个实际代价——
 * 每轮请求都要传输全部工具描述（token 成本）、可选项多导致误调用率上升、
 * 模型在无关工具间犹豫会拉长响应时间。因此按意图只暴露必要工具。
 *
 * <p><b>为什么按 Bean 名懒解析</b>：工具由 {@code @Component} 注册，
 * 本类通过 {@link ApplicationContext} 按名字取，缺哪个就跳过哪个——
 * 这样单个工具实现缺失不会导致整个智能体不可用（可用性优先于完整性）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ToolRegistry {

    /** 始终可用的站内业务工具（查自己的库，属于内部能力） */
    private static final List<String> BASE_TOOLS = List.of(
            "productQueryTool", "promotionCalcTool");

    /**
     * 联网类能力：<b>通过 MCP 从外部能力服务获取</b>，不再作为本地 Bean 编译进智能体。
     *
     * <p>名字对应能力服务暴露的 MCP 工具名（webSearch / webPageFetch）。
     * 这样做的好处是：换成第三方 MCP Server（例如某个比价服务）时，
     * 只需改能力集名字或配置，无需改动智能体代码。
     */
    private static final List<String> WEB_CAPABILITIES = List.of("webSearch", "webPageFetch");

    /** 文件类能力：同样通过 MCP 获取（pdfGenerate / resourceDownload） */
    private static final List<String> DOC_CAPABILITIES = List.of("pdfGenerate", "resourceDownload");

    private final ApplicationContext ctx;
    private final com.discount.ai.ai.mcp.McpClientRegistry mcpRegistry;
    private final com.discount.ai.ai.mcp.ToolNameConflictResolver conflictResolver;

    /** 工具集按意图缓存，避免每次请求都做类型解析 */
    private final java.util.Map<String, ToolCallback[]> cache = new java.util.concurrent.ConcurrentHashMap<>();

    /** 按意图返回工具回调集（含可用的 MCP 外部工具） */
    public ToolCallback[] forIntent(ShoppingIntent intent) {
        String key = cacheKey(intent);
        return cache.computeIfAbsent(key, k -> build(intent));
    }

    /** 全部工具（供 MCP 工具清单接口与调试使用） */
    public ToolCallback[] all() {
        return cache.computeIfAbsent("ALL", k -> build(null));
    }

    /** 本地已注册的工具 Bean 名，用于 MCP 名冲突处理（本地优先） */
    public Set<String> localToolNames() {
        Set<String> names = new LinkedHashSet<>();
        for (ToolCallback cb : all()) {
            names.add(cb.getToolDefinition().name());
        }
        return names;
    }

    private ToolCallback[] build(ShoppingIntent intent) {
        // 1) 本地工具：只有"查自己的库"这一层（商品/优惠试算/订单）
        List<Object> beans = new ArrayList<>();
        for (String name : BASE_TOOLS) {
            Object bean = getQuietly(name);
            if (bean != null) {
                beans.add(bean);
            }
        }
        ToolCallback[] local;
        if (beans.isEmpty()) {
            log.warn("未找到任何本地工具 Bean，智能体将仅使用 MCP 外部能力（请确认 {} 已注册）", BASE_TOOLS);
            local = new ToolCallback[0];
        } else {
            try {
                local = ToolCallbacks.from(beans.toArray());
            } catch (Exception e) {
                log.error("本地工具集构建失败: {}", e.getMessage(), e);
                local = new ToolCallback[0];
            }
        }

        // 2) 外部能力：全部来自 MCP（联网搜索 / 网页抓取 / PDF / 资源下载）
        List<ToolCallback> remote = filterByIntent(remoteCallbacks(), intent);

        // 3) 合并（本地优先，重名时远端自动加 mcp_ 前缀）
        ToolCallback[] merged;
        if (remote.isEmpty()) {
            merged = local;
        } else {
            try {
                merged = conflictResolver.resolve(java.util.Arrays.asList(local), remote);
            } catch (Exception e) {
                log.warn("MCP 工具合并失败，本次仅使用本地工具: {}", e.getMessage());
                merged = local;
            }
        }
        log.debug("工具集构建完成: 本地 {} + MCP {} -> 共 {}（意图={}）",
                local.length, remote.size(), merged.length, intent == null ? "ALL" : "按需");
        return merged;
    }

    /** 取 MCP 工具；MCP 是外部依赖，任何异常都不得影响本地工具可用性 */
    private List<ToolCallback> remoteCallbacks() {
        try {
            return mcpRegistry.toolCallbacks();
        } catch (Exception e) {
            log.warn("获取 MCP 工具失败，本次仅使用本地工具: {}", e.getMessage());
            return java.util.List.of();
        }
    }

    /**
     * 按意图裁剪 MCP 能力。
     *
     * <p>意图为 null（{@link #all()}）时返回全部，用于工具清单与诊断；
     * 否则只保留本意图需要的外部能力，避免把"联网"工具塞进纯站内问答，
     * 减少模型误用（例如问订单却去上网搜）。
     */
    private List<ToolCallback> filterByIntent(List<ToolCallback> remote, ShoppingIntent intent) {
        if (intent == null) {
            return remote;
        }
        List<String> wanted = new ArrayList<>();

        // 联网能力：显式要求联网，或问题本身属于"找商品/比价"时都要给。
        // 为什么"找商品"也要给：本站没有的品牌型号很常见，
        // 此时模型必须能先查库、查不到再联网，否则"分析全网优惠"就无从谈起。
        // 真正的"先库后网"由系统提示词约束（先 productQuery，命中即不再联网）。
        String type = intent.getIntent() == null ? "" : intent.getIntent().trim().toUpperCase();
        boolean shoppingIntent = type.equals("PRODUCT_RECOMMEND")
                || type.equals("PRICE_COMPARE")
                || type.isEmpty();
        if (Boolean.TRUE.equals(intent.getNeedWebSearch()) || shoppingIntent) {
            wanted.addAll(WEB_CAPABILITIES);
        }
        if (Boolean.TRUE.equals(intent.getNeedDocument())) {
            wanted.addAll(DOC_CAPABILITIES);
        }
        if (wanted.isEmpty()) {
            return java.util.List.of();
        }
        List<ToolCallback> out = new ArrayList<>();
        for (ToolCallback cb : remote) {
            String name = cb.getToolDefinition().name();
            for (String w : wanted) {
                if (name.equals(w) || name.endsWith("_" + w) || name.contains(w)) {
                    out.add(cb);
                    break;
                }
            }
        }
        return out;
    }

    private Object getQuietly(String beanName) {
        try {
            return ctx.getBean(beanName);
        } catch (Exception e) {
            log.debug("工具 Bean 不存在，已跳过: {}", beanName);
            return null;
        }
    }

    private String cacheKey(ShoppingIntent intent) {
        if (intent == null) {
            return "ALL";
        }
        return (Boolean.TRUE.equals(intent.getNeedWebSearch()) ? "W" : "-")
                + (Boolean.TRUE.equals(intent.getNeedDocument()) ? "D" : "-");
    }
}
