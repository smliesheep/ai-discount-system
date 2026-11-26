package com.discount.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.discount.ai.model.entity.SysUser;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户 Mapper。
 *
 * <p>单表 CRUD 由 MyBatis-Plus BaseMapper 提供；复杂查询写在 resources/mapper/SysUserMapper.xml。
 */
@Mapper
public interface SysUserMapper extends BaseMapper<SysUser> {

    /** 查询角色拥有的权限码（AOP 权限校验数据源） */
    @Select("SELECT perm_code FROM sys_permission WHERE role_code = #{roleCode}")
    java.util.List<String> selectPermCodesByRole(@Param("roleCode") String roleCode);
}
