package com.discount.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.discount.ai.model.entity.AiFileRecord;
import org.apache.ibatis.annotations.Mapper;

/**
 * 文件记录 Mapper。
 *
 * <p>单表 CRUD 由 MyBatis-Plus BaseMapper 提供；复杂查询写在 resources/mapper/AiFileRecordMapper.xml。
 */
@Mapper
public interface AiFileRecordMapper extends BaseMapper<AiFileRecord> {
}
