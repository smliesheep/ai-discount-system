package com.discount.ai.model.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** 商品表 product */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("product")
public class Product extends BaseEntity {

    private Long categoryId;
    private String title;
    private String brand;
    /** 产地：中国/日本/法国… */
    private String origin;
    private String description;
    private String imageUrl;
    /** 划线价/原价 */
    private BigDecimal price;
    private Integer stock;
    private Integer sales;
    /** 1 上架 0 下架 */
    private Integer status;
    /** 逗号分隔标签 */
    private String tags;
    /** 规格属性 JSON 字符串 */
    private String specJson;
}
