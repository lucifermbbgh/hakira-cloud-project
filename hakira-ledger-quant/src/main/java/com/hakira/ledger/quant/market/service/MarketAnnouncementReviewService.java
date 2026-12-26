package com.hakira.ledger.quant.market.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.alert.support.AlertIds;
import com.hakira.ledger.quant.alert.support.AlertJson;
import com.hakira.ledger.quant.alert.support.AlertTime;
import com.hakira.ledger.quant.market.dto.AnnouncementReviewRequest;
import com.hakira.ledger.quant.market.mapper.MarketAnnouncementMapper;
import com.hakira.ledger.quant.market.security.MarketPermission;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** PHASE3-04 B2 公告复核动作（append-only；requestId 幂等；行锁 + 状态快照 + audit_log 镜像）。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MarketAnnouncementReviewService {
    private static final Set<String> ACTIONS = Set.of("MARK_REVIEWED", "MARK_MISASSOCIATED", "REOPEN_REVIEW");

    private final MarketAnnouncementMapper mapper;
    private final MarketWatchlistService watchlistService;
    private final ObjectMapper objectMapper;
    private final Clock marketClock;

    private static String str(Object v) { return v == null ? null : String.valueOf(v); }
    private static String trimToNull(String s) { if (s == null) return null; String t = s.trim(); return t.isEmpty() ? null : t; }

    private static void invalid(String from, String action) {
        throw new BizException(BizErrorCode.BIZ_ERROR, "当前状态 " + from + " 不允许动作 " + action);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> idempotentResponse(Map<String, Object> a) {
        Map<String, Object> state = AlertJson.asMap(a.get("stateAfterJson"), objectMapper);
        if (state == null) state = new LinkedHashMap<>();
        String code = str(a.get("code"));
        Object linkStatuses = state.get("linkStatuses");
        Object linkStatus = null;
        if (code != null && linkStatuses instanceof Map<?, ?> lm) linkStatus = lm.get(code);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("announcementKey", a.get("announcementKey"));
        out.put("action", a.get("action"));
        out.put("actionId", a.get("actionId"));
        out.put("seq", a.get("seq"));
        out.put("idempotent", true);
        out.put("reviewStatus", state.get("reviewStatus") != null ? state.get("reviewStatus") : a.get("toStatus"));
        out.put("pendingSince", state.get("pendingSince"));
        out.put("reviewedBy", state.get("reviewedBy"));
        out.put("reviewedAt", state.get("reviewedAt"));
        out.put("reviewNote", state.get("reviewNote"));
        out.put("code", code);
        out.put("linkStatus", linkStatus);
        out.put("stateAfter", state);
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> act(String announcementKey, AnnouncementReviewRequest req, String operatorRaw,
            String roles) {
        MarketPermission.require(roles, MarketPermission.ANNOUNCEMENT_REVIEW);
        String operator = trimToNull(operatorRaw);
        if (operator == null) throw new BizException(BizErrorCode.BIZ_ERROR, "缺少 X-User-Name");
        if (req == null) throw new BizException(BizErrorCode.BIZ_ERROR, "请求体不能为空");
        String requestId = trimToNull(req.getRequestId());
        if (requestId == null) throw new BizException(BizErrorCode.BIZ_ERROR, "requestId 不能为空");
        if (requestId.length() > 64) throw new BizException(BizErrorCode.BIZ_ERROR, "requestId 长度不能超过 64");

        Map<String, Object> row = mapper.selectAnnouncementForUpdate(announcementKey);
        if (row == null) throw new BizException(BizErrorCode.BIZ_ERROR, "未知公告: " + announcementKey);
        Map<String, Object> existing = mapper.selectReviewActionByRequestId(announcementKey, requestId);
        if (existing != null) return idempotentResponse(existing);

        String action = trimToNull(req.getAction());
        if (action == null) throw new BizException(BizErrorCode.BIZ_ERROR, "action 不能为空");
        action = action.toUpperCase(Locale.ROOT);
        if (!ACTIONS.contains(action)) throw new BizException(BizErrorCode.BIZ_ERROR, "不支持的动作: " + action);
        String fromStatus = str(row.get("reviewStatus"));
        if ("NOT_LINKED".equals(fromStatus)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "公告未关联任何持仓/关注，不能复核: " + announcementKey);
        }
        String note = trimToNull(req.getNote());
        String reason = trimToNull(req.getReason());
        String code = trimToNull(req.getCode());
        if (note != null && note.length() > 500) throw new BizException(BizErrorCode.BIZ_ERROR, "note 过长（最多 500）");
        if (reason != null && reason.length() > 500) throw new BizException(BizErrorCode.BIZ_ERROR, "reason 过长（最多 500）");
        String toStatus;
        String actionCode = null;
        switch (action) {
            case "MARK_REVIEWED" -> {
                if (!"PENDING_REVIEW".equals(fromStatus)) invalid(fromStatus, action);
                toStatus = "REVIEWED";
            }
            case "MARK_MISASSOCIATED" -> {
                if (!"PENDING_REVIEW".equals(fromStatus)) invalid(fromStatus, action);
                if (code == null) throw new BizException(BizErrorCode.BIZ_ERROR, "MARK_MISASSOCIATED 必须填写 code");
                if (reason == null) throw new BizException(BizErrorCode.BIZ_ERROR, "MARK_MISASSOCIATED 必须填写 reason");
                boolean activeLink = false;
                for (Map<String, Object> l : mapper.listLinks(announcementKey)) {
                    if (code.equals(str(l.get("code"))) && "ACTIVE".equals(str(l.get("linkStatus")))) activeLink = true;
                }
                if (!activeLink) throw new BizException(BizErrorCode.BIZ_ERROR, "公告未关联该代码: " + code);
                toStatus = "MISASSOCIATED";
                actionCode = code;
            }
            case "REOPEN_REVIEW" -> {
                if (!("REVIEWED".equals(fromStatus) || "MISASSOCIATED".equals(fromStatus))) invalid(fromStatus, action);
                if (reason == null) throw new BizException(BizErrorCode.BIZ_ERROR, "REOPEN_REVIEW 必须填写 reason");
                toStatus = "PENDING_REVIEW";
            }
            default -> throw new BizException(BizErrorCode.BIZ_ERROR, "不支持的动作: " + action);
        }

        LocalDateTime now = MarketSupport.now(marketClock);
        if ("MARK_REVIEWED".equals(action)) {
            mapper.updateEventReviewed(announcementKey, "REVIEWED", operator, now, note);
        } else if ("MARK_MISASSOCIATED".equals(action)) {
            int n = mapper.markLinkMisassociated(announcementKey, code, operator, now, reason);
            if (n == 0) throw new BizException(BizErrorCode.BIZ_ERROR, "公告未关联该代码: " + code);
            mapper.updateEventReviewed(announcementKey, "MISASSOCIATED", operator, now, note);
        } else {
            Set<String> effective = watchlistService.effectiveCodes();
            List<String> restore = new ArrayList<>();
            for (Map<String, Object> l : mapper.listLinks(announcementKey)) {
                String c = str(l.get("code"));
                if ("MISASSOCIATED".equals(str(l.get("linkStatus"))) && effective.contains(c)) restore.add(c);
            }
            mapper.restoreMisassociatedLinks(announcementKey, restore);
            mapper.reopenEvent(announcementKey, now);
        }

        Map<String, Object> updated = mapper.selectAnnouncement(announcementKey);
        Map<String, Object> linkStatuses = new LinkedHashMap<>();
        for (Map<String, Object> l : mapper.listLinks(announcementKey)) {
            linkStatuses.put(str(l.get("code")), l.get("linkStatus"));
        }
        Map<String, Object> stateAfter = new LinkedHashMap<>();
        stateAfter.put("reviewStatus", toStatus);
        stateAfter.put("reviewedBy", updated.get("reviewedBy"));
        stateAfter.put("reviewedAt", AlertTime.iso(updated.get("reviewedAt")));
        stateAfter.put("reviewNote", updated.get("reviewNote"));
        stateAfter.put("pendingSince", AlertTime.iso(updated.get("pendingSince")));
        stateAfter.put("linkStatuses", linkStatuses);

        Map<String, Object> a = new LinkedHashMap<>();
        a.put("actionId", AlertIds.next("ANR"));
        a.put("announcementKey", announcementKey);
        a.put("action", action);
        a.put("code", actionCode);
        a.put("requestId", requestId);
        a.put("operator", operator);
        a.put("operatorRoles", roles == null ? null : (roles.length() > 255 ? roles.substring(0, 255) : roles));
        a.put("note", note);
        a.put("reason", reason);
        a.put("fromStatus", fromStatus);
        a.put("toStatus", toStatus);
        a.put("stateAfterJson", AlertJson.write(stateAfter, objectMapper));
        a.put("createdAt", now);
        long seq;
        try {
            seq = mapper.insertReviewAction(a);
        } catch (DuplicateKeyException e) {
            Map<String, Object> again = mapper.selectReviewActionByRequestId(announcementKey, requestId);
            if (again != null) return idempotentResponse(again);
            throw e;
        }
        a.put("seq", seq);

        String auditOp = switch (action) {
            case "MARK_REVIEWED" -> "ANNOUNCEMENT_MARK_REVIEWED";
            case "MARK_MISASSOCIATED" -> "ANNOUNCEMENT_MARK_MISASSOCIATED";
            default -> "ANNOUNCEMENT_REOPEN_REVIEW";
        };
        Map<String, Object> auditDetail = new LinkedHashMap<>();
        auditDetail.put("action", action);
        if (actionCode != null) auditDetail.put("code", actionCode);
        if (reason != null) auditDetail.put("reason", reason);
        if (note != null) auditDetail.put("note", note);
        auditDetail.put("requestId", requestId);
        String auditJson = AlertJson.write(auditDetail, objectMapper);
        if (auditJson.length() > 500) auditJson = auditJson.substring(0, 500);
        mapper.insertAuditLog(auditOp, operator, "ANNOUNCEMENT", announcementKey, auditJson);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("announcementKey", announcementKey);
        out.put("action", action);
        out.put("actionId", a.get("actionId"));
        out.put("seq", seq);
        out.put("idempotent", false);
        out.put("reviewStatus", toStatus);
        out.put("pendingSince", AlertTime.iso(updated.get("pendingSince")));
        out.put("reviewedBy", updated.get("reviewedBy"));
        out.put("reviewedAt", AlertTime.iso(updated.get("reviewedAt")));
        out.put("reviewNote", updated.get("reviewNote"));
        out.put("code", actionCode);
        out.put("linkStatus", actionCode == null ? null : linkStatuses.get(actionCode));
        out.put("stateAfter", stateAfter);
        log.info("公告复核: key={} action={} operator={} seq={} to={}", announcementKey, action, operator, seq, toStatus);
        return out;
    }
}
