package com.discount.ai.tools;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;

/**
 * REST 接口探测工具（本机 curl 的 TLS 受限，用 JDK HttpClient 替代）。
 *
 * <p>用法：
 * <pre>
 *   java com.discount.ai.tools.HttpProbe GET  /actuator/health
 *   java com.discount.ai.tools.HttpProbe POST /api/auth/login '{"username":"admin","password":"Admin@123"}'
 *   java com.discount.ai.tools.HttpProbe GET  /api/product/list "Authorization:Bearer xxx"
 *   java com.discount.ai.tools.HttpProbe POSTSSE /api/ai/chat/stream '{"question":"你好"}' "Authorization:Bearer xxx"
 * </pre>
 * 输出：状态码、响应头（截断）、响应体（完整）。
 */
public final class HttpProbe {

    private static final String BASE = System.getProperty("probe.base", "http://localhost:8080");

    /**
     * 内置测试载荷（UTF-8 常量放在 Java 源里，避免 PowerShell 5.1 读脚本时中文乱码）。
     * 用法: java ... HttpProbe PAYLOAD &lt;载荷名&gt;
     *
     * <p>注意用 {@link java.util.HashMap} 而非 {@code Map.of}：
     * 后者最多支持 10 组键值对，条目一多就会编译失败。
     */
    private static final java.util.Map<String, String> PAYLOADS = new java.util.HashMap<>();

