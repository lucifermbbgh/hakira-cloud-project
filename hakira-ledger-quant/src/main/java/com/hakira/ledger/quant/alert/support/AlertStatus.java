package com.hakira.ledger.quant.alert.support;

import java.util.List;
import java.util.Set;

/** PHASE3-03 B1：告警状态集合、终态判定与严重级别排序。 */
public final class AlertStatus {
    private AlertStatus() {}

    public static final Set<String> TERMINAL = Set.of("RESOLVED", "FALSE_POSITIVE", "DUPLICATE", "OVERRIDDEN");
    public static final Set<String> NON_TERMINAL = Set.of("OPEN", "ACKNOWLEDGED", "IN_PROGRESS", "PENDING_REVIEW");
    public static final Set<String> ALL = Set.of("OPEN", "ACKNOWLEDGED", "IN_PROGRESS", "PENDING_REVIEW",
            "RESOLVED", "FALSE_POSITIVE", "DUPLICATE", "OVERRIDDEN");
    public static final Set<String> SEVERITIES = Set.of("CRITICAL", "HIGH", "MEDIUM", "LOW");
    public static final List<String> SEVERITY_ORDER = List.of("CRITICAL", "HIGH", "MEDIUM", "LOW");
    public static final Set<String> CLOSE_RESULTS = Set.of("RESOLVED", "FALSE_POSITIVE", "DUPLICATE", "OVERRIDDEN");

    public static boolean isTerminal(String status) { return status != null && TERMINAL.contains(status); }
    public static boolean isNonTerminal(String status) { return status != null && !TERMINAL.contains(status); }
    public static int severityRank(String severity) {
        int i = SEVERITY_ORDER.indexOf(severity);
        return i < 0 ? SEVERITY_ORDER.size() : i;
    }
    public static boolean isHighRisk(String severity) {
        return "HIGH".equals(severity) || "CRITICAL".equals(severity);
    }
}
