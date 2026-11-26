package com.discount.ai.ai.support;

import lombok.extern.slf4j.Slf4j;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

/**
 * 工具侧的 HTTP 底座：限时、限量、可控重定向。
 *
 * <p><b>为什么不用 RestTemplate/WebClient</b>：工具调用发生在 Spring AI 的执行链路里，
 * 需要的是"同步、短超时、可硬中断"的极简 HTTP 客户端。JDK 自带的
 * {@link HttpClient} 无额外依赖、超时语义明确（连接与请求分别可设），
 * 且不会把工具调用卷进响应式调度的线程模型里。
 *
 * <p><b>为什么手动处理重定向</b>：如果用 {@code Redirect.NORMAL}，最终落点由
 * 服务端返回的 {@code Location} 决定——白名单域名可以把请求 302 到
 * {@code http://127.0.0.1:8080/...}，从而绕过 {@link UrlSecurityUtils} 的校验。
 * 因此这里统一 <b>不自动跟随</b>，由调用方在每一跳上重新做白名单与 SSRF 校验。
 *
 * <p><b>安全边界</b>：本类只负责"别把内存撑爆、别把线程吊死"，
 * 地址合法性一律交给调用方（{@link UrlSecurityUtils}）。
 */
@Slf4j
public final class HttpSupport {

    /** 单次抓取最大读取字节（2MB）：正文提取只需要 HTML 文本，超出基本是二进制或恶意膨胀 */
    public static final int MAX_FETCH_BYTES = 2 * 1024 * 1024;

    /** 最多跟随 3 跳重定向 */
    public static final int MAX_REDIRECTS = 3;

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private HttpSupport() {
    }

    /** 抓取结果 */
    public record FetchResult(int statusCode, String finalUrl, byte[] body, String contentType) {
    }

    /**
     * GET 抓取（自动处理有限跳数的重定向）。
     *
     * @param url       已通过安全校验的地址
     * @param userAgent User-Agent
     * @param timeoutMs 单跳超时
     * @param maxBytes  正文字节上限，超出即截断（不报错，交由调用方判断是否可用）
     * @param verifier  每一跳的安全校验回调（返回 null 表示通过，否则返回拒绝原因）
     * @throws IOException          网络/协议异常
     * @throws InterruptedException 线程被中断（上层会转成工具失败，不会吞掉中断标记）
     */
    public static FetchResult get(String url, String userAgent, long timeoutMs, int maxBytes,
                                  java.util.function.Function<String, String> verifier)
            throws IOException, InterruptedException {
        String current = url;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            if (hop > 0) {
                String reason = verifier == null ? null : verifier.apply(current);
                if (reason != null) {
                    throw new IOException("重定向目标被拒绝：" + reason);
                }
            }
            HttpRequest request = HttpRequest.newBuilder(URI.create(current))
                    .timeout(Duration.ofMillis(timeoutMs <= 0 ? 10000L : timeoutMs))
                    .header("User-Agent", userAgent == null ? "Mozilla/5.0" : userAgent)
                    .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6")
                    .GET()
                    .build();

            HttpResponse<InputStream> response =
                    CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream());

            int code = response.statusCode();
            String location = response.headers().firstValue("location").orElse(null);

            if (isRedirect(code) && location != null && !location.isBlank()) {
                closeQuietly(response.body());
                current = URI.create(current).resolve(location.trim()).toString();
                log.debug("处理重定向 {} -> {}", code, current);
                continue;
            }

