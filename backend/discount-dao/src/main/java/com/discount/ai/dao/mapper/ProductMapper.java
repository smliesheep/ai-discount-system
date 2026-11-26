package com.discount.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.discount.ai.model.entity.Product;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 商品 Mapper。
 *
 * <p>单表 CRUD 由 MyBatis-Plus BaseMapper 提供；复杂查询写在 resources/mapper/ProductMapper.xml。
 * 库存增减用下面的乐观写法（{@code stock >= ?} 作为条件），避免"先查后改"的并发超卖。
 */
@Mapper
public interface ProductMapper extends BaseMapper<Product> {

    /**
     * 扣减库存（防超卖）：仅当剩余库存足够时才更新。
     *
     * @return 影响行数；0 表示库存不足或商品不存在，调用方必须视为失败
     */
    @Update("UPDATE product SET stock = stock - #{quantity}, update_time = NOW() "
            + "WHERE id = #{productId} AND stock >= #{quantity} AND deleted = 0")
    int deductStock(@Param("productId") Long productId, @Param("quantity") Integer quantity);

    /** 取消订单时回滚库存 */
    @Update("UPDATE product SET stock = stock + #{quantity}, update_time = NOW() "
            + "WHERE id = #{productId} AND deleted = 0")
    int restoreStock(@Param("productId") Long productId, @Param("quantity") Integer quantity);
}
