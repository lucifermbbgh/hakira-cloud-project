package com.hakira.ledger.quant.security;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;

/** PHASE2-18 量化规则配置写操作权限（来自网关 JWT → X-User-Roles）。 */
public final class QuantPermission {
    private QuantPermission() {}
    public static boolean has(String roles, String permission) {
        if (roles == null || roles.isBlank() || permission == null) return false;
        for (String s : roles.split(",")) if (s.trim().equals(permission)) return true;
        return false;
    }
    public static void require(String roles, String permission) {
        if (!has(roles, permission)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "无权限: 需要权限 " + permission + "（请重新登录以刷新权限）");
        }
    }
}
