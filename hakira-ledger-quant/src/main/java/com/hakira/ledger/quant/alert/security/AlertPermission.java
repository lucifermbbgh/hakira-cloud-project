package com.hakira.ledger.quant.alert.security;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.alert.support.AlertStatus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-03 B1 实时告警权限（来自网关 JWT → X-User-Roles）；allowedActions 后端唯一判定。 */
public final class AlertPermission {
    private AlertPermission() {}

    public static final String ALERT_VIEW = "ALERT_VIEW";
    public static final String ALERT_DISPOSE = "ALERT_DISPOSE";
    public static final String ALERT_CLOSE_REVIEW = "ALERT_CLOSE_REVIEW";
    public static final String RISK_OVERRIDE = "RISK_OVERRIDE";

    public static final List<String> ACTION_NAMES = List.of("ACKNOWLEDGE", "CLAIM", "ASSIGN", "START", "COMMENT",
            "ESCALATE", "REQUEST_RECHECK", "REQUEST_CLOSE", "REVIEW_CLOSE", "WITHDRAW_CLOSE_REQUEST",
            "SUPPRESS", "REVOKE_SUPPRESSION");

    public static boolean has(String roles, String permission) {
        if (roles == null || roles.isBlank() || permission == null) return false;
        for (String s : roles.split(",")) if (s.trim().equals(permission)) return true;
        return false;
    }

    public static void require(String roles, String permission) {
        if (!has(roles, permission)) {
            throw new BizException(BizErrorCode.BIZ_ERROR,
                    "无权限: 需要权限 " + permission + "（请重新登录以刷新权限）");
        }
    }

    public static Map<String, Object> permissions(String roles) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("alertView", has(roles, ALERT_VIEW));
        m.put("alertDispose", has(roles, ALERT_DISPOSE));
        m.put("alertCloseReview", has(roles, ALERT_CLOSE_REVIEW));
        m.put("riskOverride", has(roles, RISK_OVERRIDE));
        return m;
    }

    /** §5.7 allowedActions：完整 {action, allowed, reason} 列表（详情用）。 */
    public static List<Map<String, Object>> allowedActions(String status, String owner, String operator,
            String pendingReviewBy, String roles, String severity, boolean hasActiveSuppression) {
        boolean dispose = has(roles, ALERT_DISPOSE);
        boolean closeReview = has(roles, ALERT_CLOSE_REVIEW);
        boolean override = has(roles, RISK_OVERRIDE);
        boolean terminal = AlertStatus.isTerminal(status);
        boolean pending = "PENDING_REVIEW".equals(status);
        boolean highRisk = AlertStatus.isHighRisk(severity);
        List<Map<String, Object>> out = new ArrayList<>();
        for (String action : ACTION_NAMES) {
            String reason = null;
            switch (action) {
                case "ACKNOWLEDGE" -> {
                    if (!dispose) reason = "需要权限 ALERT_DISPOSE";
                    else if (terminal) reason = "当前状态不允许";
                }
                case "CLAIM" -> {
                    if (!dispose) reason = "需要权限 ALERT_DISPOSE";
                    else if (terminal || pending) reason = "当前状态不允许";
                    else if (owner != null && !owner.equals(operator)) reason = "当前负责人为 " + owner + "，请使用 ASSIGN";
                }
                case "ASSIGN" -> {
                    if (!dispose) reason = "需要权限 ALERT_DISPOSE";
                    else if (terminal || pending) reason = "当前状态不允许";
                }
                case "START" -> {
                    if (!dispose) reason = "需要权限 ALERT_DISPOSE";
                    else if (!"OPEN".equals(status) && !"ACKNOWLEDGED".equals(status)) reason = "当前状态不允许";
                }
                case "COMMENT" -> { if (!dispose) reason = "需要权限 ALERT_DISPOSE"; }
                case "ESCALATE", "REQUEST_RECHECK" -> {
                    if (!dispose) reason = "需要权限 ALERT_DISPOSE";
                    else if (terminal) reason = "当前状态不允许";
                }
                case "REQUEST_CLOSE" -> {
                    if (!dispose) reason = "需要权限 ALERT_DISPOSE";
                    else if (!("OPEN".equals(status) || "ACKNOWLEDGED".equals(status) || "IN_PROGRESS".equals(status)))
                        reason = "当前状态不允许";
                }
                case "REVIEW_CLOSE" -> {
                    if (!closeReview) reason = "需要权限 ALERT_CLOSE_REVIEW";
                    else if (!pending) reason = "当前状态不允许";
                    else if (operator == null) reason = "缺少 X-User-Name";
                    else if (operator.equals(pendingReviewBy)) reason = "复核人不能是申请人";
                }
                case "WITHDRAW_CLOSE_REQUEST" -> {
                    if (!dispose) reason = "需要权限 ALERT_DISPOSE";
                    else if (!pending) reason = "当前状态不允许";
                }
                case "SUPPRESS" -> {
                    if (!dispose) reason = "需要权限 ALERT_DISPOSE";
                    else if (highRisk && !override) reason = "需要权限 RISK_OVERRIDE";
                }
                case "REVOKE_SUPPRESSION" -> {
                    if (!dispose) reason = "需要权限 ALERT_DISPOSE";
                    else if (highRisk && !override) reason = "需要权限 RISK_OVERRIDE";
                    else if (!hasActiveSuppression) reason = "无活跃抑制";
                }
                default -> reason = "未知动作";
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("action", action);
            item.put("allowed", reason == null);
            item.put("reason", reason);
            out.add(item);
        }
        return out;
    }

    /** 列表用：仅 allowed=true 的动作名（顺序同 §5.7）。 */
    public static List<String> allowedActionNames(String status, String owner, String operator,
            String pendingReviewBy, String roles, String severity, boolean hasActiveSuppression) {
        List<String> names = new ArrayList<>();
        for (Map<String, Object> a : allowedActions(status, owner, operator, pendingReviewBy, roles, severity,
                hasActiveSuppression)) {
            if (Boolean.TRUE.equals(a.get("allowed"))) names.add(String.valueOf(a.get("action")));
        }
        return names;
    }
}
