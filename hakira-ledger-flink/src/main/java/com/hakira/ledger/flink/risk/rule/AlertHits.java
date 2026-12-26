package com.hakira.ledger.flink.risk.rule;

import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.util.RiskJson;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** AlertHit 构造与 key/JSON 组装工具。 */
public final class AlertHits {
    private AlertHits() {}

    public static String dedupeKey(AlertRuleSpec rule, String subjectId) {
        return rule.ruleCode + "@" + rule.ruleVersion + "|" + rule.subjectType + ":" + subjectId;
    }

    public static String evtOccurrenceKey(AlertRuleSpec rule, String eventId) {
        return rule.ruleCode + "@" + rule.ruleVersion + "|EVT:" + eventId;
    }

    public static String timerOccurrenceKey(AlertRuleSpec rule, String eventId) {
        return rule.ruleCode + "@" + rule.ruleVersion + "|TIMER:" + eventId;
    }

    public static String winOccurrenceKey(AlertRuleSpec rule, String subjectId, String windowKey) {
        return rule.ruleCode + "@" + rule.ruleVersion + "|WIN:" + subjectId + ":" + windowKey;
    }

    public static Map<String, Object> lookup(String table, String key, String observedAt, Map<String, Object> values) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("table", table);
        m.put("key", key);
        m.put("observedAt", observedAt);
        m.put("values", values);
        return m;
    }

    public static Map<String, Object> impact(String type, String amount, String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", type);
        m.put("amount", amount);
        m.put("currency", "CNY");
        m.put("description", description);
        return m;
    }

    public static AlertHit build(AlertRuleSpec rule, NormalizedEvent e, long detectedAtMs,
                                 String subjectId, String occurrenceKey,
                                 Map<String, Object> expected, Map<String, Object> actual,
                                 List<Map<String, Object>> lookups, Map<String, Object> window,
                                 Map<String, Object> actualImpact, Map<String, Object> potentialImpact,
                                 String title, String summary,
                                 String accountId, String code, String orderId, String fillId, String entryId) {
        AlertHit h = new AlertHit();
        h.ruleCode = rule.ruleCode;
        h.ruleVersion = rule.ruleVersion;
        h.severity = rule.severity;
        h.subjectType = rule.subjectType;
        h.subjectId = subjectId;
        h.accountId = accountId;
        h.code = code;
        h.orderId = orderId;
        h.fillId = fillId;
        h.entryId = entryId;
        h.occurrenceKey = occurrenceKey;
        h.eventId = e == null ? null : e.eventId;
        h.sourceEventIds = new ArrayList<>();
        if (e != null && e.eventId != null) h.sourceEventIds.add(e.eventId);
        h.occurredAt = e == null ? null : e.occurredAt;
        h.publishedAt = e == null ? null : e.publishedAt;
        h.receivedAt = e == null ? null : e.receivedAt;
        h.detectedAt = com.hakira.ledger.flink.job.FlinkTime.formatEpochMs(detectedAtMs);
        h.lateArrival = e != null && e.lateArrival;
        h.isReplay = e != null && e.replay;
        h.title = RiskJson.truncate(title, 256);
        h.summary = RiskJson.truncate(summary, 1000);
        h.expectedJson = expected == null ? null : RiskJson.toJson(expected);
        h.actualJson = actual == null ? null : RiskJson.toJson(actual);
        h.actualImpactJson = actualImpact == null ? null : RiskJson.toJson(actualImpact);
        h.potentialImpactJson = potentialImpact == null ? null : RiskJson.toJson(potentialImpact);
        Map<String, Object> observed = new LinkedHashMap<>();
        observed.put("expected", expected);
        observed.put("actual", actual);
        observed.put("lookups", lookups == null ? new ArrayList<>() : lookups);
        observed.put("window", window);
        h.observedJson = RiskJson.toJson(observed);
        return h;
    }
}
