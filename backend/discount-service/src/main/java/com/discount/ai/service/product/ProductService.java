package com.discount.ai.service.product;

import com.discount.ai.common.result.PageResult;
import com.discount.ai.model.dto.product.ProductBrief;
import com.discount.ai.model.entity.Product;
import com.discount.ai.model.entity.ProductCategory;
import com.discount.ai.model.query.ProductQuery;

import java.util.List;

/**
 * 商品服务。
 */
public interface ProductService {

    /** 按条件搜索（供商品列表页与 ProductQueryTool 共用） */
    List<ProductBrief> search(ProductQuery query);

    /** 分页查询（管理端/列表页） */
    PageResult<ProductBrief> page(ProductQuery query, long pageNum, long pageSize);

    /** 商品详情（不含可用优惠计算，优惠预览由 CouponService 提供） */
    Product getByIdOrThrow(Long id);

    /** 类目树（两级） */
    List<ProductCategory> listCategories();

    /** 按类目名解析 id，用于元信息过滤与意图条件转换 */
    Long findCategoryIdByName(String name);

    Long create(Product product);

    void update(Product product);

    void delete(Long id);
}