    static {
        PAYLOADS.put("chat-intro", "{\"sessionKey\":\"e2e-1\",\"question\":\"你好，请用一句话介绍你能帮我做什么。\"}");
        PAYLOADS.put("chat-memory", "{\"sessionKey\":\"e2e-1\",\"question\":\"我上一条问的是什么？请复述里面的关键词。\"}");
        PAYLOADS.put("chat-product", "{\"sessionKey\":\"e2e-2\",\"question\":\"你们有哪些面霜？给我列出来。\"}");
        // 该问法刻意要求调用工具并复述工具结果，用于回归验证"工具调用链路是否打通"
        PAYLOADS.put("chat-tool-required",
                "{\"sessionKey\":\"e2e-tool\",\"question\":\"请务必调用 productQuery 工具查询站内所有面霜，"
                        + "然后告诉我：一共几款、每款的名称与原价分别是多少。不要凭记忆回答，必须用工具返回的数据。\"}");
        PAYLOADS.put("chat-calc", "{\"sessionKey\":\"e2e-3\",\"question\":\"200元以内的国货面霜有哪些？请给出原价。\"}");
        // PDF 工具有"内容过少"判据（>10KB，iText 关压缩后约需 ≥12 行），
        // 因此该载荷给足 15 行数据，用于端到端验证 PDF 生成→落库→签名下载全链路。
        PAYLOADS.put("chat-pdf",
                "{\"sessionKey\":\"e2e-pdf\",\"question\":\"请调用 pdfGenerate 工具生成一份 PDF 采购清单，"
                        + "标题为“国货面霜比价单”，表格第一行表头是 商品/品牌/原价/实付。"
                        + "数据15行：百雀羚紧致抗皱面霜/百雀羚/159.00/127.20；自然堂补水保湿面霜/自然堂/129.00/103.20；"
                        + "兰蔻高端修护面霜/兰蔻/680.00/544.00；佰草集氨基酸洁面乳/佰草集/89.00/71.20；"
                        + "百雀羚水嫩精华露/百雀羚/119.00/95.20；自然堂雪域精粹水/自然堂/99.00/79.20；"
                        + "佰草集新七白面膜/佰草集/139.00/111.20；百雀羚肌初赋活眼霜/百雀羚/179.00/143.20；"
                        + "自然堂凝时鲜颜精华/自然堂/209.00/167.20；兰蔻小黑瓶精华/兰蔻/1080.00/864.00；"
                        + "佰草集太极精华/佰草集/269.00/215.20；百雀羚臻颜修护霜/百雀羚/239.00/191.20；"
                        + "自然堂小紫瓶精华/自然堂/189.00/151.20；兰蔻菁纯面霜/兰蔻/1580.00/1264.00；"
                        + "佰草集典萃精华水/佰草集/159.00/127.20。生成后把下载链接给我。\"}");
        PAYLOADS.put("chat-websearch", "{\"sessionKey\":\"e2e-web\",\"question\":\"帮我联网查一下现在面霜的行情价格。\"}");
        PAYLOADS.put("chat-orders", "{\"sessionKey\":\"e2e-order\",\"question\":\"帮我查一下我的订单。\"}");
        PAYLOADS.put("login-admin", "{\"username\":\"admin\",\"password\":\"Admin@123\"}");
        PAYLOADS.put("coupon-calc", "{\"items\":[{\"name\":\"自然堂补水保湿面霜\",\"amount\":129.00}],\"ruleIds\":[2]}");
        PAYLOADS.put("coupon-calc-stack", "{\"items\":[{\"name\":\"组合下单\",\"amount\":600.00}],\"ruleIds\":[]}");
        PAYLOADS.put("etl-run", "{\"type\":\"INCREMENTAL\"}");
        PAYLOADS.put("etl-full", "{\"type\":\"FULL\"}");
        PAYLOADS.put("kb-search-coupon", "{\"query\":\"满减优惠券的使用门槛和叠加规则\",\"topK\":5}");
        PAYLOADS.put("kb-search-filter",
                "{\"query\":\"优惠规则\",\"topK\":5,\"filter\":\"docType == 'PROMOTION'\"}");
        PAYLOADS.put("kb-search-product", "{\"query\":\"缓解干燥的国货面霜\",\"topK\":3}");
        // 用于在 mock 向量（哈希生成、与查询近乎正交）下验证检索"机制"能否返回结果
        PAYLOADS.put("kb-search-nothreshold", "{\"query\":\"优惠规则\",\"topK\":5}");
        // 幂等验证用：同一 templateId 连发两次，第二次应被拦截
        PAYLOADS.put("coupon-receive", "{\"templateId\":2}");
        // 注册一个临时用户，用于验证需要 USER 角色的链路
        PAYLOADS.put("register-probe",
                "{\"username\":\"probe_idem_1\",\"password\":\"Probe@123\",\"nickname\":\"幂等测试用户\"}");
        PAYLOADS.put("login-probe", "{\"username\":\"probe_idem_1\",\"password\":\"Probe@123\"}");
        // ---- 全端点冒烟脚本用到的载荷（放这里避免 PowerShell 引号吞失）----
        PAYLOADS.put("register-smoke",
                "{\"username\":\"smoke_user_1\",\"password\":\"Smoke@123\",\"nickname\":\"冒烟测试用户\"}");
        PAYLOADS.put("login-smoke", "{\"username\":\"smoke_user_1\",\"password\":\"Smoke@123\"}");
        PAYLOADS.put("cart-add", "{\"productId\":2,\"quantity\":1}");
        PAYLOADS.put("cart-add2", "{\"productId\":3,\"quantity\":2}");
        PAYLOADS.put("cart-add-stock", "{\"productId\":2,\"quantity\":999999}");
        PAYLOADS.put("cart-update", "{\"quantity\":3}");
        // order-submit 需要非空 cartItemIds，运行期由脚本填入真实 id 后传入
        PAYLOADS.put("order-submit", "{\"cartItemIds\":[],\"userCouponIds\":[]}");
        PAYLOADS.put("chat-intent", "{\"question\":\"200元以内的国货面霜有哪些\"}");
        // ---- DB-first / 联网回落 验证用例 ----
        // A) 站内有的商品：应只查库并给出站内价格，不应联网
        PAYLOADS.put("chat-db-hit",
                "{\"sessionKey\":\"e2e-dbhit\",\"question\":\"你们站内的自然堂补水保湿面霜 50g 多少钱？有哪些优惠可以用？\"}");
        // B) 站内没有的商品：应先查库（为空）再联网，并给站外线索
        PAYLOADS.put("chat-db-miss",
                "{\"sessionKey\":\"e2e-dbmiss\",\"question\":\"iPhone 16 Pro 现在网上大概多少钱？哪个平台买比较便宜？\"}");
        // C) 明确要求全网比价
        PAYLOADS.put("chat-compare",
                "{\"sessionKey\":\"e2e-compare\",\"question\":\"帮我对比一下全网的面霜优惠，200元以内哪个最划算？\"}");
        PAYLOADS.put("profile-update", "{\"nickname\":\"冒烟测试用户改\",\"email\":\"smoke@example.com\"}");
        PAYLOADS.put("admin-product-create",
                "{\"categoryId\":1,\"title\":\"冒烟测试商品\",\"brand\":\"测试品牌\",\"origin\":\"中国\",\"price\":19.90,\"stock\":5,\"status\":1}");
        PAYLOADS.put("admin-promotion-create",
                "{\"name\":\"冒烟测试优惠\",\"type\":\"CASH\",\"threshold\":0,\"discountValue\":5,\"stackable\":0,\"priority\":99,"
                        + "\"effectiveFrom\":\"2025-01-01 00:00:00\",\"effectiveTo\":\"2027-12-31 23:59:59\",\"status\":1}");
        PAYLOADS.put("kb-doc-full",
                "{\"title\":\"冒烟测试政策文档\",\"docType\":\"POLICY\","
                        + "\"content\":\"这是一条用于全端点冒烟测试的政策文档，内容包含退换货说明。\"}");
        PAYLOADS.put("kb-doc", "{\"title\":\"临时测试政策\",\"docType\":\"POLICY\",\"content\":\"这是一条用于验收的临时政策：退货需在7天内提出。\"}");
    }

