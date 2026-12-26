package com.hakira.ledger.quant.alert.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.alert.mapper.AlertLegacyMapper;
import com.hakira.ledger.quant.alert.support.AlertRows;
import com.hakira.ledger.quant.alert.support.AlertTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-03 B1 统一告警视图的 legacy 分支（audit_finding / risk_alert 只读映射；不写旧表）。 */
@Service
@RequiredArgsConstructor
public class AlertLegacyViewService {

    private final AlertLegacyMapper legacyMapper;
    private final ObjectMapper objectMapper;

    private static final Map<String, String> RISK_RULE_NAMES = Map.of(
            "STOP_LOSS", "止损", "TAKE_PROFIT", "止盈", "MAX_SINGLE_WEIGHT", "单票权重超限",
            "MAX_TOTAL_POSITION", "总仓位超限", "MAX_ORDER_AMOUNT", "单笔委托金额超限",
            "INSUFFICIENT_CASH", "现金不足", "INSUFFICIENT_POSITION", "持仓不足");

    public Set<String> supersededRuleCodes() {
        Set<String> set = new LinkedHashSet<>();
        List<Map<String, Object>> rows = legacyMapper.supersededRuleCodes();
        if (rows != null) {
            for (Map<String, Object> r : rows) {
                Object v = r.get("legacyRuleCode");
                if (v != null) set.add(String.valueOf(v));
            }
        }
        return set;
    }

    public Map<String, Object> counts(LocalDateTime asOf) {
        Set<String> superseded = supersededRuleCodes();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("auditFindingOpen", legacyMapper.countAuditFindingsOpen(superseded, asOf));
        out.put("riskAlertOpen", legacyMapper.countRiskAlertsOpen(asOf));
        out.put("supersededExcluded", legacyMapper.countSupersededFindings(superseded, asOf));
        return out;
    }

