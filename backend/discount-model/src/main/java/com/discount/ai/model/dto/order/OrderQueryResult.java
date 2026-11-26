package com.discount.ai.model.dto.order;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 本人订单查询结果（{@code OrderQueryTool} 的出参载体）。
 *
 * <p>职责：把"某个用户自己的订单 + 自己的可用券"聚合成一个既适合 JSON 返回、
 * 也适合直接拼进大模型上下文的人类可读结构。所有字段都是调用者本人的数据，
 * 不包含任何他人信息（越权防护由 {@code OrderServiceImpl#queryOwn} 在 SQL 层强制过滤）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OrderQueryResult implements Serializable {

    /** 订单行（已按 create_time 倒序、已按 limit 截断） */
    private List<OrderRow> orders;

    /** 我的可用券描述，如 "满300减50（有效期至2026-11-01）" */
    private List<String> coupons;

    /** 自然语言摘要，如 "共 3 笔订单，其中待支付 1 笔；合计实付 458.00 元；可用券 2 张。" */
    private String summary;

    /**
     * 订单单行视图：金额、状态、时间与商品标题快照。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class OrderRow implements Serializable {

        private String orderNo;
        /** 商品总额（优惠前） */
        private BigDecimal totalAmount;
        /** 优惠总额 */
        private BigDecimal discountAmount;
        /** 实付 */
        private BigDecimal payAmount;
        /** PENDING / PAID / CANCELLED / CLOSED */
        private String status;
        /** 下单时间，格式 yyyy-MM-dd HH:mm:ss */
        private String createTime;
        /** 所用券与计算过程（人类可读文本，非原始 JSON） */
        private String couponDetail;
        /** 商品标题快照 */
        private List<String> itemTitles;

        /**
         * 人类可读单行，供大模型直接引用（无需再解析 JSON）。
         */
        public String toLine() {
            List<String> parts = new ArrayList<>();
            parts.add("【" + statusName(status) + "】");
            parts.add("订单号 " + (orderNo == null ? "-" : orderNo));
            List<String> titles = itemTitles == null ? Collections.emptyList() : itemTitles;
            parts.add("商品：" + (titles.isEmpty() ? "-" : String.join("、", titles)));
            parts.add("原价 " + amount(totalAmount) + "，优惠 " + amount(discountAmount)
                    + "，实付 " + amount(payAmount));
            if (couponDetail != null && !couponDetail.isBlank()) {
                parts.add("优惠明细：" + couponDetail);
            }
            parts.add("下单时间 " + (createTime == null ? "-" : createTime));
            return parts.stream().collect(Collectors.joining(" | "));
        }

        /** 状态码 → 中文（未知状态原样返回） */
        public static String statusName(String status) {
            if (status == null) {
                return "未知";
            }
            return switch (status.toUpperCase()) {
                case "PENDING" -> "待支付";
                case "PAID" -> "已支付";
                case "CANCELLED" -> "已取消";
                case "CLOSED" -> "已关闭";
                default -> status;
            };
        }

        private static String amount(BigDecimal v) {
            return v == null ? "0.00" : v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
        }
    }
}
