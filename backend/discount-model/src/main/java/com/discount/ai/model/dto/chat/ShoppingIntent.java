package com.discount.ai.model.dto.chat;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

/**
 * 结构化意图：由 {@code IntentRouter} 用 LLM 从用户提问中抽取。
 *
 * <p>用于三件事：
 * <ol>
 *   <li>决定是否启用联网类工具（{@code needWebSearch}）；</li>
 *   <li>决定是否启用 PDF/下载类工具（{@code needDocument}）；</li>
 *   <li>为向量检索生成元信息过滤条件（类目 / 价格带 / 品牌）。</li>
 * </ol>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShoppingIntent implements Serializable {

    /** PRODUCT_RECOMMEND / PRICE_COMPARE / COUPON_RULE / ORDER_QUERY / OTHER */
    private String intent;

    private java.util.List<String> keywords;

    /** 预算上限（元） */
    private java.math.BigDecimal budgetMax;

    /** 类目名，如"美妆" */
    private String category;

    private String brand;

    /** 是否需要生成文件（PDF 等） */
    private Boolean needDocument;

    /** 是否需要联网查站外信息 */
    private Boolean needWebSearch;

    /** 兜底：解析失败时的默认意图，保证下游不为 null */
    public static ShoppingIntent fallback() {
        return ShoppingIntent.builder()
                .intent("OTHER")
                .keywords(List.of())
                .needDocument(false)
                .needWebSearch(false)
                .build();
    }
}
