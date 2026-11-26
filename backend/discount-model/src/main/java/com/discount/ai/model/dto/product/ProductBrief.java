package com.discount.ai.model.dto.product;

import lombok.Builder;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 商品简要信息：供 AI 工具返回给模型（字段精简，降低 token 消耗）。
 */
@Data
@Builder
public class ProductBrief implements Serializable {

    private Long id;
    private String title;
    private String brand;
    private String origin;
    private BigDecimal price;
    private Integer stock;
    private String tags;
    private Long categoryId;

    /** 人类可读单行描述，便于模型直接引用 */
    public String toLine() {
        return "【%d】%s｜品牌:%s｜产地:%s｜原价:%s元｜库存:%d".formatted(
                id, title,
                brand == null ? "未标注" : brand,
                origin == null ? "未标注" : origin,
                price == null ? "-" : price.toPlainString(),
                stock == null ? 0 : stock);
    }
}
