package com.discount.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.discount.ai.model.entity.SysPermission;
import org.apache.ibatis.annotations.Mapper;

/**
 * 角色权限 Mapper。
 *
 * <p>单表 CRUD 由 MyBatis-Plus BaseMapper 提供；复杂查询写在 resources/mapper/SysPermissionMapper.xml。
 */
@Mapper
public interface SysPermissionMapper extends BaseMapper<SysPermission> {
}
