package com.discount.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.discount.ai.model.entity.AiTokenUsage;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Mapper;

/**
 * token 用量 Mapper。
 *
 * <p>单表 CRUD 由 MyBatis-Plus BaseMapper 提供；复杂查询写在 resources/mapper/AiTokenUsageMapper.xml。
 */
@Mapper
public interface AiTokenUsageMapper extends BaseMapper<AiTokenUsage> {

    /** 某用户某日累计 token（配额校验用） */
    @Select("SELECT COALESCE(SUM(total_tokens), 0) FROM ai_token_usage WHERE user_id = #{userId} AND usage_date = #{usageDate}")
    Long sumTokensByUserAndDate(@Param("userId") Long userId, @Param("usageDate") java.time.LocalDate usageDate);
}
