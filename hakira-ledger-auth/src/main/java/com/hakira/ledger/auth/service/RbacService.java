package com.hakira.ledger.auth.service;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.auth.mapper.RbacMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * RBAC 服务：角色、权限、用户角色
 *
 * @author hakiraKafka
 */
@Service
@RequiredArgsConstructor
public class RbacService {

    private final RbacMapper rbacMapper;

    public Result<List<Map<String, Object>>> roles() {
        return Result.returnSuccess(rbacMapper.listRoles());
    }

    public Result<Map<String, Object>> createRole(Map<String, Object> body) {
        String roleCode = str(body, "roleCode");
        String roleName = str(body, "roleName");
        if (roleCode == null || roleName == null) {
            return Result.returnFail("1000", "roleCode/roleName 不能为空");
        }
        rbacMapper.insertRole(roleCode, roleName, intVal(body, "status", 1), str(body, "remark"));
        return Result.returnSuccess(Map.of("roleCode", roleCode));
    }

    public Result<Map<String, Object>> updateRole(Long id, Map<String, Object> body) {
        rbacMapper.updateRole(id, str(body, "roleName"), intVal(body, "status", 1), str(body, "remark"));
        return Result.returnSuccess(Map.of("id", id));
    }

    public Result<Map<String, Object>> deleteRole(Long id) {
        if (rbacMapper.countUsersByRole(id) > 0) {
            return Result.returnFail("1001", "角色下仍有用户，不能删除");
        }
        rbacMapper.deleteRole(id);
        return Result.returnSuccess(Map.of("id", id));
    }

    @Transactional
    public Result<Map<String, Object>> setRolePermissions(Long roleId, Map<String, Object> body) {
        rbacMapper.clearRolePermissions(roleId);
        List<?> ids = body.get("permissionIds") instanceof List ? (List<?>) body.get("permissionIds") : List.of();
        for (Object id : ids) {
            rbacMapper.insertRolePermission(roleId, ((Number) id).longValue());
        }
        return Result.returnSuccess(Map.of("roleId", roleId, "count", ids.size()));
    }

    public Result<List<Map<String, Object>>> permissions() {
        return Result.returnSuccess(rbacMapper.listPermissions());
    }

    public Result<List<Long>> userRoles(Long userId) {
        return Result.returnSuccess(rbacMapper.selectRoleIdsByUserId(userId));
    }

    @Transactional
    public Result<Map<String, Object>> setUserRoles(Long userId, Map<String, Object> body) {
        rbacMapper.clearUserRoles(userId);
        List<?> ids = body.get("roleIds") instanceof List ? (List<?>) body.get("roleIds") : List.of();
        for (Object id : ids) {
            rbacMapper.insertUserRole(userId, ((Number) id).longValue());
        }
        return Result.returnSuccess(Map.of("userId", userId, "count", ids.size()));
    }

    public Result<Map<String, Object>> me(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return Result.returnFail("401", "未登录");
        }
        String username = authentication.getName();
        Long userId = rbacMapper.selectUserIdByUsername(username);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("userId", userId);
        data.put("username", username);
        data.put("roles", userId == null ? List.of() : rbacMapper.selectRoleCodesByUserId(userId));
        data.put("permissions", userId == null ? List.of() : rbacMapper.selectPermCodesByUserId(userId));
        return Result.returnSuccess(data);
    }

    private String str(Map<String, Object> body, String key) {
        Object v = body.get(key);
        return v == null ? null : String.valueOf(v);
    }

    private int intVal(Map<String, Object> body, String key, int defaultValue) {
        Object v = body.get(key);
        return v instanceof Number ? ((Number) v).intValue() : defaultValue;
    }
}
