package com.hakira.ledger.auth.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

/**
 * RBAC（角色/权限/用户角色）Mapper
 *
 * @author hakiraKafka
 */
@Mapper
public interface RbacMapper {

    @Select("SELECT r.id, r.role_code AS roleCode, r.role_name AS roleName, r.status, r.remark, " +
            "r.create_time AS createTime, " +
            "(SELECT GROUP_CONCAT(rp.permission_id) FROM sys_role_permission rp WHERE rp.role_id = r.id) AS permissionIds, " +
            "(SELECT COUNT(*) FROM sys_user_role ur WHERE ur.role_id = r.id) AS userCount " +
            "FROM sys_role r ORDER BY r.id")
    List<Map<String, Object>> listRoles();

    @Select("SELECT id, perm_code AS permCode, perm_name AS permName, perm_type AS permType, " +
            "parent_code AS parentCode, path, sort, status FROM sys_permission ORDER BY sort, id")
    List<Map<String, Object>> listPermissions();

    @Insert("INSERT INTO sys_role(role_code, role_name, status, remark) " +
            "VALUES(#{roleCode}, #{roleName}, #{status}, #{remark})")
    int insertRole(@Param("roleCode") String roleCode, @Param("roleName") String roleName,
                   @Param("status") int status, @Param("remark") String remark);

    @Update("UPDATE sys_role SET role_name = #{roleName}, status = #{status}, remark = #{remark} " +
            "WHERE id = #{id}")
    int updateRole(@Param("id") Long id, @Param("roleName") String roleName,
                   @Param("status") int status, @Param("remark") String remark);

    @Delete("DELETE FROM sys_role WHERE id = #{id}")
    int deleteRole(@Param("id") Long id);

    @Select("SELECT COUNT(*) FROM sys_user_role WHERE role_id = #{roleId}")
    int countUsersByRole(@Param("roleId") Long roleId);

    @Delete("DELETE FROM sys_role_permission WHERE role_id = #{roleId}")
    int clearRolePermissions(@Param("roleId") Long roleId);

    @Insert("INSERT INTO sys_role_permission(role_id, permission_id) VALUES(#{roleId}, #{permissionId})")
    int insertRolePermission(@Param("roleId") Long roleId, @Param("permissionId") Long permissionId);

    @Select("SELECT role_id FROM sys_user_role WHERE user_id = #{userId}")
    List<Long> selectRoleIdsByUserId(@Param("userId") Long userId);

    @Delete("DELETE FROM sys_user_role WHERE user_id = #{userId}")
    int clearUserRoles(@Param("userId") Long userId);

    @Insert("INSERT INTO sys_user_role(user_id, role_id) VALUES(#{userId}, #{roleId})")
    int insertUserRole(@Param("userId") Long userId, @Param("roleId") Long roleId);

    @Select("SELECT r.role_code FROM sys_role r JOIN sys_user_role ur ON ur.role_id = r.id " +
            "WHERE ur.user_id = #{userId} AND r.status = 1")
    List<String> selectRoleCodesByUserId(@Param("userId") Long userId);

    @Select("SELECT DISTINCT p.perm_code FROM sys_permission p " +
            "JOIN sys_role_permission rp ON rp.permission_id = p.id " +
            "JOIN sys_user_role ur ON ur.role_id = rp.role_id " +
            "WHERE ur.user_id = #{userId} AND p.status = 1")
    List<String> selectPermCodesByUserId(@Param("userId") Long userId);

    @Select("SELECT id FROM hakira_user WHERE username = #{username}")
    Long selectUserIdByUsername(@Param("username") String username);
}
