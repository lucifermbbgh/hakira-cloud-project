package com.hakira.ledger.spark.b3;

import java.time.LocalDate;
import java.util.Map;

/** 一条全量审计命中（subjectId 为裸值，不带 TYPE: 前缀）。 */
public record AuditFinding(String ruleCode, String ruleVersion, String ruleName, String severity,
                           String deliveryClass, String subjectType, String subjectId,
                           LocalDate entityDate, String detail, Map<String, Object> evidence) {
    public String uniqueKey() {
        return ruleCode + "|" + ruleVersion + "|" + subjectType + "|" + subjectId;
    }
}
