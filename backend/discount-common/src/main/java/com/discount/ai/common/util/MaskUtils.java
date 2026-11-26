package com.discount.ai.common.util;

/**
 * 敏感信息脱敏：日志与接口响应统一走这里。
 * 见《开发设计手册》11.4 数据合规。
 */
public final class MaskUtils {

    private MaskUtils() {
    }

    /** 手机号：138****8888 */
    public static String phone(String phone) {
        if (phone == null || phone.length() < 7) {
            return phone;
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    /** 邮箱：ab***@example.com */
    public static String email(String email) {
        if (email == null || !email.contains("@")) {
            return email;
        }
        int at = email.indexOf('@');
        String name = email.substring(0, at);
        String domain = email.substring(at);
        if (name.length() <= 2) {
            return name.charAt(0) + "***" + domain;
        }
        return name.substring(0, 2) + "***" + domain;
    }

    /** API Key：sk-abc...xyz */
    public static String secret(String secret) {
        if (secret == null || secret.length() < 8) {
            return "***";
        }
        return secret.substring(0, 4) + "***" + secret.substring(secret.length() - 4);
    }

    /**
     * 日志脱敏：把常见密钥/口令牌样式替换掉，避免落到日志文件。
     */
    public static String sanitizeForLog(String text) {
        if (text == null) {
            return null;
        }
        String out = text;
        // API Key / Bearer token
        out = out.replaceAll("(?i)(sk-[A-Za-z0-9]{6})[A-Za-z0-9_-]+", "$1***");
        out = out.replaceAll("(?i)(bearer\\s+[A-Za-z0-9]{6})[A-Za-z0-9._-]+", "$1***");
        out = out.replaceAll("(?i)(\"password\"\\s*:\\s*\")[^\"]*(\")", "$1***$2");
        // 手机号
        out = out.replaceAll("\\b(1[3-9]\\d)\\d{4}(\\d{4})\\b", "$1****$2");
        return out;
    }

    /** 截断长文本（用于工具出参摘要） */
    public static String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max) + "...(truncated)";
    }
}
