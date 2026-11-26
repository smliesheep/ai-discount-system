package com.discount.ai.tools;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 确定性 mock Embedding 服务：实现 OpenAI 兼容的 {@code POST /v1/embeddings}。
 *
 * <p><b>用途</b>：在没有真实 Embedding API Key 的情况下，验证 RAG <b>流水线机制</b>——
 * ETL 抽取/分块/元信息标注、向量写入 PGvector、按 docKey 删旧版本、元信息过滤检索、
 * 维度与 {@code vector(N)} 一致性。<b>无法</b>验证语义排序质量（向量由文本哈希生成，
 * 语义相近的文本不会有相近向量），这一点必须用真实 Embedding 模型验证。
 *
 * <p>向量生成：对文本取 SHA-256，展开为 1024 维、做 L2 归一化（余弦距离下行为稳定）。
 *
 * <p>用法：{@code java com.discount.ai.tools.MockEmbeddingServer 8093 1024}
 */
public final class MockEmbeddingServer {

    private static final Pattern INPUT_ARRAY = Pattern.compile("\"input\"\\s*:\\s*\\[(.*?)]", Pattern.DOTALL);
    private static final Pattern INPUT_STRING = Pattern.compile("\"input\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"", Pattern.DOTALL);
    private static final Pattern STRING_ITEM = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8093;
        int dim = args.length > 1 ? Integer.parseInt(args[1]) : 1024;

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", (HttpExchange ex) -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            List<String> inputs = parseInputs(body);
            StringBuilder sb = new StringBuilder();
            sb.append("{\"object\":\"list\",\"model\":\"mock-embedding\",\"data\":[");
            for (int i = 0; i < inputs.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append("{\"object\":\"embedding\",\"index\":").append(i)
                        .append(",\"embedding\":").append(vectorJson(inputs.get(i), dim)).append('}');
            }
            int tokens = inputs.stream().mapToInt(String::length).sum();
            sb.append("],\"usage\":{\"prompt_tokens\":").append(tokens)
                    .append(",\"total_tokens\":").append(tokens).append("}}");

            byte[] resp = sb.toString().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
            ex.sendResponseHeaders(200, resp.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(resp);
            }
            System.out.println("[MOCK-EMB] inputs=" + inputs.size()
                    + " dim=" + dim + " firstLen=" + (inputs.isEmpty() ? 0 : inputs.get(0).length()));
        });
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
        System.out.println("[MOCK-EMB] listening on http://localhost:" + port + "  dim=" + dim);
    }

    /** 兼容三种入参形态：字符串、字符串数组（本项目的批量分块场景） */
    private static List<String> parseInputs(String body) {
        List<String> out = new ArrayList<>();
        Matcher arr = INPUT_ARRAY.matcher(body);
        if (arr.find()) {
            Matcher item = STRING_ITEM.matcher(arr.group(1));
            while (item.find()) {
                out.add(unescape(item.group(1)));
            }
            return out;
        }
        Matcher single = INPUT_STRING.matcher(body);
        if (single.find()) {
            out.add(unescape(single.group(1)));
        }
        if (out.isEmpty()) {
            out.add("");
        }
        return out;
    }

    private static String unescape(String s) {
        return s.replace("\\n", "\n").replace("\\t", "\t")
                .replace("\\\"", "\"").replace("\\\\", "\\")
                .replace("\\r", "\r");
    }

    /** SHA-256 → 1024 维归一化向量 */
    private static String vectorJson(String text, int dim) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] seed = md.digest(text.getBytes(StandardCharsets.UTF_8));
            double[] v = new double[dim];
            // 用种子驱动的线性同余扩展，保证同一文本始终得到同一向量
            long state = 0;
            for (byte b : seed) {
                state = state * 31 + (b & 0xFF);
            }
            for (int i = 0; i < dim; i++) {
                state = state * 6364136223846793005L + 1442695040888963407L;
                v[i] = ((state >>> 11) / (double) (1L << 53)) - 0.5;
            }
            double norm = 0;
            for (double x : v) {
                norm += x * x;
            }
            norm = Math.sqrt(norm);
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < dim; i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(String.format(java.util.Locale.ROOT, "%.6f", v[i] / norm));
            }
            return sb.append(']').toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
