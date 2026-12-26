package com.hakira.ledger.flink.risk.rule;

import com.hakira.ledger.flink.risk.model.AlertRuleSpec;

import java.io.Serializable;

/**
 * 去重/重开/抑制判定（纯函数，§4.9）。抑制优先于一切（含已有活跃告警）；
 * now 用处理时间（可见时间），比较 latest.last_seen_at；边界 <= 视为去重窗口内。
 */
public final class DedupePlanner {
    private DedupePlanner() {}

    public enum Kind { NEW, ACCUMULATE_ACTIVE, ACCUMULATE_TERMINAL, REOPEN, SUPPRESSED }

    public static class Latest implements Serializable {
        public String alertId;
        public String status;
        public int cycleNo;
        public long lastSeenMs;
        public int occurrenceCount;
        public int reopenCount;
        public boolean hasLiveOccurrence;

        public Latest() {}

        public Latest(String alertId, String status, int cycleNo, long lastSeenMs, int occurrenceCount, int reopenCount) {
            this.alertId = alertId;
            this.status = status;
            this.cycleNo = cycleNo;
            this.lastSeenMs = lastSeenMs;
            this.occurrenceCount = occurrenceCount;
            this.reopenCount = reopenCount;
        }
    }

    public static class Suppression implements Serializable {
        public String suppressionId;
        public long suppressedUntilMs;

        public Suppression() {}

        public Suppression(String suppressionId, long suppressedUntilMs) {
            this.suppressionId = suppressionId;
            this.suppressedUntilMs = suppressedUntilMs;
        }
    }

    public static class Decision implements Serializable {
        public Kind kind;
        public String alertId;
        public int cycleNo;
        public int nextOccurrenceCount;
        public int nextReopenCount;
        public String previousStatus;

        public Decision(Kind kind, String alertId, int cycleNo, int nextOccurrenceCount, int nextReopenCount, String previousStatus) {
            this.kind = kind;
            this.alertId = alertId;
            this.cycleNo = cycleNo;
            this.nextOccurrenceCount = nextOccurrenceCount;
            this.nextReopenCount = nextReopenCount;
            this.previousStatus = previousStatus;
        }
    }

    public static boolean isTerminal(String status) {
        return "RESOLVED".equals(status) || "FALSE_POSITIVE".equals(status)
                || "DUPLICATE".equals(status) || "OVERRIDDEN".equals(status);
    }

    public static Decision decide(Latest latest, Suppression suppression, AlertRuleSpec rule, long nowMs) {
        if (suppression != null && latest != null) {
            return new Decision(Kind.SUPPRESSED, latest.alertId, latest.cycleNo,
                    latest.occurrenceCount + 1, latest.reopenCount, latest.status);
        }
        long windowMs = rule.dedupeWindowMinutes * 60_000L;
        if (latest != null && latest.status != null && !isTerminal(latest.status)) {
            return new Decision(Kind.ACCUMULATE_ACTIVE, latest.alertId, latest.cycleNo,
                    latest.occurrenceCount + 1, latest.reopenCount, latest.status);
        }
        if (latest != null && nowMs - latest.lastSeenMs <= windowMs) {
            if ("REOPEN".equals(rule.reopenPolicy)) {
                return new Decision(Kind.REOPEN, latest.alertId, latest.cycleNo,
                        latest.occurrenceCount + 1, latest.reopenCount + 1, latest.status);
            }
            return new Decision(Kind.ACCUMULATE_TERMINAL, latest.alertId, latest.cycleNo,
                    latest.occurrenceCount + 1, latest.reopenCount, latest.status);
        }
        int cycleNo = latest == null ? 1 : latest.cycleNo + 1;
        return new Decision(Kind.NEW, null, cycleNo, 1, 0, null);
    }
}
