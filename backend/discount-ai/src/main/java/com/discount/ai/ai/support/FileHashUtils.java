package com.discount.ai.ai.support;

import com.discount.ai.common.util.HashUtils;
import lombok.extern.slf4j.Slf4j;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 文件摘要工具。
 *
 * <p><b>为什么单独抽出来并做流式处理</b>：下载工具会把文件写到磁盘（可能到 20MB），
 * 再 {@code Files.readAllBytes} 只为算个 SHA-256 是纯粹的浪费——
 * 这里是"多占一份等量内存"的写法，在并发下载时会被放大成 OOM。
 * 因此统一走 {@link java.security.MessageDigest} 流式更新。
 */
@Slf4j
public final class FileHashUtils {

    private FileHashUtils() {
    }

    /** 流式计算文件 SHA-256（十六进制小写）；失败返回 null，绝不抛异常 */
    public static String sha256OfFile(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            return null;
        }
        try (InputStream in = Files.newInputStream(file)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            log.warn("计算文件摘要失败 file={}: {}", file, e.getMessage());
            return null;
        }
    }

    /** 字节数组摘要（复用 common 的实现，便于两处工具保持一致） */
    public static String sha256OfBytes(byte[] bytes) {
        return bytes == null ? null : HashUtils.sha256(java.util.Base64.getEncoder().encodeToString(bytes));
    }
}
