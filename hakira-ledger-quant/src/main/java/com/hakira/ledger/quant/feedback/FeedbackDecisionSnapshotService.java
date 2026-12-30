package com.hakira.ledger.quant.feedback;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-16: immutable feedbackUse snapshot resolver. Validation gate: current INSUFFICIENT -> only OBSERVED_ONLY/NOT_APPLICABLE. */
@Service
@RequiredArgsConstructor
public class FeedbackDecisionSnapshotService {
    private static final List<String> FB_METRICS = List.of("FB_WIN_RATE_20D", "FB_NET_PNL_20D", "FB_LOSS_STREAK");
    private static final String PROFILE = "FEEDBACK_V1";
    private static final String POLICY = "FEEDBACK_OBSERVE_ONLY_V1";
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    /** Human/backward-compatible view; no raw codes in stateText/reason. */
    public Map<String, Object> view(String decisionId) {
        if (decisionId == null || decisionId.isBlank()) return null;
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT decision_id,account_id,rule_id,rule_version,decision_date,as_of_date,feedback_use," +
                "feedback_profile_version,validation_status,validation_id,reason_text,metrics_json,policy_version,created_at,created_by " +
                "FROM quant_decision_feedback_snapshot WHERE decision_id = ?", decisionId);
        if (rows.isEmpty()) return null;
        Map<String, Object> r = rows.get(0);
        String state = text(r.get("feedback_use"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("state", state);
        out.put("stateText", stateText(state));
        out.put("reason", text(r.get("reason_text")));
        out.put("evidenceRef", "EV-3");
        out.put("feedbackProfileVersion", text(r.get("feedback_profile_version")));
        out.put("validationStatus", text(r.get("validation_status")));
        out.put("validationId", text(r.get("validation_id")));
        out.put("asOfDate", dateText(r.get("as_of_date")));
        out.put("policyVersion", text(r.get("policy_version")));
        out.put("source", text(r.get("created_by")));
        return out;
    }

    /** Idempotent insert-if-absent. NEVER changes existing snapshot. */
    public int ensureForDecision(String decisionId, String accountId, String ruleId, Integer ruleVersion,
                                 LocalDate decisionDate, String createdBy) {
        if (decisionId == null || decisionId.isBlank()) return 0;
        Integer exists = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM quant_decision_feedback_snapshot WHERE decision_id = ?", Integer.class, decisionId);
        if (exists != null && exists > 0) return 0;
        Resolution s = resolve();
        String metricsJson;
        try { metricsJson = objectMapper.writeValueAsString(s.metrics); }
        catch (Exception e) { metricsJson = "{}"; }
        int n = jdbcTemplate.update(
                "INSERT IGNORE INTO quant_decision_feedback_snapshot(decision_id,account_id,rule_id,rule_version,decision_date,as_of_date," +
                "feedback_use,feedback_profile_version,validation_status,validation_id,reason_text,metrics_json,policy_version,created_by) " +
                "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                decisionId, accountId, ruleId, ruleVersion, decisionDate, decisionDate, s.state, PROFILE, s.validationStatus,
                s.validationId, s.reason, metricsJson, POLICY, createdBy == null ? null : createdBy.substring(0, Math.min(64, createdBy.length())));
        return n;
    }

    /** Idempotent backfill/rebuild of missing BUY decision snapshots (all decisions of one account or all). */
    public Map<String, Object> backfillMissing(String accountId, String operator) {
        List<Map<String, Object>> ds;
        if (accountId == null || accountId.isBlank()) {
            ds = jdbcTemplate.queryForList("SELECT decision_id,account_id,rule_id,rule_version,decision_date FROM quant_decision ORDER BY decision_date,decision_id");
        } else {
            ds = jdbcTemplate.queryForList("SELECT decision_id,account_id,rule_id,rule_version,decision_date FROM quant_decision WHERE account_id = ? ORDER BY decision_date,decision_id", accountId);
        }
        int created = 0, existing = 0;
        for (Map<String, Object> d : ds) {
            String creator = operator == null || operator.isBlank() ? "BACKFILL" : "BACKFILL:" + operator;
            int n = ensureForDecision(text(d.get("decision_id")), text(d.get("account_id")), text(d.get("rule_id")),
                    d.get("rule_version") instanceof Number ? ((Number) d.get("rule_version")).intValue() : null,
                    dateValue(d.get("decision_date")), creator);
            if (n > 0) created++; else existing++;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("accountId", accountId == null ? null : accountId);
        out.put("total", ds.size()); out.put("created", created); out.put("existing", existing);
        return out;
    }

    private Resolution resolve() {
        List<Map<String, Object>> all = jdbcTemplate.queryForList(
                "SELECT validation_id,metric_code,sample_status,status,date_from,date_to,created_at " +
                "FROM quant_factor_validation WHERE metric_code IN (?,?,?) ORDER BY created_at DESC, validation_id DESC",
                FB_METRICS.get(0), FB_METRICS.get(1), FB_METRICS.get(2));
        Map<String, Map<String, Object>> latestByMetric = new LinkedHashMap<>();
        for (Map<String, Object> v : all) latestByMetric.putIfAbsent(text(v.get("metric_code")), v);
        boolean has = !latestByMetric.isEmpty();
        boolean adequate = has && latestByMetric.values().stream().allMatch(v ->
                "ADEQUATE".equals(text(v.get("sample_status"))) && "SUCCESS".equals(text(v.get("status"))));
        String state = has ? "OBSERVED_ONLY" : "NOT_APPLICABLE";
        String reason;
        if (!has) reason = "尚未找到反馈因子验证记录，本次未使用反馈经验。";
        else if (!adequate) reason = "反馈因子验证为证据不足：最长 20 日观察尚无足够的后续结果，样本或覆盖率未达门槛。本次只展示经验信息，不参与买入判断。";
        else reason = "反馈因子已通过验证，但尚未接入本次使用的规则版本；本次只展示，不参与买入判断。";
        String validationStatus = has ? (adequate ? "ADEQUATE" : "INSUFFICIENT") : "NOT_AVAILABLE";
        String validationId = all.isEmpty() ? null : text(all.get(0).get("validation_id"));
        List<Map<String, Object>> vals = new ArrayList<>();
        for (Map.Entry<String, Map<String, Object>> e : latestByMetric.entrySet()) {
            Map<String, Object> v = e.getValue();
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("metricCode", e.getKey()); x.put("metricLabel", metricLabel(e.getKey()));
            x.put("validationId", text(v.get("validation_id"))); x.put("sampleStatus", text(v.get("sample_status")));
            x.put("status", text(v.get("status"))); x.put("dateFrom", dateText(v.get("date_from"))); x.put("dateTo", dateText(v.get("date_to")));
            vals.add(x);
        }
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("feedbackProfileVersion", PROFILE); metrics.put("windowDays", 20);
        metrics.put("validationStatus", validationStatus); metrics.put("validations", vals);
        return new Resolution(state, validationStatus, validationId, reason, metrics);
    }

    private static String metricLabel(String code) {
        return switch (code) {
            case "FB_WIN_RATE_20D" -> "近20日复盘胜率";
            case "FB_NET_PNL_20D" -> "近20日累计净盈亏";
            case "FB_LOSS_STREAK" -> "连续亏损次数";
            default -> "反馈经验";
        };
    }
    private static String stateText(String s) {
        if ("OBSERVED_ONLY".equals(s)) return "仅观察，未用于本次买入判断";
        if ("NOT_APPLICABLE".equals(s)) return "本次未使用反馈经验";
        return "反馈经验未启用";
    }
    private static String text(Object o) { return o == null ? null : String.valueOf(o); }
    private static String dateText(Object o) {
        if (o == null) return null;
        return o instanceof java.sql.Date d ? d.toLocalDate().toString() : String.valueOf(o);
    }
    private static LocalDate dateValue(Object o) {
        if (o instanceof java.sql.Date d) return d.toLocalDate();
        if (o instanceof LocalDate d) return d;
        String s = o == null ? null : String.valueOf(o);
        return s == null || s.isBlank() ? null : LocalDate.parse(s.substring(0, Math.min(10, s.length())));
    }
    private record Resolution(String state, String validationStatus, String validationId, String reason, Map<String,Object> metrics) {}
}