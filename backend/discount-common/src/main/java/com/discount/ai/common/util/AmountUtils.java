package com.discount.ai.common.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 金额工具：全系统金额统一 {@link BigDecimal} + 两位小数 HALF_UP。
 */
public final class AmountUtils {

    private AmountUtils() {
    }

    public static final int SCALE = 2;

    public static BigDecimal scale(BigDecimal v) {
        return v == null ? BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP)
                : v.setScale(SCALE, RoundingMode.HALF_UP);
    }

    public static BigDecimal of(String v) {
        return scale(new BigDecimal(v));
    }

    /** 不低于 0 的金额（优惠计算下限） */
    public static BigDecimal notNegative(BigDecimal v) {
        BigDecimal s = scale(v);
        return s.signum() < 0 ? BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP) : s;
    }

    public static BigDecimal sum(BigDecimal... values) {
        BigDecimal total = BigDecimal.ZERO;
        for (BigDecimal v : values) {
            if (v != null) {
                total = total.add(v);
            }
        }
        return scale(total);
    }

    /** 判断 a 是否 >= b（null 视为 0） */
    public static boolean gte(BigDecimal a, BigDecimal b) {
        return scale(a).compareTo(scale(b)) >= 0;
    }

    public static String format(BigDecimal v) {
        return scale(v).toPlainString();
    }
}
