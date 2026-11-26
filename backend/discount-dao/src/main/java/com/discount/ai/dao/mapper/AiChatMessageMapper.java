package com.discount.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.discount.ai.model.entity.AiChatMessage;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Mapper;

/**
 * 会话消息 Mapper。
 *
 * <p>单表 CRUD 由 MyBatis-Plus BaseMapper 提供；复杂查询写在 resources/mapper/AiChatMessageMapper.xml。
 */
@Mapper
public interface AiChatMessageMapper extends BaseMapper<AiChatMessage> {

    /** 会话内消息最大序号，用于追加时生成 msg_index */
    @Select("SELECT COALESCE(MAX(msg_index), 0) FROM ai_chat_message WHERE session_id = #{sessionId}")
    Integer selectMaxMsgIndex(@Param("sessionId") Long sessionId);
}
