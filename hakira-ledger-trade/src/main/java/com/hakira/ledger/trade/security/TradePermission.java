package com.hakira.ledger.trade.security;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;

/** PHASE2-14 交易操作 RBAC：从网关注入的 X-User-Roles 中检查权限码（来自 JWT roles 声明）。 */
public final class TradePermission {

    private TradePermission() {
    }

    public static boolean has(String rolesHeader, String permission) {
        if (rolesHeader == null || rolesHeader.isBlank() || permission == null) {
            return false;
        }
        for (String s : rolesHeader.split(",")) {
            if (s.trim().equals(permission)) {
                return true;
            }
        }
        return false;
    }

    public static void require(String rolesHeader, String permission) {
        if (!has(rolesHeader, permission)) {
            throw new BizException(BizErrorCode.BIZ_ERROR,
                    "无权限: 需要权限 " + permission + "（请重新登录以刷新权限；权限由角色分配）");
        }
    }
}
