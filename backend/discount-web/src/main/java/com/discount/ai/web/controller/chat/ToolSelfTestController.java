package com.discount.ai.web.controller.chat;

import com.discount.ai.ai.agent.ToolRegistry;
import com.discount.ai.common.result.Result;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 工具调用链路自证端点：不经过记忆/RAG/SSE，直接做一次"最小可复现"的工具调用。
 *
 * <p>定位价值：当"模型把工具调用写成文本"时，可能的环节有记忆 Advisor、RAG Advisor、
 * 工具裁剪、工具定义生成、模型侧协议支持。本端点逐一剥离上述因素，
 * 只保留「ChatClient + 工具」这一最小组合，从而判断问题是否出在工具本身。
 */
@Slf4j
@RestController
@RequestMapping("/api/ai/diag")
@RequiredArgsConstructor
public class ToolSelfTestController {

    private final ChatModel chatModel;
    private final ChatClient.Builder chatClientBuilder;
    private final ToolRegistry toolRegistry;

    /**
     * 最小工具调用测试。
     *
     * @param question 提问，默认触发商品查询
     */
    @GetMapping("/tool-selftest")
    public Result<Map<String, Object>> selfTest(@RequestParam(required = false) String question) {
        String q = (question == null || question.isBlank())
                ? "你们有哪些面霜？请调用工具查询后再回答。"
                : question;

        // 只注入 productQuery 一个工具，把变量降到最少
        ToolCallback[] tools = toolRegistry.all();
        ToolCallback productQuery = null;
        for (ToolCallback cb : tools) {
            if ("productQuery".equals(cb.getToolDefinition().name())) {
                productQuery = cb;
                break;
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("question", q);
        out.put("chatModelClass", chatModel.getClass().getName());
        out.put("toolsTotal", tools.length);
        out.put("productQueryFound", productQuery != null);
        if (productQuery != null) {
            out.put("productQueryInputSchema", productQuery.getToolDefinition().inputSchema());
        }

        try {
            ChatClient client = chatClientBuilder.build();
            var spec = client.prompt().user(q);
            if (productQuery != null) {
                spec = spec.toolCallbacks(new ToolCallback[]{productQuery});
            }
            var resp = spec.call().chatClientResponse();
            var cr = resp == null ? null : resp.chatResponse();

            out.put("rawContent", cr == null || cr.getResult() == null
                    ? null : String.valueOf(cr.getResult().getOutput().getText()));
            out.put("hasToolCalls", cr != null && cr.hasToolCalls());
            if (cr != null && cr.hasToolCalls()) {
                out.put("toolCalls", cr.getResult().getOutput().getToolCalls());
            }
            out.put("finishReason", cr == null || cr.getResult() == null
                    ? null : String.valueOf(cr.getResult().getMetadata().getFinishReason()));
            out.put("usage", cr == null || cr.getMetadata() == null
                    ? null : cr.getMetadata().getUsage());
        } catch (Exception e) {
            log.error("工具自证失败", e);
            out.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        return Result.ok(out);
    }
}
