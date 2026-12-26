package com.hakira.ledger.quant.alert.support;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 将 JdbcTemplate 行中的时间列统一为 LocalDateTime，便于 as-of / 比较 / 格式化。 */
public final class AlertRows {
    private AlertRows() {}

    public static final List<String> TIME_KEYS = List.of("dueAt", "escalatedAt", "firstSeenAt", "firstEventAt",
            "firstPublishedAt", "firstReceivedAt", "lastSeenAt", "lastEventAt", "statusChangedAt",
            "pendingReviewAt", "reviewedAt", "closedAt", "suppressedUntil", "dataCutoff", "evidenceAsOf",
            "createdAt", "updatedAt", "occurredAt", "publishedAt", "receivedAt", "detectedAt",
            "visibleAt", "windowStart", "windowEnd", "minVisibleAt", "maxDetectedAt", "revokedAt",
            "createdTime", "suppressedFrom");

    public static Map<String, Object> normalize(Map<String, Object> row) {
        if (row == null) return null;
        Map<String, Object> out = new LinkedHashMap<>(row);
        for (String k : TIME_KEYS) {
            if (out.containsKey(k) && out.get(k) != null && !(out.get(k) instanceof java.time.LocalDateTime)) {
                out.put(k, AlertTime.toLdt(out.get(k)));
            }
        }
        return out;
    }

    public static String str(Object v) { return v == null ? null : String.valueOf(v); }

    public static boolean bool(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.intValue() != 0;
        return "true".equalsIgnoreCase(String.valueOf(v)) || "1".equals(String.valueOf(v));
    }

    public static int intVal(Object v) {
        if (v instanceof Number n) return n.intValue();
        if (v == null) return 0;
        try { return Integer.parseInt(String.valueOf(v)); } catch (Exception e) { return 0; }
    }

    public static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
