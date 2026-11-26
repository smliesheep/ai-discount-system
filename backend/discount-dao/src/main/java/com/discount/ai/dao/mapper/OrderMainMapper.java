package com.discount.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.discount.ai.model.entity.OrderMain;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 订单主表 Mapper。
 *
 * <p>单表 CRUD 由 MyBatis-Plus BaseMapper 提供；复杂查询写在 resources/mapper/OrderMainMapper.xml。
 * 状态流转一律走下面的条件更新（CAS 语义），并发重复取消只会有一次成功。
 */
@Mapper
public interface OrderMainMapper extends BaseMapper<OrderMain> {

    /**
     * 条件更新订单状态：仅当当前状态等于 {@code expectStatus} 时才生效。
     *
     * @return 影响行数；0 表示状态已被并发修改，调用方应抛 ORDER_STATE_INVALID
     */
    @Update("UPDATE order_main SET status = #{newStatus}, update_time = NOW() "
            + "WHERE id = #{id} AND status = #{expectStatus} AND deleted = 0")
    int updateStatusIfMatch(@Param("id") Long id,
                            @Param("expectStatus") String expectStatus,
                            @Param("newStatus") String newStatus);
}
