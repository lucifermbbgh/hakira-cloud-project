package com.hakira.ledger.flink.risk.model;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hakira.ledger.flink.risk.util.RiskJson;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/** PHASE3-03 B1 规则命中（所有时间为 DB datetime(3) 字符串，Asia/Shanghai）。 */
public class AlertHit implements Serializable {
    private static final long serialVersionUID = 1L;

    public String ruleCode;
    public String ruleVersion;
    public String severity;
    public String subjectType;
    public String subjectId;
    public String accountId;
    public String code;
    public String orderId;
    public String fillId;
    public String entryId;
    public String occurrenceKey;
    public String eventId;
    public List<String> sourceEventIds = new ArrayList<>();
    public String occurredAt;
    public String publishedAt;
    public String receivedAt;
    public String detectedAt;
    public String windowStart;
    public String windowEnd;
    public boolean lateArrival;
    public boolean isReplay;
    public String title;
    public String summary;
    public String expectedJson;
    public String actualJson;
    public String actualImpactJson;
    public String potentialImpactJson;
    public String observedJson;

    public AlertHit() {}

    public String dedupeKey() {
        return ruleCode + "@" + ruleVersion + "|" + subjectType + ":" + subjectId;
    }

    public AlertHit copy() {
        AlertHit h = new AlertHit();
        h.ruleCode = ruleCode; h.ruleVersion = ruleVersion; h.severity = severity;
        h.subjectType = subjectType; h.subjectId = subjectId; h.accountId = accountId; h.code = code;
        h.orderId = orderId; h.fillId = fillId; h.entryId = entryId; h.occurrenceKey = occurrenceKey;
        h.eventId = eventId; h.sourceEventIds = new ArrayList<>(sourceEventIds == null ? List.of() : sourceEventIds);
        h.occurredAt = occurredAt; h.publishedAt = publishedAt; h.receivedAt = receivedAt; h.detectedAt = detectedAt;
        h.windowStart = windowStart; h.windowEnd = windowEnd; h.lateArrival = lateArrival; h.isReplay = isReplay;
        h.title = title; h.summary = summary; h.expectedJson = expectedJson; h.actualJson = actualJson;
        h.actualImpactJson = actualImpactJson; h.potentialImpactJson = potentialImpactJson; h.observedJson = observedJson;
        return h;
    }

    /** Sets observed_json.suppressed=true (used for SUPPRESSED branch, including active alerts). */
    public void markSuppressed() {
        ObjectNode node = RiskJson.objectNode(observedJson);
        node.put("suppressed", true);
        observedJson = RiskJson.toJson(node);
    }
}
