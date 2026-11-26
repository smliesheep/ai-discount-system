package com.discount.ai.common.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 摘要工具：用于知识库内容去重（content_hash）、搜索结果缓存 key。
 */
public final class HashUtils {

    private HashUtils() {
    }

    /** SHA-256 十六进制小写（64 位） */
    public static String sha256(String text) {
        if (text == null) {
            return null;
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** 短摘要（16 位），用于缓存 key */
    public static String shortHash(String text) {
        String full = sha256(text);
        return full == null ? null : full.substring(0, 16);
    }
}
