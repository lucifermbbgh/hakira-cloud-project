package com.hakira.ledger.quant.alert;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** 测试夹具：模拟 AlertMapper/AlertDispositionMapper 返回的行（camelCase，LocalDateTime）。 */
public final class AlertFixtures {
    private AlertFixtures() {}

    public static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    public static Map<String, Object> alert(String id, String ruleCode, String severity, String status) {
        LocalDateTime now = LocalDateTime.of(2026, 12, 26, 14, 0, 0);
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("alertId", id);
        a.put("dedupeKey", ruleCode + "@1.0|TRADE_FILL:FILL-1");
        a.put("ruleCode", ruleCode);
        a.put("ruleVersion", "1.0");
        a.put("origin", "LIVE");
        a.put("hasLiveOccurrence", 1);
        a.put("cycleNo", 1);
        a.put("severity", severity);
        a.put("status", status);
        a.put("subjectType", "TRADE_FILL");
        a.put("subjectId", "FILL-1");
        a.put("accountId", "SIM-001");
        a.put("code", "600000");
        a.put("orderId", "ORD-1");
        a.put("fillId", "FILL-1");
        a.put("entryId", null);
        a.put("title", "大额成交：FILL-1");
        a.put("summary", "summary");
        a.put("expectedJson", "{\"threshold\":\"1000000\",\"comparator\":\">=\"}");
        a.put("actualJson", "{\"amount\":\"1200000.00\"}");
        a.put("actualImpactJson", "{\"type\":\"EXPOSURE\",\"amount\":\"1200000.00\"}");
        a.put("potentialImpactJson", null);
        a.put("firstSeenAt", now);
        a.put("firstEventAt", now.minusSeconds(1));
        a.put("firstPublishedAt", now.minusNanos(400_000_000L));
        a.put("firstReceivedAt", now.minusNanos(200_000_000L));
        a.put("lastSeenAt", now);
        a.put("lastEventAt", now.minusSeconds(1));
        a.put("occurrenceCount", 1);
        a.put("reopenCount", 0);
        a.put("statusChangedAt", now);
        a.put("owner", null);
        a.put("dueAt", now.plusMinutes(30));
        a.put("escalated", 0);
        a.put("escalatedAt", null);
        a.put("pendingReviewBy", null);
        a.put("pendingReviewAt", null);
        a.put("pendingReviewAction", null);
        a.put("pendingReviewResult", null);
        a.put("pendingReviewReason", null);
        a.put("pendingReviewBasis", null);
        a.put("pendingReviewDuplicateOf", null);
        a.put("pendingReviewFromStatus", null);
        a.put("reviewer", null);
        a.put("reviewedAt", null);
        a.put("reviewNote", null);
        a.put("closeResult", null);
        a.put("closeReason", null);
        a.put("closeBasis", null);
        a.put("closedBy", null);
        a.put("closedAt", null);
        a.put("suppressedUntil", null);
        a.put("dataCutoff", now.minusSeconds(1));
        a.put("evidenceAsOf", now.minusSeconds(1));
        a.put("lockVersion", 0);
        a.put("createdAt", now);
        a.put("updatedAt", now);
        return a;
    }

    public static Map<String, Object> rule(String code, String name, String severity, int secondReview) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("ruleCode", code);
        r.put("ruleVersion", "1.0");
        r.put("ruleName", name);
        r.put("family", "TRADE_FLOW");
        r.put("severity", severity);
        r.put("triggerType", "EVENT");
        r.put("subjectType", "TRADE_FILL");
        r.put("paramsJson", "{\"amountGte\":\"1000000\"}");
        r.put("windowJson", null);
        r.put("dedupeWindowMinutes", 60);
        r.put("reopenPolicy", "ACCUMULATE");
        r.put("dueMinutes", 1440);
        r.put("closeRequiresResult", 1);
        r.put("closeRequiresSecondReview", secondReview);
        r.put("legacyRuleCode", code);
        r.put("legacySuperseded", 0);
        r.put("enabled", 1);
        r.put("effectiveFrom", LocalDateTime.of(2026, 12, 26, 0, 0, 0));
        return r;
    }

    public static Map<String, Object> disposition(long seq, String dispositionId, String action, String from,
            String to, String stateAfterJson, LocalDateTime createdAt) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("seq", seq);
        d.put("dispositionId", dispositionId);
        d.put("alertId", "ALT-20261226140000-abcdef");
        d.put("alertType", "REALTIME_ALERT");
        d.put("action", action);
        d.put("fromStatus", from);
        d.put("toStatus", to);
        d.put("operator", "alice");
        d.put("requestId", "r-" + seq);
        d.put("overrideFlag", 0);
        d.put("stateAfterJson", stateAfterJson);
        d.put("createdAt", createdAt);
        return d;
    }

    public static Map<String, Object> occurrence(String occurrenceId, String eventId, LocalDateTime visibleAt) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("occurrenceId", occurrenceId);
        o.put("alertId", "ALT-20261226140000-abcdef");
        o.put("eventId", eventId);
        o.put("sourceEventIds", "[\"" + eventId + "\"]");
        o.put("occurredAt", visibleAt.minusSeconds(2));
        o.put("publishedAt", visibleAt.minusNanos(500_000_000L));
        o.put("receivedAt", visibleAt.minusNanos(300_000_000L));
        o.put("detectedAt", visibleAt.minusNanos(100_000_000L));
        o.put("visibleAt", visibleAt);
        o.put("lateArrival", 0);
        o.put("isReplay", 0);
        o.put("windowStart", null);
        o.put("windowEnd", null);
        o.put("observedJson", "{\"expected\":{},\"actual\":{},\"lookups\":[]}");
        return o;
    }
}
