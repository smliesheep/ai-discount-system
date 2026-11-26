package com.discount.ai.tools;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.Executors;

/**
 * 极简 HTTP 抓包服务：接收请求并把原始请求体写入文件，用于看清客户端（如 Spring AI）
 * 到底发出了什么。响应由 {@code --response} 指定的文件内容决定。
 *
 * <p>用法：
 * <pre>
 *   java com.discount.ai.tools.MockLlm 8099 response.json out-request.json
 * </pre>
 * 然后把被测应用的 base-url 指向 http://localhost:8099，请求 OpenAiApi 的
 * /chat/completions 路径即可（本服务对任意路径都按同一逻辑处理）。
 */
public final class MockLlm {

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8099;
        Path responseFile = Paths.get(args.length > 1 ? args[1] : "response.json");
        Path outFile = Paths.get(args.length > 2 ? args[2] : "captured-request.json");

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", (HttpExchange ex) -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            try {
                // 追加模式：一次会话可能有多个请求（意图识别 + 主对话 + 工具回灌），
                // 覆盖写会丢掉前面的请求，导致误判"tools 未发送"。
                String wrapped = "\n===== REQUEST " + java.time.LocalTime.now()
                        + " bytes=" + body.length() + " =====\n" + body + "\n";
                Files.writeString(outFile, wrapped, StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE,
                        java.nio.file.StandardOpenOption.APPEND);
                System.out.println("[MOCK] " + ex.getRequestMethod() + " " + ex.getRequestURI()
                        + "  bodyBytes=" + body.length() + " -> " + outFile.toAbsolutePath());
            } catch (IOException e) {
                System.err.println("[MOCK] 写入请求体失败: " + e.getMessage());
            }

            byte[] resp = Files.exists(responseFile)
                    ? Files.readAllBytes(responseFile)
                    : "{}".getBytes(StandardCharsets.UTF_8);

            ex.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
            ex.sendResponseHeaders(200, resp.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(resp);
            }
        });
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
        System.out.println("[MOCK] listening on http://localhost:" + port
                + "  response=" + responseFile.toAbsolutePath());
    }
}
