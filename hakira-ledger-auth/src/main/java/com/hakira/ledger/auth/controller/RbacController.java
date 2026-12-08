package com.hakira.ledger.auth.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.auth.service.RbacService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * RBAC 管理接口（经网关 JWT 访问）
 *
 * @author hakiraKafka
 */
@RestController
@RequestMapping("/rbac")
@RequiredArgsConstructor
public class RbacController {

    private final RbacService rbacService;

    @GetMapping("/roles")
    public Result<List<Map<String, Object>>> roles() {
        return rbacService.roles();
    }

    @PostMapping("/roles")
    public Result<Map<String, Object>> createRole(@RequestBody Map<String, Object> body) {
        return rbacService.createRole(body);
    }

    @PutMapping("/roles/{id}")
    public Result<Map<String, Object>> updateRole(@PathVariable("id") Long id,
                                                  @RequestBody Map<String, Object> body) {
        return rbacService.updateRole(id, body);
    }

    @DeleteMapping("/roles/{id}")
    public Result<Map<String, Object>> deleteRole(@PathVariable("id") Long id) {
        return rbacService.deleteRole(id);
    }

    @PutMapping("/roles/{id}/permissions")
    public Result<Map<String, Object>> setRolePermissions(@PathVariable("id") Long id,
                                                          @RequestBody Map<String, Object> body) {
        return rbacService.setRolePermissions(id, body);
    }

    @GetMapping("/permissions")
    public Result<List<Map<String, Object>>> permissions() {
        return rbacService.permissions();
    }

    @GetMapping("/users/{userId}/roles")
    public Result<List<Long>> userRoles(@PathVariable("userId") Long userId) {
        return rbacService.userRoles(userId);
    }

    @PutMapping("/users/{userId}/roles")
    public Result<Map<String, Object>> setUserRoles(@PathVariable("userId") Long userId,
                                                    @RequestBody Map<String, Object> body) {
        return rbacService.setUserRoles(userId, body);
    }

    @GetMapping("/me")
    public Result<Map<String, Object>> me(Authentication authentication) {
        return rbacService.me(authentication);
    }
}