    public static void main(String[] args) throws Exception {
        String method = args.length > 0 ? args[0] : "GET";
        String path = args.length > 1 ? args[1] : "/actuator/health";
        // 参数约定：<method> <path> [body] [header]
        //  - body 传 "" 或 "-" 表示"无请求体"（用于 GET 但仍要传 header 的场景）
        //  - header 形如 "Authorization:Bearer xxx"
        String bodyArg = args.length > 2 ? args[2] : null;
        String header = args.length > 3 ? args[3] : null;

        String body = bodyArg;
        // 支持两种"外部传参"方式，避免 shell 拆参：
        //   1) "@文件路径"；
        //   2) 直接给一个"确实存在的文件路径"（无需 @ 前缀——PowerShell 里 @ 开头的
        //      参数有时被当作 splatting 语法，实测因此踩过坑，故支持无前缀形式）。
        // 注意该分支必须在下面的 "-"/空值归一化之前。
        if (body != null && body.startsWith("@")) {
            body = Files.readString(Paths.get(body.substring(1).trim()), StandardCharsets.UTF_8);
        } else if (body != null && !PAYLOADS.containsKey(body)) {
            try {
                Path asFile = Paths.get(body.trim());
                if (Files.isRegularFile(asFile)) {
                    body = Files.readString(asFile, StandardCharsets.UTF_8);
                }
            } catch (Exception ignored) {
                // 不是合法路径就按普通参数处理
            }
        }
        if (body != null && PAYLOADS.containsKey(body)) {
            body = PAYLOADS.get(body);
        }
        if (body != null && (body.isBlank() || "-".equals(body))) {
            // 1) 优先 PROBE_BODY（直接内容）
            String fromEnv = System.getenv("PROBE_BODY");
            if (fromEnv != null && !fromEnv.isBlank()) {
                body = fromEnv;
            } else {
                // 2) 其次 PROBE_BODY_FILE（文件路径）——shell 传参最可靠的方式
                String bodyFile = System.getenv("PROBE_BODY_FILE");
                body = (bodyFile != null && !bodyFile.isBlank())
                        ? Files.readString(Paths.get(bodyFile.trim()), StandardCharsets.UTF_8)
                        : null;
            }
        }
        if (header != null && (header.isBlank() || "-".equals(header))) {
            header = null;
        }
        // 兜底：若调用方把 header 误传在第 3 个位置（无 body 的 GET），自动纠正。
        // 注意必须排除"该参数其实是请求体文件路径"的情况——Windows 路径形如
        // C:\... 也含冒号，若先按冒号判断就会把文件路径当成 header 名，
        // 报出 invalid header name 或让请求体为空（表现为 A0402）。
        // 实测：带 Authorization 头 + JSON 字面量（经文件传递）的请求全部因此失败。
        boolean bodyLooksLikeFile = bodyArg != null && !PAYLOADS.containsKey(bodyArg);
        if (bodyLooksLikeFile) {
            try {
                bodyLooksLikeFile = Files.isRegularFile(Paths.get(bodyArg.trim()));
            } catch (Exception ignored) {
                bodyLooksLikeFile = false;
            }
        }
        if (header == null && !bodyLooksLikeFile && bodyArg != null && bodyArg.contains(":")) {
            header = bodyArg;
            body = null;
        }
        if (header != null) {
            System.out.println("[probe] 携带请求头: " + header.substring(0, Math.min(28, header.length())) + "...");
        } else {
            System.out.println("[probe] 未携带自定义请求头");
        }

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .version(HttpClient.Version.HTTP_1_1)
                .build();

        HttpRequest.Builder rb = HttpRequest.newBuilder()
                .uri(URI.create(BASE + path))
                .timeout(Duration.ofSeconds(180))
                .header("Content-Type", "application/json; charset=UTF-8")
                .header("Accept", "application/json, text/event-stream");

        if (header != null && header.contains(":")) {
            int i = header.indexOf(':');
            rb.header(header.substring(0, i).trim(), header.substring(i + 1).trim());
        }

        boolean sse = "POSTSSE".equalsIgnoreCase(method);
        String realMethod = sse ? "POST" : method.toUpperCase();
        if ("GET".equals(realMethod) || "DELETE".equals(realMethod)) {
            rb.method(realMethod, HttpRequest.BodyPublishers.noBody());
        } else {
            rb.method(realMethod, HttpRequest.BodyPublishers.ofString(
                    body == null ? "{}" : body, StandardCharsets.UTF_8));
        }

        System.out.println("==> " + realMethod + " " + BASE + path);
        if (sse) {
            // 流式：逐块打印，便于观察 SSE 事件时序
            HttpResponse<java.util.stream.Stream<String>> resp =
                    client.send(rb.build(), HttpResponse.BodyHandlers.ofLines());
            System.out.println("<== HTTP " + resp.statusCode());
            resp.body().forEach(line -> {
                if (!line.isBlank()) {
                    System.out.println("SSE| " + line);
                }
            });
            return;
        }

        HttpResponse<String> resp = client.send(rb.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        System.out.println("<== HTTP " + resp.statusCode());
        String ct = resp.headers().firstValue("Content-Type").orElse("");
        System.out.println("Content-Type: " + ct);
        resp.headers().firstValue("Access-Control-Allow-Origin")
                .ifPresent(v -> System.out.println("CORS-Allow-Origin: " + v));
        System.out.println("---- body ----");
        String b = resp.body();
        System.out.println(b);

        // 可选：把响应体写入文件，便于后续解析
        String out = System.getProperty("probe.out");
        if (out != null && b != null) {
            Path p = Paths.get(out);
            Files.writeString(p, b, StandardCharsets.UTF_8);
            System.out.println("---- saved: " + p.toAbsolutePath() + " ----");
        }
    }
}
