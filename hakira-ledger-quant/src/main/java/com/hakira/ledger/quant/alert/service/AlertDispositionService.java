package com.hakira.ledger.quant.alert.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.alert.dto.DispositionRequest;
import com.hakira.ledger.quant.alert.mapper.AlertDispositionMapper;
import com.hakira.ledger.quant.alert.mapper.AlertMapper;
import com.hakira.ledger.quant.alert.security.AlertPermission;
import com.hakira.ledger.quant.alert.support.AlertIds;
import com.hakira.ledger.quant.alert.support.AlertJson;
import com.hakira.ledger.quant.alert.support.AlertRows;
import com.hakira.ledger.quant.alert.support.AlertStatus;
import com.hakira.ledger.quant.alert.support.AlertTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** PHASE3-03 B1 告警处置：状态机 / 第二人复核 / 覆盖风控 / 抑制 / 幂等 / audit_log 镜像 / outbox。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AlertDispositionService {

    private static final Set<String> ACTIONS = Set.of("ACKNOWLEDGE", "CLAIM", "ASSIGN", "START", "COMMENT",
            "ESCALATE", "REQUEST_RECHECK", "REQUEST_CLOSE", "REVIEW_CLOSE", "WITHDRAW_CLOSE_REQUEST",
            "SUPPRESS", "REVOKE_SUPPRESSION");
    private static final Set<String> OPEN_FOR_CLOSE = Set.of("OPEN", "ACKNOWLEDGED", "IN_PROGRESS");

    private final AlertMapper alertMapper;
    private final AlertDispositionMapper dispositionMapper;
    private final ObjectMapper objectMapper;

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> dispose(String alertId, DispositionRequest req, String operatorRaw, String roles) {
        LocalDateTime now = AlertTime.now();
        String operator = AlertRows.trimToNull(operatorRaw);
        if (operator == null) throw new BizException(BizErrorCode.BIZ_ERROR, "缺少 X-User-Name");
        if (operator.length() > 64) throw new BizException(BizErrorCode.BIZ_ERROR, "X-User-Name 长度不能超过 64");
        if (req == null) throw new BizException(BizErrorCode.BIZ_ERROR, "请求体不能为空");
        String action = AlertRows.trimToNull(req.getAction());
        if (action == null) throw new BizException(BizErrorCode.BIZ_ERROR, "action 不能为空");
        action = action.toUpperCase(Locale.ROOT);
        if (!ACTIONS.contains(action)) throw new BizException(BizErrorCode.BIZ_ERROR, "不支持的动作: " + action);
        if (alertId != null && alertId.startsWith("LEGACY_")) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "该告警来自旧表（只读），不通过本接口处置");
        }
        if ("REVIEW_CLOSE".equals(action)) AlertPermission.require(roles, AlertPermission.ALERT_CLOSE_REVIEW);
        else AlertPermission.require(roles, AlertPermission.ALERT_DISPOSE);
        String requestId = AlertRows.trimToNull(req.getRequestId());
        if (requestId == null) throw new BizException(BizErrorCode.BIZ_ERROR, "requestId 不能为空");
        if (requestId.length() > 64) throw new BizException(BizErrorCode.BIZ_ERROR, "requestId 长度不能超过 64");

        Map<String, Object> rawAlert = alertMapper.selectAlertForUpdate(alertId);
        if (rawAlert == null) throw new BizException(BizErrorCode.BIZ_ERROR, "告警不存在: " + alertId);
        Map<String, Object> alert = AlertRows.normalize(rawAlert);
        Map<String, Object> existingRaw = dispositionMapper.selectByRequestId(alertId, requestId);
        if (existingRaw != null) {
            Map<String, Object> existing = AlertRows.normalize(existingRaw);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("alertId", alertId);
            data.put("status", alert.get("status"));
            data.put("disposition", RealtimeAlertService.dispositionView(existing));
            data.put("idempotent", true);
            return data;
        }

        String from = str(alert.get("status"));
        String severity = str(alert.get("severity"));
        String note = AlertRows.trimToNull(req.getNote());
        String reason = AlertRows.trimToNull(req.getReason());
        String basis = AlertRows.trimToNull(req.getBasis());
        String ownerReq = AlertRows.trimToNull(req.getOwner());
        String closeResult = upper(AlertRows.trimToNull(req.getCloseResult()));
        String duplicateOf = AlertRows.trimToNull(req.getDuplicateOfAlertId());
        String suppressionId = AlertRows.trimToNull(req.getSuppressionId());
        String reviewDecision = upper(AlertRows.trimToNull(req.getReviewDecision()));
        String reviewNote = AlertRows.trimToNull(req.getReviewNote());
        boolean highRisk = AlertStatus.isHighRisk(severity);

        switch (action) {
            case "ACKNOWLEDGE" -> {
                if (!Set.of("OPEN", "ACKNOWLEDGED", "IN_PROGRESS", "PENDING_REVIEW").contains(from)) invalid(from, action);
                if ("OPEN".equals(from)) { alert.put("status", "ACKNOWLEDGED"); alert.put("statusChangedAt", now); }
                if (note != null && note.length() > 1000) throw new BizException(BizErrorCode.BIZ_ERROR, "note 长度不能超过 1000");
                Map<String, Object> d = newDisposition(action, from, alertId, operator, roles, requestId, now);
                d.put("note", note);
                return finish(alert, d, action, operator, "ALERT.ACKED", "ALERT_ACKNOWLEDGE", now);
            }
            case "CLAIM" -> {
                if (!OPEN_FOR_CLOSE.contains(from)) invalid(from, action);
                String owner = str(alert.get("owner"));
                if (owner != null && !owner.equals(operator)) {
                    throw new BizException(BizErrorCode.BIZ_ERROR, "告警已分配给 " + owner + "，请使用 ASSIGN");
                }
                alert.put("owner", operator);
                Map<String, Object> d = newDisposition(action, from, alertId, operator, roles, requestId, now);
                d.put("toOwner", operator);
                return finish(alert, d, action, operator, "ALERT.DISPOSITIONED", "ALERT_CLAIM", now);
            }
            case "ASSIGN" -> {
                if (!OPEN_FOR_CLOSE.contains(from)) invalid(from, action);
                if (ownerReq == null) throw new BizException(BizErrorCode.BIZ_ERROR, "owner 不能为空");
                if (ownerReq.length() > 64) throw new BizException(BizErrorCode.BIZ_ERROR, "owner 长度不能超过 64");
                alert.put("owner", ownerReq);
                Map<String, Object> d = newDisposition(action, from, alertId, operator, roles, requestId, now);
                d.put("toOwner", ownerReq);
                return finish(alert, d, action, operator, "ALERT.DISPOSITIONED", "ALERT_ASSIGN", now);
            }
            case "START" -> {
                if (!("OPEN".equals(from) || "ACKNOWLEDGED".equals(from))) invalid(from, action);
                if (str(alert.get("owner")) == null) alert.put("owner", operator);
                alert.put("status", "IN_PROGRESS");
                alert.put("statusChangedAt", now);
                Map<String, Object> d = newDisposition(action, from, alertId, operator, roles, requestId, now);
                return finish(alert, d, action, operator, "ALERT.DISPOSITIONED", "ALERT_START", now);
            }
            case "COMMENT" -> {
                if (note == null) throw new BizException(BizErrorCode.BIZ_ERROR, "note 不能为空");
                if (note.length() > 1000) throw new BizException(BizErrorCode.BIZ_ERROR, "note 长度不能超过 1000");
                Map<String, Object> d = newDisposition(action, from, alertId, operator, roles, requestId, now);
                d.put("note", note);
                return finish(alert, d, action, operator, null, "ALERT_COMMENT", now);
            }
            case "ESCALATE" -> {
                if (AlertStatus.isTerminal(from)) invalid(from, action);
                String r = reason != null ? reason : note;
                if (r == null) throw new BizException(BizErrorCode.BIZ_ERROR, "reason 不能为空");
                if (r.length() > 500) throw new BizException(BizErrorCode.BIZ_ERROR, "reason 长度不能超过 500");
                alert.put("escalated", 1);
                alert.put("escalatedAt", now);
                Map<String, Object> d = newDisposition(action, from, alertId, operator, roles, requestId, now);
                d.put("reason", r);
                d.put("note", note);
                return finish(alert, d, action, operator, "ALERT.DISPOSITIONED", "ALERT_ESCALATE", now);
            }
            case "REQUEST_RECHECK" -> {
                if (AlertStatus.isTerminal(from)) invalid(from, action);
                if (note == null) throw new BizException(BizErrorCode.BIZ_ERROR, "note 不能为空");
                if (note.length() > 1000) throw new BizException(BizErrorCode.BIZ_ERROR, "note 长度不能超过 1000");
                Map<String, Object> d = newDisposition(action, from, alertId, operator, roles, requestId, now);
                d.put("note", note);
                return finish(alert, d, action, operator, "ALERT.DISPOSITIONED", "ALERT_REQUEST_RECHECK", now);
            }
            case "REQUEST_CLOSE" -> {
                if (!OPEN_FOR_CLOSE.contains(from)) invalid(from, action);
                if (closeResult == null || reason == null || basis == null) {
                    throw new BizException(BizErrorCode.BIZ_ERROR, "关闭告警必须填写 closeResult、reason、basis");
                }
                if (!AlertStatus.CLOSE_RESULTS.contains(closeResult)) {
                    throw new BizException(BizErrorCode.BIZ_ERROR, "closeResult 仅支持 RESOLVED/FALSE_POSITIVE/DUPLICATE/OVERRIDDEN");
                }
                if (reason.length() > 500) throw new BizException(BizErrorCode.BIZ_ERROR, "reason 长度不能超过 500");
                if (basis.length() > 500) throw new BizException(BizErrorCode.BIZ_ERROR, "basis 长度不能超过 500");
                if (note != null && note.length() > 1000) throw new BizException(BizErrorCode.BIZ_ERROR, "note 长度不能超过 1000");
                if ("DUPLICATE".equals(closeResult)) {
                    if (duplicateOf == null) throw new BizException(BizErrorCode.BIZ_ERROR, "DUPLICATE 需填写 duplicateOfAlertId");
                    if (duplicateOf.equals(alertId)) throw new BizException(BizErrorCode.BIZ_ERROR, "duplicateOfAlertId 不能是当前告警");
                    if (alertMapper.countAlert(duplicateOf) == 0) {
                        throw new BizException(BizErrorCode.BIZ_ERROR, "duplicateOfAlertId 不存在: " + duplicateOf);
                    }
                }
                if ("OVERRIDDEN".equals(closeResult)) AlertPermission.require(roles, AlertPermission.RISK_OVERRIDE);
                Map<String, Object> rule = alertMapper.selectRule(str(alert.get("ruleCode")), str(alert.get("ruleVersion")));
                boolean requiresSecondReview = (rule != null && AlertRows.bool(rule.get("closeRequiresSecondReview")))
                        || "OVERRIDDEN".equals(closeResult);
                boolean isOverride = "OVERRIDDEN".equals(closeResult);
                Map<String, Object> d = newDisposition(action, from, alertId, operator, roles, requestId, now);
                d.put("reason", reason);
                d.put("basis", basis);
                d.put("note", note);
                d.put("result", closeResult);
                d.put("duplicateOfAlertId", "DUPLICATE".equals(closeResult) ? duplicateOf : null);
                d.put("overrideFlag", isOverride);
                if (requiresSecondReview) {
                    alert.put("status", "PENDING_REVIEW");
                    alert.put("statusChangedAt", now);
                    alert.put("pendingReviewBy", operator);
                    alert.put("pendingReviewAt", now);
                    alert.put("pendingReviewAction", isOverride ? "OVERRIDE" : "REQUEST_CLOSE");
                    alert.put("pendingReviewResult", closeResult);
                    alert.put("pendingReviewReason", reason);
                    alert.put("pendingReviewBasis", basis);
                    alert.put("pendingReviewDuplicateOf", "DUPLICATE".equals(closeResult) ? duplicateOf : null);
                    alert.put("pendingReviewFromStatus", from);
                    return finish(alert, d, action, operator, "ALERT.DISPOSITIONED",
                            isOverride ? "ALERT_OVERRIDE" : "ALERT_REQUEST_CLOSE", now);
                }
                alert.put("status", closeResult);
                alert.put("statusChangedAt", now);
                alert.put("closeResult", closeResult);
                alert.put("closeReason", reason);
                alert.put("closeBasis", basis);
                alert.put("closedBy", operator);
                alert.put("closedAt", now);
                return finish(alert, d, action, operator, "ALERT.CLOSED", "ALERT_REQUEST_CLOSE", now);
            }
            case "REVIEW_CLOSE" -> {
                if (!"PENDING_REVIEW".equals(from)) invalid(from, action);
                if (!("APPROVE".equals(reviewDecision) || "REJECT".equals(reviewDecision))) {
                    throw new BizException(BizErrorCode.BIZ_ERROR, "reviewDecision 必须为 APPROVE 或 REJECT");
                }
                if (operator.equals(str(alert.get("pendingReviewBy")))) {
                    throw new BizException(BizErrorCode.BIZ_ERROR, "复核人不能是申请人");
                }
                if ("REJECT".equals(reviewDecision) && reviewNote == null) {
                    throw new BizException(BizErrorCode.BIZ_ERROR, "驳回时必须填写 reviewNote");
                }
                if (reviewNote != null && reviewNote.length() > 500) {
                    throw new BizException(BizErrorCode.BIZ_ERROR, "reviewNote 长度不能超过 500");
                }
                String pendingResult = str(alert.get("pendingReviewResult"));
                String pendingReason = str(alert.get("pendingReviewReason"));
                String pendingBasis = str(alert.get("pendingReviewBasis"));
                String pendingFrom = str(alert.get("pendingReviewFromStatus"));
                String pendingDup = str(alert.get("pendingReviewDuplicateOf"));
                if ("APPROVE".equals(reviewDecision) && "DUPLICATE".equals(pendingResult) && pendingDup != null
                        && alertMapper.countAlert(pendingDup) == 0) {
                    throw new BizException(BizErrorCode.BIZ_ERROR, "duplicateOfAlertId 不存在: " + pendingDup);
                }
                boolean isOverride = "OVERRIDDEN".equals(pendingResult);
                Map<String, Object> d = newDisposition(action, from, alertId, operator, roles, requestId, now);
                d.put("result", reviewDecision);
                d.put("reason", pendingReason);
                d.put("basis", pendingBasis);
                d.put("note", reviewNote);
                d.put("overrideFlag", isOverride);
                d.put("duplicateOfAlertId", pendingDup);
                alert.put("reviewer", operator);
                alert.put("reviewedAt", now);
                alert.put("reviewNote", reviewNote);
                clearPending(alert);
                if ("APPROVE".equals(reviewDecision)) {
                    alert.put("status", pendingResult);
                    alert.put("statusChangedAt", now);
                    alert.put("closeResult", pendingResult);
                    alert.put("closeReason", pendingReason);
                    alert.put("closeBasis", pendingBasis);
                    alert.put("closedBy", operator);
                    alert.put("closedAt", now);
                    return finish(alert, d, action, operator, "ALERT.CLOSED",
                            isOverride ? "ALERT_OVERRIDE" : "ALERT_REVIEW_CLOSE", now);
                }
                alert.put("status", pendingFrom);
                alert.put("statusChangedAt", now);
                return finish(alert, d, action, operator, "ALERT.DISPOSITIONED", "ALERT_REVIEW_CLOSE", now);
            }
            case "WITHDRAW_CLOSE_REQUEST" -> {
                if (!"PENDING_REVIEW".equals(from)) invalid(from, action);
                String pendingFrom = str(alert.get("pendingReviewFromStatus"));
                Map<String, Object> d = newDisposition(action, from, alertId, operator, roles, requestId, now);
                alert.put("status", pendingFrom);
                alert.put("statusChangedAt", now);
                clearPending(alert);
                return finish(alert, d, action, operator, "ALERT.DISPOSITIONED", "ALERT_WITHDRAW_CLOSE_REQUEST", now);
            }
            case "SUPPRESS" -> {
                if (reason == null) throw new BizException(BizErrorCode.BIZ_ERROR, "reason 不能为空");
                if (reason.length() > 500) throw new BizException(BizErrorCode.BIZ_ERROR, "reason 长度不能超过 500");
                LocalDateTime until = AlertTime.parse(AlertRows.trimToNull(req.getSuppressedUntil()));
                if (until == null || !until.isAfter(now) || until.isAfter(now.plusHours(72))) {
                    throw new BizException(BizErrorCode.BIZ_ERROR, "抑制期限必须大于当前时间且不超过 72 小时");
                }
                if (highRisk) AlertPermission.require(roles, AlertPermission.RISK_OVERRIDE);
                String newSuppressionId = AlertIds.next("ASP");
                Map<String, Object> sup = new LinkedHashMap<>();
                sup.put("suppressionId", newSuppressionId);
                sup.put("dedupeKey", alert.get("dedupeKey"));
                sup.put("alertId", alertId);
                sup.put("ruleCode", alert.get("ruleCode"));
                sup.put("subjectType", alert.get("subjectType"));
                sup.put("subjectId", alert.get("subjectId"));
                sup.put("suppressedFrom", now);
                sup.put("suppressedUntil", until);
                sup.put("reason", reason);
                sup.put("operator", operator);
                dispositionMapper.insertSuppression(sup);
                LocalDateTime maxUntil = dispositionMapper.selectMaxActiveSuppressedUntil(str(alert.get("dedupeKey")), now);
                alert.put("suppressedUntil", maxUntil != null ? maxUntil : until);
                Map<String, Object> d = newDisposition(action, from, alertId, operator, roles, requestId, now);
                d.put("reason", reason);
                d.put("suppressionId", newSuppressionId);
                d.put("overrideFlag", highRisk);
                return finish(alert, d, action, operator, "ALERT.DISPOSITIONED",
                        highRisk ? "ALERT_SUPPRESS_OVERRIDE" : "ALERT_SUPPRESS", now);
            }
            case "REVOKE_SUPPRESSION" -> {
                if (suppressionId == null) throw new BizException(BizErrorCode.BIZ_ERROR, "suppressionId 不能为空");
                if (reason != null && reason.length() > 500) {
                    throw new BizException(BizErrorCode.BIZ_ERROR, "reason 长度不能超过 500");
                }
                if (highRisk) AlertPermission.require(roles, AlertPermission.RISK_OVERRIDE);
                int revoked = dispositionMapper.revokeSuppression(suppressionId, alertId, now, operator, reason);
                if (revoked == 0) {
                    throw new BizException(BizErrorCode.BIZ_ERROR, "抑制记录不存在或已撤销: " + suppressionId);
                }
                LocalDateTime maxUntil = dispositionMapper.selectMaxActiveSuppressedUntil(str(alert.get("dedupeKey")), now);
                alert.put("suppressedUntil", maxUntil);
                Map<String, Object> d = newDisposition(action, from, alertId, operator, roles, requestId, now);
                d.put("reason", reason);
                d.put("suppressionId", suppressionId);
                d.put("overrideFlag", highRisk);
                return finish(alert, d, action, operator, "ALERT.DISPOSITIONED", "ALERT_REVOKE_SUPPRESSION", now);
            }
            default -> throw new BizException(BizErrorCode.BIZ_ERROR, "不支持的动作: " + action);
        }
    }

    private Map<String, Object> newDisposition(String action, String from, String alertId, String operator,
            String roles, String requestId, LocalDateTime now) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("dispositionId", AlertIds.next("ADP"));
        d.put("alertId", alertId);
        d.put("alertType", "REALTIME_ALERT");
        d.put("action", action);
        d.put("fromStatus", from);
        d.put("operator", operator);
        d.put("operatorRoles", roles == null ? null : truncate(roles.trim(), 255));
        d.put("requestId", requestId);
        d.put("overrideFlag", false);
        d.put("createdAt", now);
        return d;
    }

    private void clearPending(Map<String, Object> alert) {
        alert.put("pendingReviewBy", null);
        alert.put("pendingReviewAt", null);
        alert.put("pendingReviewAction", null);
        alert.put("pendingReviewResult", null);
        alert.put("pendingReviewReason", null);
        alert.put("pendingReviewBasis", null);
        alert.put("pendingReviewDuplicateOf", null);
        alert.put("pendingReviewFromStatus", null);
    }

    private Map<String, Object> finish(Map<String, Object> alert, Map<String, Object> d, String action,
            String operator, String outboxEventType, String auditOperation, LocalDateTime now) {
        d.put("toStatus", alert.get("status"));
        d.put("dueAt", alert.get("dueAt"));
        d.put("stateAfterJson", AlertJson.write(snapshotOf(alert), objectMapper));
        long seq = dispositionMapper.insertDisposition(d);
        d.put("seq", seq);
        dispositionMapper.updateAlertState(alert);
        String alertId = str(alert.get("alertId"));
        if (outboxEventType != null) {
            String eventId = "AEV:" + alertId + ":DISP:" + d.get("dispositionId");
            String payload = buildOutboxPayload(alert, outboxEventType, eventId, now);
            dispositionMapper.insertOutbox(eventId, alertId, outboxEventType, str(alert.get("dedupeKey")), payload);
        }
        if (auditOperation != null) {
            dispositionMapper.insertAuditLog(auditOperation, operator, "REALTIME_ALERT", alertId,
                    auditDetail(action, d));
        }
        log.info("告警处置: alert={} action={} to={} operator={} seq={}", alertId, action, alert.get("status"),
                operator, seq);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("alertId", alertId);
        data.put("status", alert.get("status"));
        data.put("disposition", RealtimeAlertService.dispositionView(d));
        data.put("idempotent", false);
        return data;
    }

    private Map<String, Object> snapshotOf(Map<String, Object> alert) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("status", alert.get("status"));
        s.put("owner", alert.get("owner"));
        s.put("dueAt", AlertTime.iso(alert.get("dueAt")));
        s.put("escalated", AlertRows.bool(alert.get("escalated")));
        s.put("escalatedAt", AlertTime.iso(alert.get("escalatedAt")));
        s.put("reopenCount", AlertRows.intVal(alert.get("reopenCount")));
        s.put("pendingReview", RealtimeAlertService.pendingReviewOf(alert));
        s.put("closed", RealtimeAlertService.closedOf(alert));
        s.put("suppressedUntil", AlertTime.iso(alert.get("suppressedUntil")));
        s.put("statusChangedAt", AlertTime.iso(alert.get("statusChangedAt")));
        return s;
    }

    private String buildOutboxPayload(Map<String, Object> alert, String eventType, String eventId,
            LocalDateTime now) {
        String subject = alert.get("subjectType") + ":" + alert.get("subjectId");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("alertType", "REALTIME_ALERT");
        data.put("alertId", alert.get("alertId"));
        data.put("dedupeKey", alert.get("dedupeKey"));
        data.put("severity", alert.get("severity"));
        data.put("status", alert.get("status"));
        data.put("subject", subject);
        data.put("ruleCode", alert.get("ruleCode"));
        data.put("ruleVersion", alert.get("ruleVersion"));
        data.put("occurrenceCount", AlertRows.intVal(alert.get("occurrenceCount")));
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("eventId", eventId);
        env.put("type", eventType);
        env.put("source", "quant-service");
        env.put("occurredAt", AlertTime.iso(now));
        env.put("publishedAt", AlertTime.iso(now));
        env.put("schemaVersion", "1.0");
        env.put("subject", subject);
        env.put("correlationId", alert.get("alertId"));
        env.put("data", data);
        return AlertJson.write(env, objectMapper);
    }

    private static String auditDetail(String action, Map<String, Object> d) {
        StringBuilder sb = new StringBuilder("action=").append(action);
        if (d.get("result") != null) sb.append(",result=").append(d.get("result"));
        if (d.get("toStatus") != null) sb.append(",toStatus=").append(d.get("toStatus"));
        if (d.get("reason") != null) sb.append(",reason=").append(d.get("reason"));
        if (d.get("suppressionId") != null) sb.append(",suppressionId=").append(d.get("suppressionId"));
        if (d.get("duplicateOfAlertId") != null) sb.append(",duplicateOfAlertId=").append(d.get("duplicateOfAlertId"));
        return truncate(sb.toString(), 500);
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static void invalid(String from, String action) {
        throw new BizException(BizErrorCode.BIZ_ERROR, "当前状态 " + from + " 不允许动作 " + action);
    }

    private static String upper(String s) { return s == null ? null : s.toUpperCase(Locale.ROOT); }

    private static String str(Object v) { return v == null ? null : String.valueOf(v); }
}
