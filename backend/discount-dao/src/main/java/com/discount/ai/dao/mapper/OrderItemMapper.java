package com.discount.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.discount.ai.model.entity.OrderItem;
import org.apache.ibatis.annotations.Mapper;

/**
 * 订单明细 Mapper。
 *
 * <p>单表 CRUD 由 MyBatis-Plus BaseMapper 提供；复杂查询写在 resources/mapper/OrderItemMapper.xml。
 */
@Mapper
public interface OrderItemMapper extends BaseMapper<OrderItem> {
}
