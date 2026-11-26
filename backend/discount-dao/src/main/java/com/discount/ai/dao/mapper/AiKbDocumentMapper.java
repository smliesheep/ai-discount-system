package com.discount.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.discount.ai.model.entity.AiKbDocument;
import org.apache.ibatis.annotations.Mapper;

/**
 * 知识库文档 Mapper。
 *
 * <p>单表 CRUD 由 MyBatis-Plus BaseMapper 提供；复杂查询写在 resources/mapper/AiKbDocumentMapper.xml。
 */
@Mapper
public interface AiKbDocumentMapper extends BaseMapper<AiKbDocument> {
}
