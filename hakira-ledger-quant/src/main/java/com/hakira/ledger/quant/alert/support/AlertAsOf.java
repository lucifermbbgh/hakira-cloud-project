package com.hakira.ledger.quant.alert.support;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-03 B1：as-of 状态回放（取 created_at ≤ asOf 中 seq 最大的 disposition 的 state_after_json 快照）。 */
public final class AlertAsOf {
    private AlertAsOf() {}

    public static Map<String, Object> stateAt(Map<String, Object> alert, List<Map<String, Object>> dispositions,
                                               LocalDateTime asOf, ObjectMapper om) {
        if (asOf == null) return null;
        LocalDateTime created = AlertTime.toLdt(alert.get("createdAt"));
        if (created != null && created.isAfter(asOf)) return null;
        Map<String, Object> best = null;
        long bestSeq = Long.MIN_VALUE;
        if (dispositions != null) {
            for (Map<String, Object> d : dispositions) {
                LocalDateTime c = AlertTime.toLdt(d.get("createdAt"));
                if (c != null && c.isAfter(asOf)) continue;
                long seq = num(d.get("seq"));
                if (best == null || seq > bestSeq) { best = d; bestSeq = seq; }
            }
        }
        if (best == null) return openState(alert);
        Map<String, Object> snap = AlertJson.asMap(best.get("stateAfterJson"), om);
        return snap == null ? openState(alert) : snap;
    }

    /** 无 disposition 时：alert.created_at ≤ asOf 即视为 OPEN（其余未知字段保持空）。 */
    public static Map<String, Object> openState(Map<String, Object> alert) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("status", "OPEN");
        s.put("owner", null);
        s.put("dueAt", alert == null ? null : alert.get("dueAt"));
        s.put("escalated", false);
        s.put("escalatedAt", null);
        s.put("reopenCount", 0);
        s.put("pendingReview", null);
        s.put("closed", null);
        s.put("suppressedUntil", null);
        s.put("statusChangedAt", alert == null ? null : alert.get("statusChangedAt"));
        return s;
    }

    public static boolean overdue(String status, Object dueAt, LocalDateTime at) {
        if (AlertStatus.isTerminal(status) || at == null) return false;
        LocalDateTime due = AlertTime.toLdt(dueAt);
        return due != null && at.isAfter(due);
    }

    public static long num(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v == null) return 0L;
        try { return Long.parseLong(String.valueOf(v)); } catch (Exception e) { return 0L; }
    }
}
