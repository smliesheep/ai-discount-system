package com.discount.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.discount.ai.model.entity.CouponTemplate;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 券模板 Mapper。
 *
 * <p>单表 CRUD 由 MyBatis-Plus BaseMapper 提供；复杂查询写在 resources/mapper/CouponTemplateMapper.xml。
 */
@Mapper
public interface CouponTemplateMapper extends BaseMapper<CouponTemplate> {

    /**
     * 领券时的并发安全库存扣减：把已发放数量 +1，仅当仍有剩余额度时才成功。
     *
     * <p>{@code total_count = 0} 表示不限量；条件写在 SQL 里由数据库原子判定，
     * 避免"先查后改"的竞态导致超发，返回值 1 表示抢到额度、0 表示已领完。
     */
    @Update("UPDATE coupon_template SET issued_count = issued_count + 1 WHERE id = #{id} AND deleted = 0 AND (total_count = 0 OR issued_count < total_count)")
    int increaseIssuedIfAvailable(@Param("id") Long id);
}
