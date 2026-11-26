package com.discount.ai.service.product.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.discount.ai.common.exception.BizException;
import com.discount.ai.common.result.PageResult;
import com.discount.ai.common.result.ResultCode;
import com.discount.ai.dao.mapper.ProductCategoryMapper;
import com.discount.ai.dao.mapper.ProductMapper;
import com.discount.ai.dao.util.PageUtils;
import com.discount.ai.model.dto.product.ProductBrief;
import com.discount.ai.model.entity.Product;
import com.discount.ai.model.entity.ProductCategory;
import com.discount.ai.model.query.ProductQuery;
import com.discount.ai.service.product.ProductService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 商品服务实现。
 *
 * <p><b>职责</b>：商品列表检索（供商品列表页与 {@code ProductQueryTool} 共用）、分页查询、
 * 详情读取、类目树与类目名解析、商品增删改。
 *
 * <p>查询条件全部使用 {@link LambdaQueryWrapper} 组合，不写 XML；
 * 排序固定为 {@code sales desc, price asc}（爆款优先、同销量价低者优先）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductServiceImpl implements ProductService {

    /** 上架状态 */
    private static final int STATUS_ON_SALE = 1;

    /** 搜索结果的兜底条数，避免模型侧传入空 limit 时拉全表 */
    private static final int DEFAULT_LIMIT = 20;

    /** 单次搜索允许的最大条数 */
    private static final int MAX_LIMIT = 100;

    private final ProductMapper productMapper;
    private final ProductCategoryMapper productCategoryMapper;

    @Override
    public List<ProductBrief> search(ProductQuery query) {
        LambdaQueryWrapper<Product> wrapper = buildWrapper(query);
        // limit 走 LIMIT n，与分页互斥；未指定时用兜底条数防止全表返回
        int limit = (query == null || query.getLimit() == null) ? DEFAULT_LIMIT : query.getLimit();
        limit = Math.min(Math.max(limit, 1), MAX_LIMIT);
        wrapper.last("LIMIT " + limit);
        List<Product> products = productMapper.selectList(wrapper);
        log.debug("商品搜索完成 limit={} hits={}", limit, products.size());
        return products.stream().map(ProductServiceImpl::toBrief).toList();
    }

    @Override
    public PageResult<ProductBrief> page(ProductQuery query, long pageNum, long pageSize) {
        long safePageNum = Math.max(pageNum, 1L);
        long safePageSize = Math.min(Math.max(pageSize, 1L), MAX_LIMIT);
        Page<Product> page = new Page<>(safePageNum, safePageSize);
        Page<Product> result = productMapper.selectPage(page, buildWrapper(query));
        log.debug("商品分页完成 pageNum={} pageSize={} total={}", safePageNum, safePageSize, result.getTotal());
        return PageUtils.toResult(result, ProductServiceImpl::toBrief);
    }

    @Override
    public Product getByIdOrThrow(Long id) {
        if (id == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "商品 id 不能为空");
        }
        Product product = productMapper.selectById(id);
        if (product == null) {
            throw BizException.notFound();
        }
        return product;
    }

    @Override
    public List<ProductCategory> listCategories() {
        return productCategoryMapper.selectList(new LambdaQueryWrapper<ProductCategory>()
                .orderByAsc(ProductCategory::getParentId)
                .orderByAsc(ProductCategory::getSortNo)
                .orderByAsc(ProductCategory::getId));
    }

    @Override
    public Long findCategoryIdByName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        // 类目名可能重复（不同父节点下同名），取排序最靠前的一条
        List<ProductCategory> matched = productCategoryMapper.selectList(
                new LambdaQueryWrapper<ProductCategory>()
                        .eq(ProductCategory::getName, name.trim())
                        .orderByAsc(ProductCategory::getSortNo)
                        .orderByAsc(ProductCategory::getId)
                        .last("LIMIT 1"));
        return matched.isEmpty() ? null : matched.get(0).getId();
    }

    @Override
    public Long create(Product product) {
        if (product == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "商品不能为空");
        }
        if (product.getTitle() == null || product.getTitle().isBlank()) {
            throw new BizException(ResultCode.PARAM_INVALID, "商品标题不能为空");
        }
        if (product.getPrice() == null || product.getPrice().signum() < 0) {
            throw new BizException(ResultCode.PARAM_INVALID, "商品价格不合法");
        }
        product.setId(null);
        if (product.getStock() == null) {
            product.setStock(0);
        }
        if (product.getSales() == null) {
            product.setSales(0);
        }
        if (product.getStatus() == null) {
            product.setStatus(STATUS_ON_SALE);
        }
        productMapper.insert(product);
        log.info("新增商品 id={} title={}", product.getId(), product.getTitle());
        return product.getId();
    }

    @Override
    public void update(Product product) {
        if (product == null || product.getId() == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "商品 id 不能为空");
        }
        // 先确认存在（同时触发 NOT_FOUND），避免更新影响 0 行却静默成功
        getByIdOrThrow(product.getId());
        productMapper.updateById(product);
        log.info("更新商品 id={}", product.getId());
    }

    @Override
    public void delete(Long id) {
        if (id == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "商品 id 不能为空");
        }
        getByIdOrThrow(id);
        productMapper.deleteById(id);
        log.info("删除商品 id={}", id);
    }

    // ------------------------------------------------------------------
    // 内部工具
    // ------------------------------------------------------------------

    /** 组合搜索条件：关键字 / 类目 / 品牌 / 产地 / 价格区间 / 仅在售 */
    private LambdaQueryWrapper<Product> buildWrapper(ProductQuery query) {
        LambdaQueryWrapper<Product> wrapper = new LambdaQueryWrapper<>();
        if (query == null) {
            return wrapper.orderByDesc(Product::getSales).orderByAsc(Product::getPrice);
        }
        // 关键字：title / description / tags 任一命中（外层 AND 分组，避免与其他条件串成 OR）
        String keyword = trimToNull(query.getKeyword());
        if (keyword != null) {
            String like = "%" + escapeLike(keyword) + "%";
            wrapper.and(w -> w.like(Product::getTitle, like)
                    .or().like(Product::getDescription, like)
                    .or().like(Product::getTags, like));
        }
        // 类目：显式 id 优先，其次按类目名解析
        Long categoryId = query.getCategoryId();
        if (categoryId == null) {
            categoryId = findCategoryIdByName(query.getCategoryName());
        }
        wrapper.eq(categoryId != null, Product::getCategoryId, categoryId);
        wrapper.eq(trimToNull(query.getBrand()) != null, Product::getBrand, trimToNull(query.getBrand()));
        wrapper.eq(trimToNull(query.getOrigin()) != null, Product::getOrigin, trimToNull(query.getOrigin()));
        wrapper.ge(query.getMinPrice() != null, Product::getPrice, query.getMinPrice());
        wrapper.le(query.getMaxPrice() != null, Product::getPrice, query.getMaxPrice());
        if (Boolean.TRUE.equals(query.getOnlyOnSale())) {
            wrapper.eq(Product::getStatus, STATUS_ON_SALE);
        }
        return wrapper.orderByDesc(Product::getSales).orderByAsc(Product::getPrice);
    }

    /** 实体 → 精简视图（降低返回给模型的 token 消耗） */
    private static ProductBrief toBrief(Product p) {
        return ProductBrief.builder()
                .id(p.getId())
                .title(p.getTitle())
                .brand(p.getBrand())
                .origin(p.getOrigin())
                .price(p.getPrice())
                .stock(p.getStock())
                .tags(p.getTags())
                .categoryId(p.getCategoryId())
                .build();
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    /** 转义 LIKE 通配符，避免用户输入 % 造成全表扫描 */
    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
