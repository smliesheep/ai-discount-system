package com.discount.ai.model.dto.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 商品域 / 优惠域 / 交易域接口的请求体（web 层入参）。
 *
 * <p>对应接口：{@code /api/coupon/*}、{@code /api/cart/*}、{@code /api/order/*}、
 * {@code /api/admin/promotion*}。
 */
public final class ShopDtos {

    private ShopDtos() {
    }

    /** 优惠计算入参项（与 {@code PromotionCalcItem} 结构一致，但做参数校验） */
    public record CalcItemReq(
            @Size(max = 255, message = "长度不能超过 255")
            String name,

            @NotNull(message = "不能为空")
            @DecimalMin(value = "0", message = "不能为负数")
            BigDecimal amount) {
    }

    /** POST /api/coupon/calc */
    public record CalcReq(
            @NotEmpty(message = "不能为空")
            @Valid
            List<CalcItemReq> items,

            List<Long> ruleIds) {
    }

    /** POST /api/coupon/receive */
    public record CouponReceiveReq(
            @NotNull(message = "不能为空")
            @Min(value = 1, message = "必须为正整数")
            Long templateId) {
    }

    /** POST /api/cart/add */
    public record CartAddReq(
            @NotNull(message = "不能为空")
            @Min(value = 1, message = "必须为正整数")
            Long productId,

            @NotNull(message = "不能为空")
            @Min(value = 1, message = "至少为 1")
            @Max(value = 999, message = "不能超过 999")
            Integer quantity) {
    }

    /** PUT /api/cart/{id} */
    public record CartUpdateReq(
            @NotNull(message = "不能为空")
            @Min(value = 1, message = "至少为 1")
            @Max(value = 999, message = "不能超过 999")
            Integer quantity) {
    }

    /** POST /api/order/submit（userCouponIds 允许为空或 null） */
    public record OrderSubmitReq(
            @NotEmpty(message = "不能为空")
            List<Long> cartItemIds,

            List<Long> userCouponIds) {
    }

    /** POST/PUT /api/admin/promotion —— 新建/修改优惠规则 */
    public record PromotionRuleReq(
            @NotBlank(message = "不能为空")
            @Size(max = 128, message = "长度不能超过 128")
            String name,

            @NotBlank(message = "不能为空")
            @Pattern(regexp = "FULL_REDUCE|DISCOUNT|CASH|NEW_USER", message = "取值不合法")
            String type,

            @DecimalMin(value = "0", message = "不能为负数")
            BigDecimal threshold,

            @NotNull(message = "不能为空")
            @DecimalMin(value = "0", message = "不能为负数")
            BigDecimal discountValue,

            @Min(value = 0, message = "只能是 0 或 1")
            @Max(value = 1, message = "只能是 0 或 1")
            Integer stackable,

            @Min(value = 0, message = "不能为负数")
            Integer priority,

            String scopeJson,

            /**
             * 生效时间。必填——promotion_rule.effective_from 是 NOT NULL 且无数据库默认值，
             * 缺失会让 INSERT 报 "Field 'effective_from' doesn't have a default value"（HTTP 500）。
             * 该字段曾在 DTO 中缺失，导致"管理端新建优惠"功能整体不可用。
             */
            @NotNull(message = "不能为空")
            LocalDateTime effectiveFrom,

            /** 失效时间。必填，理由同上；过期后不得被 RAG 命中。 */
            @NotNull(message = "不能为空")
            LocalDateTime effectiveTo,

            @Min(value = 0, message = "只能是 0 或 1")
            @Max(value = 1, message = "只能是 0 或 1")
            Integer status) {
    }
}