            // 非 2xx 直接把状态码交给调用方，由它转成面向模型的失败话术
            byte[] body = readLimited(response.body(), maxBytes);
            String contentType = response.headers().firstValue("content-type").orElse("");
            return new FetchResult(code, current, body, contentType);
        }
        throw new IOException("重定向次数过多（超过 " + MAX_REDIRECTS + " 跳）");
    }

    /**
     * GET 带请求头的原始响应（供可配置的搜索服务使用）。
     *
     * @param headers 额外请求头（如鉴权）
     */
    public static HttpResponse<byte[]> getRaw(String url, String userAgent, long timeoutMs,
                                              Map<String, String> headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(timeoutMs <= 0 ? 10000L : timeoutMs))
                .header("User-Agent", userAgent == null ? "Mozilla/5.0" : userAgent)
                .header("Accept", "application/json,text/plain,*/*")
                .GET();
        if (headers != null) {
            headers.forEach((k, v) -> {
                if (k != null && v != null && !v.isBlank()) {
                    builder.header(k, v);
                }
            });
        }
        return CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    /**
     * 流式下载到文件，并在写入过程中硬限制总字节数。
     *
     * <p><b>为什么边写边算</b>：先下载到内存再判断大小，攻击者用一个 10GB 的
     * {@code Content-Length} 就能把服务打挂。这里每写一块就累加，
     * 一旦超过上限立刻停止并把半成品文件删掉——避免沙箱里留下垃圾、
     * 也避免"磁盘被悄悄写满"。
     *
     * @return 实际写入字节数与内容类型
     * @throws DownloadLimitExceededException 超出上限（调用方负责清理文件）
     */
    public static DownloadOutcome downloadTo(String url, String userAgent, long timeoutMs,
                                             long maxBytes, Path target,
                                             java.util.function.Function<String, String> verifier)
            throws IOException, InterruptedException {
        String current = url;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            if (hop > 0) {
                String reason = verifier == null ? null : verifier.apply(current);
                if (reason != null) {
                    throw new IOException("重定向目标被拒绝：" + reason);
                }
            }
            HttpRequest request = HttpRequest.newBuilder(URI.create(current))
                    .timeout(Duration.ofMillis(timeoutMs <= 0 ? 10000L : timeoutMs))
                    .header("User-Agent", userAgent == null ? "Mozilla/5.0" : userAgent)
                    .header("Accept", "*/*")
                    .GET()
                    .build();

            HttpResponse<InputStream> response =
                    CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream());
            int code = response.statusCode();
            String location = response.headers().firstValue("location").orElse(null);

            if (isRedirect(code) && location != null && !location.isBlank()) {
                closeQuietly(response.body());
                current = URI.create(current).resolve(location.trim()).toString();
                continue;
            }
            if (code < 200 || code >= 300) {
                closeQuietly(response.body());
                throw new IOException("远端返回 HTTP " + code);
            }

            long written = 0L;
            try (InputStream in = response.body();
                 OutputStream out = Files.newOutputStream(target)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    written += n;
                    if (written > maxBytes) {
                        throw new DownloadLimitExceededException(maxBytes);
                    }
                    out.write(buf, 0, n);
                }
            }
            String contentType = response.headers().firstValue("content-type").orElse("");
            long declared = response.headers().firstValueAsLong("content-length").orElse(-1L);
            return new DownloadOutcome(written, contentType, declared, current);
        }
        throw new IOException("重定向次数过多（超过 " + MAX_REDIRECTS + " 跳）");
    }

    /** 下载结果 */
    public record DownloadOutcome(long bytes, String contentType, long declaredLength, String finalUrl) {
    }

    /** 超出下载上限（工具侧据此删除半成品文件并返回失败） */
    public static class DownloadLimitExceededException extends IOException {
        public DownloadLimitExceededException(long maxBytes) {
            super("文件体积超过上限 " + maxBytes + " 字节");
        }
    }

    private static boolean isRedirect(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    private static byte[] readLimited(InputStream in, int maxBytes) throws IOException {
        try (InputStream stream = in) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(8192);
            byte[] buf = new byte[8192];
            int n;
            while ((n = stream.read(buf)) > 0) {
                if (bos.size() + n > maxBytes) {
                    bos.write(buf, 0, Math.max(0, maxBytes - bos.size()));
                    log.debug("正文超过 {} 字节，已截断", maxBytes);
                    break;
                }
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        }
    }

    private static void closeQuietly(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (IOException ignore) {
                // 关闭失败不影响主流程
            }
        }
    }
}
