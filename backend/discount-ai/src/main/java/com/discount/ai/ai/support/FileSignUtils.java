package com.discount.ai.ai.support;

import lombok.extern.slf4j.Slf4j;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;

/**
 * 文件访问签名工具（供 {@code ResourceDownloadTool} 与 {@code PdfGenerateTool} 共用）。
 *
 * <p><b>职责</b>：把"沙箱内的文件 + 过期时间 + 属主"折叠成一个不可伪造的下载 URL，
 * 避免两处工具各写一份 HMAC 逻辑导致签名规则漂移（一处改了另一处没改，
 * 结果是"生成的文件能下、下载的文件 403"这类极难排查的问题）。
 *
 * <p><b>签名规则</b>：{@code sign = base64url(HmacSHA256(secret, "fileId:userId:expires"))}，
 * 最终 URL 形如 {@code ${public-base-url}/{fileId}?sign=...&expires=...}。
 * 校验方（文件下载接口）用同样的规则重算并比对，同时校验 {@code expires} 未过期——
 * 因此 URL 泄露的后果被限制为"在有效期内被他人下载这一个文件"，而不是"可遍历下载任意文件"。
 *
 * <p><b>安全边界</b>：本类只做签名，不做鉴权决策；沙箱路径校验见 {@link #isInsideSandbox}。
 */
@Slf4j
public final class FileSignUtils {

    /** 默认链接有效期（与 yml 中 file.sign-expire-minutes 的缺省值保持一致） */
    public static final Duration DEFAULT_TTL = Duration.ofMinutes(60);

    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private FileSignUtils() {
    }

    /**
     * 生成带签名的访问地址。
     *
     * @param publicBaseUrl 对外基地址，如 {@code http://localhost:8080/api/file}
     * @param secret        {@code app.file.sign-secret}
     * @param fileId        {@code ai_file_record.id}
     * @param userId        文件属主
     * @param expiresEpochSec 过期时间（epoch 秒）
     */
    public static String buildAccessUrl(String publicBaseUrl, String secret, Long fileId,
                                        Long userId, long expiresEpochSec) {
        String sign = sign(secret, fileId, userId, expiresEpochSec);
        String base = publicBaseUrl == null || publicBaseUrl.isBlank()
                ? "" : publicBaseUrl.replaceAll("/+$", "");
        return base + "/" + fileId + "?sign=" + sign + "&expires=" + expiresEpochSec;
    }

    /** 计算签名（对失败场景返回空串，由调用方按"无签名"处理，绝不抛异常） */
    public static String sign(String secret, Long fileId, Long userId, long expiresEpochSec) {
        String payload = fileId + ":" + userId + ":" + expiresEpochSec;
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec((secret == null ? "" : secret).getBytes(StandardCharsets.UTF_8),
                    HMAC_ALGORITHM));
            byte[] raw = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        } catch (Exception e) {
            log.error("文件签名计算失败（请检查 FILE_SIGN_SECRET 配置）: {}", e.getMessage());
            return "";
        }
    }

    /** 过期时间（epoch 秒） */
    public static long expiresAt(Duration ttl) {
        Duration use = (ttl == null || ttl.isZero() || ttl.isNegative()) ? DEFAULT_TTL : ttl;
        return Instant.now().plus(use).getEpochSecond();
    }

    /**
     * 沙箱路径穿越防护：目标绝对路径必须落在沙箱根之内。
     *
     * <p>两道拦截：{@code ..} 片段（无论怎么拼接）与绝对路径前缀。
     * 只靠"字符串 contains .."会被 {@code a/../../b} 这类绕过，因此这里以
     * {@link Path#normalize()} 之后的绝对路径前缀比对为准。
     *
     * @param sandboxRoot 沙箱根（可为相对路径，内部会转绝对路径）
     * @param target      目标文件
     * @return true 表示在沙箱内（允许写）
     */
    public static boolean isInsideSandbox(String sandboxRoot, Path target) {
        if (sandboxRoot == null || sandboxRoot.isBlank() || target == null) {
            return false;
        }
        try {
            Path root = Paths.get(sandboxRoot).toAbsolutePath().normalize();
            Path abs = target.toAbsolutePath().normalize();
            return abs.startsWith(root);
        } catch (Exception e) {
            log.warn("沙箱路径校验异常: root={} target={} reason={}", sandboxRoot, target, e.getMessage());
            return false;
        }
    }

    /** 沙箱根绝对路径（归一化），用于创建目录 */
    public static Path sandboxRoot(String sandboxRoot) {
        return Paths.get(sandboxRoot).toAbsolutePath().normalize();
    }

    /**
     * 清洗文件名中不适合落盘/回显的字符。
     *
     * <p>注意：这里只处理"好看/可用"，<b>不承担安全职责</b>——
     * 安全由 {@link #isInsideSandbox} 兜底，两者不可互相替代。
     */
    public static String sanitize(String raw, String fallback, int maxLen) {
        String s = raw == null ? "" : raw.trim();
        s = s.replaceAll("[\\\\/:*?\"<>|]", "_")
                .replaceAll("[\\r\\n\\t]", "_")
                .replaceAll("\\s+", "_")
                .replaceAll("_+", "_")
                .replaceAll("^[._]+", "");
        if (s.isEmpty()) {
            s = fallback;
        }
        if (s.length() > maxLen) {
            s = s.substring(0, maxLen);
        }
        return s;
    }

    /** 取小写扩展名（不含点）；无扩展名返回空串 */
    public static String extensionOf(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