    public List<Map<String, Object>> list(String source, boolean includeSuperseded, List<String> statuses,
            List<String> severities, String ruleCode, String accountId, String code, String owner,
            LocalDateTime from, LocalDateTime to, LocalDateTime asOf) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (owner != null) return out; // legacy owner 未知 = null，owner 过滤不匹配
        boolean wantAudit = "ALL".equals(source) || "LEGACY_AUDIT_FINDING".equals(source);
        boolean wantRisk = "ALL".equals(source) || "LEGACY_RISK_ALERT".equals(source);
        boolean asOfLimited = asOf != null;
        if (wantAudit) {
            Set<String> superseded = supersededRuleCodes();
            for (Map<String, Object> row : legacyMapper.listAuditFindings()) {
                String rc = AlertRows.str(row.get("ruleCode"));
                boolean isSuperseded = superseded.contains(rc);
                if ("ALL".equals(source) && isSuperseded && !includeSuperseded) continue;
                LocalDateTime firstSeen = AlertTime.toLdt(row.get("firstSeen"));
                if (asOf != null && firstSeen != null && firstSeen.isAfter(asOf)) continue;
                Map<String, Object> view = auditView(row, isSuperseded, asOfLimited);
                if (!matches(view, row, statuses, severities, ruleCode, accountId, code, from, to)) continue;
                out.add(view);
            }
        }
        if (wantRisk) {
            for (Map<String, Object> row : legacyMapper.listRiskAlerts()) {
                LocalDateTime created = AlertTime.toLdt(row.get("createdAt"));
                if (asOf != null && created != null && created.isAfter(asOf)) continue;
                Map<String, Object> view = riskView(row, asOfLimited);
                if (!matches(view, row, statuses, severities, ruleCode, accountId, code, from, to)) continue;
                out.add(view);
            }
        }
        return out;
    }

    private boolean matches(Map<String, Object> view, Map<String, Object> row, List<String> statuses,
            List<String> severities, String ruleCode, String accountId, String code,
            LocalDateTime from, LocalDateTime to) {
        if (statuses != null && !statuses.contains(view.get("status"))) return false;
        if (severities != null && !severities.contains(view.get("severity"))) return false;
        if (ruleCode != null && !ruleCode.equals(view.get("ruleCode"))) return false;
        if (accountId != null && !accountId.equals(view.get("accountId"))) return false;
        if (code != null && !code.equals(view.get("code"))) return false;
        LocalDateTime first = AlertTime.toLdt(row.get("firstSeen") != null ? row.get("firstSeen") : row.get("createdAt"));
        if (from != null && (first == null || first.isBefore(from))) return false;
        if (to != null && (first == null || !first.isBefore(to))) return false;
        return true;
    }

    private static String canonicalAuditStatus(String raw) {
        if (raw == null) return null;
        return switch (raw) {
            case "OPEN" -> "OPEN";
            case "ACK", "ACKNOWLEDGED" -> "ACKNOWLEDGED";
            case "FALSE_POSITIVE" -> "FALSE_POSITIVE";
            case "RESOLVED" -> "RESOLVED";
            default -> raw;
        };
    }

    private static String canonicalRiskStatus(String raw) {
        if (raw == null) return null;
        return switch (raw) {
            case "OPEN" -> "OPEN";
            case "ACK", "ACKED", "ACKNOWLEDGED" -> "ACKNOWLEDGED";
            default -> raw;
        };
    }

    private Map<String, Object> auditView(Map<String, Object> r, boolean superseded, boolean asOfLimited) {
        String raw = AlertRows.str(r.get("status"));
        String ruleCode = AlertRows.str(r.get("ruleCode"));
        String ruleName = AlertRows.str(r.get("ruleName"));
        String entityType = AlertRows.str(r.get("entityType"));
        String entityId = AlertRows.str(r.get("entityId"));
        String firstSeen = AlertTime.iso(r.get("firstSeen"));
        String lastSeen = AlertTime.iso(r.get("lastSeen"));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("alertKey", "LEGACY_AUDIT:" + r.get("findingId"));
        v.put("alertId", r.get("findingId"));
        v.put("source", "LEGACY_AUDIT_FINDING");
        v.put("ruleCode", ruleCode);
        v.put("ruleName", ruleName);
        v.put("ruleVersion", null);
        v.put("family", null);
        v.put("severity", AlertRows.str(r.get("severity")));
        v.put("status", canonicalAuditStatus(raw));
        v.put("rawStatus", raw);
        v.put("title", ruleName);
        v.put("summary", r.get("detail"));
        v.put("subjectType", entityType);
        v.put("subjectId", entityId);
        v.put("accountId", null);
        v.put("code", null);
        v.put("orderId", null);
        v.put("fillId", "TRADE_FILL".equals(entityType) ? entityId : null);
        v.put("entryId", "JOURNAL_ENTRY".equals(entityType) ? entityId : null);
        v.put("owner", null);
        v.put("dueAt", null);
        v.put("overdue", false);
        v.put("firstSeenAt", firstSeen);
        v.put("firstPublishedAt", null);
        v.put("firstReceivedAt", null);
        v.put("origin", null);
        v.put("hasLiveOccurrence", null);
        v.put("lastSeenAt", lastSeen);
        v.put("occurrenceCount", null);
        v.put("repeatCount", null);
        v.put("reopenCount", null);
        v.put("dataAsOf", lastSeen != null ? lastSeen : firstSeen);
        v.put("actualImpact", null);
        v.put("potentialImpact", null);
        v.put("expected", null);
        v.put("actual", null);
        v.put("escalated", false);
        v.put("overridden", false);
        v.put("suppressedUntil", null);
        v.put("legacyReadOnly", true);
        v.put("superseded", superseded);
        v.put("legacyAsOfLimited", asOfLimited);
        v.put("allowedActions", new ArrayList<String>());
        Map<String, Object> legacy = new LinkedHashMap<>();
        legacy.put("findingId", r.get("findingId"));
        legacy.put("ruleCode", ruleCode);
        legacy.put("entityType", entityType);
        legacy.put("entityId", entityId);
        legacy.put("status", raw);
        legacy.put("ackBy", r.get("ackBy"));
        legacy.put("ackTime", AlertTime.iso(r.get("ackTime")));
        legacy.put("ackNote", r.get("ackNote"));
        legacy.put("firstSeen", firstSeen);
        legacy.put("lastSeen", lastSeen);
        v.put("legacy", legacy);
        return v;
    }

    private Map<String, Object> riskView(Map<String, Object> r, boolean asOfLimited) {
        String raw = AlertRows.str(r.get("status"));
        String ruleType = AlertRows.str(r.get("ruleType"));
        String ruleName = RISK_RULE_NAMES.getOrDefault(ruleType == null ? "" : ruleType,
                ruleType == null ? "" : ruleType);
        String code = AlertRows.str(r.get("code"));
        String created = AlertTime.iso(r.get("createdAt"));
        String title = code == null || code.isBlank() ? ruleName : ruleName + "：" + code;
        if (title.length() > 256) title = title.substring(0, 256);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("alertKey", "LEGACY_RISK:" + r.get("alertId"));
        v.put("alertId", r.get("alertId"));
        v.put("source", "LEGACY_RISK_ALERT");
        v.put("ruleCode", ruleType);
        v.put("ruleName", ruleName);
        v.put("ruleVersion", null);
        v.put("family", null);
        v.put("severity", AlertRows.str(r.get("severity")));
        v.put("status", canonicalRiskStatus(raw));
        v.put("rawStatus", raw);
        v.put("title", title);
        v.put("summary", r.get("message"));
        v.put("subjectType", "PORTFOLIO");
        v.put("subjectId", r.get("portfolioId"));
        v.put("accountId", r.get("accountId"));
        v.put("code", r.get("code"));
        v.put("orderId", null);
        v.put("fillId", null);
        v.put("entryId", null);
        v.put("owner", null);
        v.put("dueAt", null);
        v.put("overdue", false);
        v.put("firstSeenAt", created);
        v.put("firstPublishedAt", null);
        v.put("firstReceivedAt", null);
        v.put("origin", null);
        v.put("hasLiveOccurrence", null);
        v.put("lastSeenAt", null);
        v.put("occurrenceCount", null);
        v.put("repeatCount", null);
        v.put("reopenCount", null);
        v.put("dataAsOf", created);
        v.put("actualImpact", null);
        v.put("potentialImpact", null);
        v.put("expected", null);
        Map<String, Object> actual = null;
        Object metric = r.get("metricValue");
        Object limit = r.get("limitValue");
        Object tradeDate = r.get("tradeDate");
        if (metric != null || limit != null || tradeDate != null) {
            actual = new LinkedHashMap<>();
            actual.put("metricValue", decimalStr(metric));
            actual.put("limitValue", decimalStr(limit));
            actual.put("tradeDate", tradeDate == null ? null : String.valueOf(tradeDate));
        }
        v.put("actual", actual);
        v.put("escalated", false);
        v.put("overridden", false);
        v.put("suppressedUntil", null);
        v.put("legacyReadOnly", true);
        v.put("superseded", false);
        v.put("legacyAsOfLimited", asOfLimited);
        v.put("allowedActions", new ArrayList<String>());
        Map<String, Object> legacy = new LinkedHashMap<>();
        legacy.put("alertId", r.get("alertId"));
        legacy.put("portfolioId", r.get("portfolioId"));
        legacy.put("accountId", r.get("accountId"));
        legacy.put("code", r.get("code"));
        legacy.put("ruleType", ruleType);
        legacy.put("status", raw);
        legacy.put("message", r.get("message"));
        legacy.put("metricValue", decimalStr(metric));
        legacy.put("limitValue", decimalStr(limit));
        legacy.put("tradeDate", tradeDate == null ? null : String.valueOf(tradeDate));
        legacy.put("createdAt", created);
        legacy.put("ackedAt", AlertTime.iso(r.get("ackedAt")));
        legacy.put("ackedBy", r.get("ackedBy"));
        v.put("legacy", legacy);
        return v;
    }

    private static String decimalStr(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal b) return b.toPlainString();
        return String.valueOf(v);
    }
}
