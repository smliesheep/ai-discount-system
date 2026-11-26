package com.discount.ai.tools;

import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.List;

/**
 * 隔离实验：绕开 ChatClient/Advisor，直接把带工具回调的 options 交给 OpenAiChatModel，
 * 请求打到本地抓包服务，用于判定"tools 字段未被写入请求"发生在哪一层。
 *
 * <p>用法: java -cp &lt;cp&gt; com.discount.ai.tools.ToolWireCheck http://localhost:8096 sk-test
 */
public final class ToolWireCheck {

    /** 被测工具 */
    public static class WeatherTool {
        @Tool(name = "getWeather", description = "查询指定城市的当前天气")
        public String getWeather(@ToolParam(description = "城市名，如 北京") String city) {
            return "晴，25 度";
        }
    }

    public static void main(String[] args) {
        String baseUrl = args.length > 0 ? args[0] : "http://localhost:8096";
        String apiKey = args.length > 1 ? args[1] : "sk-test";

        OpenAiApi api = OpenAiApi.builder().apiKey(apiKey).baseUrl(baseUrl).build();
        ToolCallback[] callbacks = ToolCallbacks.from(new WeatherTool());
        System.out.println("工具回调数: " + callbacks.length
                + " 名称=" + callbacks[0].getToolDefinition().name());

        // 场景 A：工具放进 defaultOptions
        OpenAiChatOptions defaults = OpenAiChatOptions.builder()
                .model("deepseek-chat")
                .temperature(0.3)
                .internalToolExecutionEnabled(true)
                .toolCallbacks(callbacks)
                .build();
        ChatModel modelA = OpenAiChatModel.builder()
                .openAiApi(api)
                .defaultOptions(defaults)
                .toolCallingManager(DefaultToolCallingManager.builder().build())
                .build();

        System.out.println("=== 场景 A：工具在 defaultOptions ===");
        try {
            var r = modelA.call(new Prompt(new UserMessage("北京天气如何？")));
            System.out.println("  -> " + (r.getResult() == null ? "null" : r.getResult().getOutput().getText()));
        } catch (Exception e) {
            System.out.println("  异常: " + e.getClass().getSimpleName() + " - " + e.getMessage());
        }

        // 场景 B：工具放进调用期 options
        OpenAiChatOptions runtime = OpenAiChatOptions.builder()
                .model("deepseek-chat")
                .temperature(0.3)
                .internalToolExecutionEnabled(true)
                .toolCallbacks(callbacks)
                .build();
        ChatModel modelB = OpenAiChatModel.builder()
                .openAiApi(api)
                .defaultOptions(OpenAiChatOptions.builder().model("deepseek-chat").build())
                .toolCallingManager(DefaultToolCallingManager.builder().build())
                .build();

        System.out.println("=== 场景 B：工具在调用期 options ===");
        try {
            var r = modelB.call(new Prompt(List.of(new UserMessage("北京天气如何？")), runtime));
            System.out.println("  -> " + (r.getResult() == null ? "null" : r.getResult().getOutput().getText()));
        } catch (Exception e) {
            System.out.println("  异常: " + e.getClass().getSimpleName() + " - " + e.getMessage());
        }
    }
}
