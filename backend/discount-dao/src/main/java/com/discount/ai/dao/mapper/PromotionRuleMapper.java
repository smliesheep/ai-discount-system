package com.discount.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.discount.ai.model.entity.PromotionRule;
import org.apache.ibatis.annotations.Mapper;

/**
 * 优惠规则 Mapper。
 *
 * <p>单表 CRUD 由 MyBatis-Plus BaseMapper 提供；复杂查询写在 resources/mapper/PromotionRuleMapper.xml。
 */
@Mapper
public interface PromotionRuleMapper extends BaseMapper<PromotionRule> {
}
