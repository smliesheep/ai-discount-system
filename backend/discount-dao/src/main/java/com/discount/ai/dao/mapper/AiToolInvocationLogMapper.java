package com.discount.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.discount.ai.model.entity.AiToolInvocationLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 工具调用日志 Mapper。
 *
 * <p>单表 CRUD 由 MyBatis-Plus BaseMapper 提供；复杂查询写在 resources/mapper/AiToolInvocationLogMapper.xml。
 */
@Mapper
public interface AiToolInvocationLogMapper extends BaseMapper<AiToolInvocationLog> {
}
