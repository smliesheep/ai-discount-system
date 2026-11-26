package com.discount.ai.common.util;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 日期时间工具：统一格式，避免各处 new Formatter。
 */
public final class DateUtils {

    private DateUtils() {
    }

    public static final DateTimeFormatter DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    public static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    public static String fmt(LocalDateTime dt) {
        return dt == null ? null : DATETIME.format(dt);
    }

    public static String fmt(LocalDate d) {
        return d == null ? null : DATE.format(d);
    }

    /** ISO-8601（用于向量元信息中的有效期比较，字符串字典序可比） */
    public static String iso(LocalDateTime dt) {
        return dt == null ? null : dt.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
    }

    /** 文件名时间戳：20261014-153000 */
    public static String fileStamp() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
    }

    public static String today() {
        return DATE.format(LocalDate.now());
    }

    public static LocalDateTime parseDatetime(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        return LocalDateTime.parse(s, DATETIME);
    }

    public static LocalDateTime parseIso(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(s, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        } catch (Exception e) {
            return null;
        }
    }
}
