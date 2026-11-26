package com.discount.ai.model.query;

import lombok.Builder;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 商品查询条件：供 {@code ProductService.search} 与 {@code ProductQueryTool} 共用。
 */
@Data
@Builder
public class ProductQuery implements Serializable {

    private String keyword;
    /** 类目名，如"美妆" */
    private String categoryName;
    private Long categoryId;
    private String brand;
    /** 产地，如"中国" */
    private String origin;
    private BigDecimal minPrice;
    private BigDecimal maxPrice;
    private Boolean onlyOnSale;
    /** 取前 N 条；null 表示不分页 */
    private Integer limit;
}
