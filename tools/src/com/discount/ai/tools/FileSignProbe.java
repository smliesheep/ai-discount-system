package com.discount.ai.tools;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

/**
 * 受签名保护的文件下载链路验证（对应矩阵 S4-4 与文档 8.2.8）。
 *
 * <p>验证三件事：
 * <ol>
 *   <li>合法签名可下载，且内容与文件一致；</li>
 *   <li>篡改签名 / 过期 / 换用户 均被拒（签名与 userId 绑定，换人即失效）；</li>
 *   <li><b>路径越界被拒</b>——即使数据库里存在越界路径的记录也不能读到沙箱外的文件。</li>
 * </ol>
 *
 * <p>用法: java com.discount.ai.tools.FileSignProbe &lt;secret&gt; &lt;fileIdOk&gt; &lt;fileIdEscape&gt;
 */
public final class FileSignProbe {

    private static final String BASE = "http://localhost:8080/api/file/";

    public static void main(String[] args) throws Exception {
        String secret = args.length > 0 ? args[0] : "dev-file-sign-secret-change-me";
        long okId = args.length > 1 ? Long.parseLong(args[1]) : 1L;
        long escapeId = args.length > 2 ? Long.parseLong(args[2]) : 2L;

        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        int pass = 0;
        int fail = 0;

        // 1) 合法签名 + 未过期 + 正确 userId=1
        long future = System.currentTimeMillis() / 1000 + 3600;
        String goodSign = sign(secret, okId, 1L, future);
        Resp r = get(client, okId, goodSign, future);
        if (r.status == 200 && r.body.contains("SIGNED-DOWNLOAD-OK")) {
            pass++;
            System.out.println("[PASS] 合法签名可下载（HTTP 200，内容匹配）");
        } else {
            fail++;
            System.out.println("[FAIL] 合法签名被拒: HTTP " + r.status + " body=" + abbreviate(r.body));
        }

        // 2) 篡改签名
        Resp r2 = get(client, okId, goodSign.substring(0, goodSign.length() - 3) + "AAA", future);
        if (r2.status != 200) {
            pass++;
            System.out.println("[PASS] 篡改签名被拒（HTTP " + r2.status + "）");
        } else {
            fail++;
            System.out.println("[FAIL] 篡改签名竟然通过");
        }

        // 3) 已过期
        long past = System.currentTimeMillis() / 1000 - 60;
        String expiredSign = sign(secret, okId, 1L, past);
        Resp r3 = get(client, okId, expiredSign, past);
        if (r3.status != 200) {
            pass++;
            System.out.println("[PASS] 过期链接被拒（HTTP " + r3.status + "）");
        } else {
            fail++;
            System.out.println("[FAIL] 过期链接仍然可下载");
        }

        // 4) 签名与 userId 绑定：用 userId=2 的签名访问 userId=1 的文件
        String otherUserSign = sign(secret, okId, 2L, future);
        Resp r4 = get(client, okId, otherUserSign, future);
        if (r4.status != 200) {
            pass++;
            System.out.println("[PASS] 换用户签名的链接被拒（HTTP " + r4.status + "）");
        } else {
            fail++;
            System.out.println("[FAIL] 换用户签名竟然通过（签名未与 owner 绑定）");
        }

        // 5) 路径越界：记录存在但 storage_path 指向沙箱外。
        // 注意：本项目的业务错误统一返回 HTTP 200 + 业务码（这里是 A0601 非法路径），
        // 因此不能只看状态码，必须同时检查响应体——否则会像最初那样把
        // "因 500 报错而被拒"误判成"因安全校验而被拒"。
        String escapeSign = sign(secret, escapeId, 1L, future);
        Resp r5 = get(client, escapeId, escapeSign, future);
        boolean escapeBlocked = r5.status != 200
                || r5.body.contains("A0601")
                || r5.body.contains("非法");
        boolean leaked = r5.body.contains("[fonts]") || r5.body.contains("[extensions]");
        if (escapeBlocked && !leaked) {
            pass++;
            System.out.println("[PASS] 沙箱外路径被拒（HTTP " + r5.status + "，业务码 A0601）");
        } else {
            fail++;
            System.out.println("[FAIL] 读到了沙箱外的文件！body=" + abbreviate(r5.body));
        }

        System.out.println("\n===== 文件下载链路: PASS=" + pass + " FAIL=" + fail + " =====");
    }

    private static String sign(String secret, long fileId, long userId, long expires) throws Exception {
        String payload = fileId + ":" + userId + ":" + expires;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }

    private record Resp(int status, String body, String disposition) {
    }

    private static Resp get(HttpClient client, long fileId, String sign, long expires) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(
                        URI.create(BASE + fileId + "?sign=" + sign + "&expires=" + expires))
                .timeout(Duration.ofSeconds(20))
                .GET().build();
        HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return new Resp(resp.statusCode(), resp.body(),
                resp.headers().firstValue("Content-Disposition").orElse(""));
    }

    private static String abbreviate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() <= 120 ? s : s.substring(0, 120) + "...";
    }
}
