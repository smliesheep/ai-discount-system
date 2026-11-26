package com.discount.ai.web.controller.chat;

import com.discount.ai.ai.agent.ToolRegistry;
import com.discount.ai.ai.config.AiProperties;
import com.discount.ai.common.result.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.context.ApplicationContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 诊断端点：把"工具是否真的注册到容器、是否真的会发给模型"变成可观测的事实。
 *
 * <p>存在的理由：工具调用不生效时，现象往往是"模型把调用写成了文本回复"，
 * 从应用日志上完全看不出是"工具没注册"还是"模型不支持"。
 * 有了这个端点，可以一眼确认：
 * <ul>
 *   <li>工具 Bean 是否在容器中（{@code toolBeansPresent}）；</li>
 *   <li>转换后的 {@code ToolCallback} 数量与名称（{@code exposedTools}）；</li>
 *   <li>当前 Provider 与模型（{@code chatProvider} / {@code model}）。</li>
 * </ul>
 *
 * <p>放在 {@code /api/ai/diag} 下并在 SaTokenConfig 中要求登录（不公开），
 * 因为它会暴露内部工具清单。
 */
@RestController
@RequestMapping("/api/ai/diag")
@RequiredArgsConstructor
public class AiDiagController {

    private final ApplicationContext ctx;
    private final ToolRegistry toolRegistry;
    private final AiProperties props;
    private final com.discount.ai.ai.support.RuntimeLogLevelSwitch logSwitch;

    private static final List<String> EXPECTED_TOOL_BEANS = List.of(
            "webSearchTool", "webPageFetchTool", "resourceDownloadTool", "pdfGenerateTool",
            "productQueryTool", "promotionCalcTool", "orderQueryTool");

    @GetMapping("/tools")
    public Result<Map<String, Object>> tools() {        Map<String, Object> out = new LinkedHashMap<>();

        Map<String, String> beans = new LinkedHashMap<>();
        for (String name : EXPECTED_TOOL_BEANS) {
            try {
                Object bean = ctx.getBean(name);
                beans.put(name, bean.getClass().getSimpleName());
            } catch (Exception e) {
                beans.put(name, "MISSING");
            }
        }
        out.put("toolBeansPresent", beans);

        ToolCallback[] all = toolRegistry.all();
        out.put("exposedToolCount", all.length);
        out.put("exposedTools", Arrays.stream(all)
                .map(cb -> cb.getToolDefinition().name())
                .toList());

        out.put("chatProvider", props.getActiveProvider());
        out.put("modelPrimary", props.getModels().getPrimary());
        out.put("toolsEnabled", props.getChat().isToolsEnabled());
        return Result.ok(out);
    }

    /**
     * 动态打开 Spring AI 的详细日志（抓取发给模型的请求体与响应体）。
     *
     * <p>排查"工具调用不生效""模型返回格式异常"时的关键手段：
     * 只有看到真实请求体，才能区分"工具没发出去"还是"模型没按协议回"。
     */
    @GetMapping("/log-verbose")
    public Result<String> logVerbose() {
        return Result.ok(logSwitch.enableAiVerbose());
    }

    /** 调整单个 logger 级别：/log-level?name=org.springframework.ai.openai&level=DEBUG */
    @GetMapping("/log-level")
    public Result<String> logLevel(@RequestParam String name,
                                   @RequestParam(defaultValue = "DEBUG") String level) {
        return Result.ok(name + " = " + logSwitch.setLevel(name, level));
    }
}
