package com.discount.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.discount.ai.model.entity.ProductCategory;
import org.apache.ibatis.annotations.Mapper;

/**
 * 商品类目 Mapper。
 *
 * <p>单表 CRUD 由 MyBatis-Plus BaseMapper 提供；复杂查询写在 resources/mapper/ProductCategoryMapper.xml。
 */
@Mapper
public interface ProductCategoryMapper extends BaseMapper<ProductCategory> {
}
