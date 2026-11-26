package com.discount.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.discount.ai.model.entity.UserCoupon;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 用户券 Mapper。
 *
 * <p>单表 CRUD 由 MyBatis-Plus BaseMapper 提供；复杂查询写在 resources/mapper/UserCouponMapper.xml。
 * 券的状态流转（核销/退回）走下面的条件更新，保证幂等。
 */
@Mapper
public interface UserCouponMapper extends BaseMapper<UserCoupon> {

    /**
     * 订单取消时把该订单已核销的券退回为"未使用"。
     *
     * <p>只影响 {@code status = 1（已使用）} 且属于该订单的记录，因此重复调用不会误伤已过期券。
     *
     * @return 退回条数
     */
    @Update("UPDATE user_coupon SET status = 0, used_at = NULL, order_id = NULL, update_time = NOW() "
            + "WHERE order_id = #{orderId} AND status = 1 AND deleted = 0")
    int restoreByOrderId(@Param("orderId") Long orderId);
}
