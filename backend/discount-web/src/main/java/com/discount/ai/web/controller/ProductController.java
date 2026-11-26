package com.discount.ai.web.controller;

import com.discount.ai.common.result.PageResult;
import com.discount.ai.common.result.Result;
import com.discount.ai.model.dto.product.ProductBrief;
import com.discount.ai.model.entity.Product;
import com.discount.ai.model.entity.ProductCategory;
import com.discount.ai.model.query.ProductQuery;
import com.discount.ai.service.product.ProductService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

/**
 * 商品与类目接口（公开浏览，见 SaTokenConfig 放行清单）。
 *
 * <p>路径刻意保持扁平（{@code /api/product/**}、{@code /api/category/**}），
 * 与设计文档第 8.2 章的接口表一致。
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class ProductController {

    private final ProductService productService;

    /** 类目树（两级，Service 内部已组装 children） */
    @GetMapping("/api/category/tree")
    public Result<List<ProductCategory>> categoryTree() {
        return Result.ok(productService.listCategories());
    }

    /**
     * 商品分页列表。
     *
     * @param sort 排序偏好。{@code ProductQuery} 未定义排序字段——排序由
     *             {@code ProductServiceImpl} 固定为「销量升序 + 价格升序」以保证
     *             AI 工具与页面结果一致；此处接收该参数仅为兼容前端，
     *             取值不合法时忽略并记 debug 日志，不报错。
     */
    @GetMapping("/api/product/list")
    public Result<PageResult<ProductBrief>> list(
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String brand,
            @RequestParam(required = false) BigDecimal minPrice,
            @RequestParam(required = false) BigDecimal maxPrice,
            @RequestParam(required = false) String origin,
            @RequestParam(required = false) String sort) {

        if (sort != null && !sort.isBlank()) {
            log.debug("商品列表忽略前端排序参数 sort={}（排序由服务层固定）", sort);
        }
        long safePageNum = Math.max(pageNum, 1L);
        long safePageSize = Math.min(Math.max(pageSize, 1L), 100L);

        ProductQuery query = ProductQuery.builder()
                .keyword(trimToNull(keyword))
                .categoryId(categoryId)
                .brand(trimToNull(brand))
                .minPrice(minPrice)
                .maxPrice(maxPrice)
                .origin(trimToNull(origin))
                .onlyOnSale(Boolean.TRUE)
                .build();
        return Result.ok(productService.page(query, safePageNum, safePageSize));
    }

    /** 商品详情；不存在抛 BizException.notFound() → A0404 / HTTP 404 */
    @GetMapping("/api/product/{id}")
    public Result<Product> detail(@PathVariable Long id) {
        return Result.ok(productService.getByIdOrThrow(id));
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
