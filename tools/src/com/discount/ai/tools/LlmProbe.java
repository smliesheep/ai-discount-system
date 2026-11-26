package com.discount.ai.tools;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * 直接调用 OpenAI 兼容接口，用于在应用之外独立验证模型连通性与 Key 有效性。
 *
 * <p>用法: java com.discount.ai.tools.LlmProbe &lt;baseUrl&gt; &lt;apiKey&gt; &lt;model&gt; [prompt]
 * 例:   java com.discount.ai.tools.LlmProbe https://api.deepseek.com sk-xxx deepseek-chat
 */
public final class LlmProbe {

    public static void main(String[] args) throws Exception {
        String baseUrl = args.length > 0 ? args[0] : "https://api.deepseek.com";
        String apiKey = args.length > 1 ? args[1] : "";
        String model = args.length > 2 ? args[2] : "deepseek-chat";
        String mode = args.length > 3 ? args[3] : "plain";

        String body;
        if ("tools".equalsIgnoreCase(mode)) {
            // 验证模型是否支持 OpenAI 标准的 function calling（结构化 tool_calls 返回）
            body = "{"
                    + "\"model\":\"" + model + "\","
                    + "\"messages\":[{\"role\":\"user\",\"content\":\"北京今天天气怎么样？请调用工具查询。\"}],"
                    + "\"tools\":[{"
                    + "  \"type\":\"function\","
                    + "  \"function\":{"
                    + "    \"name\":\"getWeather\","
                    + "    \"description\":\"查询指定城市的当前天气\","
                    + "    \"parameters\":{\"type\":\"object\","
                    + "      \"properties\":{\"city\":{\"type\":\"string\",\"description\":\"城市名\"}},"
                    + "      \"required\":[\"city\"]}}}],"
                    + "\"tool_choice\":\"auto\","
                    + "\"max_tokens\":128,\"stream\":false}";
        } else {
            String prompt = args.length > 3 ? args[3] : "只回复两个字：通了";
            body = "{\"model\":\"" + model + "\","
                    + "\"messages\":[{\"role\":\"user\",\"content\":\"" + prompt.replace("\"", "\\\"") + "\"}],"
                    + "\"max_tokens\":32,\"stream\":false}";
        }

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                .timeout(Duration.ofSeconds(90))
                .header("Content-Type", "application/json; charset=UTF-8")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();

        long t0 = System.currentTimeMillis();
        HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        long cost = System.currentTimeMillis() - t0;

        System.out.println("==> POST " + baseUrl + "/chat/completions  model=" + model + "  mode=" + mode);
        System.out.println("<== HTTP " + resp.statusCode() + "  耗时 " + cost + "ms");
        String b = resp.body();
        System.out.println(b.length() > 4000 ? b.substring(0, 4000) + "..." : b);
    }
}
