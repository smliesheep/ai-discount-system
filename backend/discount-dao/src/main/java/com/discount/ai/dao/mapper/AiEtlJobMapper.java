package com.discount.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.discount.ai.model.entity.AiEtlJob;
import org.apache.ibatis.annotations.Mapper;

/**
 * ETL 任务 Mapper。
 *
 * <p>单表 CRUD 由 MyBatis-Plus BaseMapper 提供；复杂查询写在 resources/mapper/AiEtlJobMapper.xml。
 */
@Mapper
public interface AiEtlJobMapper extends BaseMapper<AiEtlJob> {
}
