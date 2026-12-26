package com.hakira.ledger.flink.risk.metrics;

import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 各算子自己的增量计数器（每 20 个操作或 1s flush 到 stream_job_run）。
 * 每个算子只写自己拥有的 metrics_json 键（JSON_SET 自增，避免互相覆盖）。
 */
public class RiskMetrics implements Serializable {
    private static final long serialVersionUID = 1L;
    public static final int FLUSH_EVERY = 20;
    public static final long FLUSH_INTERVAL_MS = 1000L;

    private long dInput, dOutput, dDuplicate, dLate, dDlq;
    private long dEvaluated, dInvalid, dLateSkip, dIdle, dCreated, dReopened, dAccumulated, dTruncated;
    private final Map<String, Long> dRuleHits = new LinkedHashMap<>();
    private transient long lastFlushMs = 0L;
    private transient long pendingOps = 0L;

    public void recordInput(boolean valid) {
        dInput++;
        if (!valid) { dInvalid++; dDlq++; }
        pendingOps++;
    }

    public void recordEvaluated() { dEvaluated++; pendingOps++; }

    public void recordLate() { dLate++; pendingOps++; }

    public void recordSkip(String reasonCode) {
        dDlq++;
        if ("LATE_AFTER_WINDOW_CLOSED".equals(reasonCode)) dLateSkip++;
        pendingOps++;
    }

    public void recordDuplicate() { dDuplicate++; pendingOps++; }

    public void recordOutput() { dOutput++; pendingOps++; }

    public void recordCreated() { dCreated++; pendingOps++; }

    public void recordReopened() { dReopened++; pendingOps++; }

    public void recordAccumulated() { dAccumulated++; pendingOps++; }

    public void recordIdleAdvance() { dIdle++; pendingOps++; }

    public void recordRuleHit(String ruleCode) {
        dRuleHits.merge(ruleCode, 1L, Long::sum);
        pendingOps++;
    }

    public void recordTruncated() { dTruncated++; pendingOps++; }

    public boolean hasPending() {
        return pendingOps > 0 || dRuleHits.values().stream().anyMatch(v -> v != 0);
    }

    public boolean due(long nowMs) {
        return pendingOps >= FLUSH_EVERY || (pendingOps > 0 && nowMs - lastFlushMs >= FLUSH_INTERVAL_MS);
    }

    public void maybeFlush(RiskRunLedger ledger, long nowMs) {
        if (due(nowMs)) flush(ledger);
    }

    public void flush(RiskRunLedger ledger) {
        if (!hasPending()) return;
        ledger.addCounts(dInput, dOutput, dDuplicate, dLate, dDlq);
        inc(ledger, "$.evaluatedCount", dEvaluated);
        inc(ledger, "$.invalidCount", dInvalid);
        inc(ledger, "$.lateSkipCount", dLateSkip);
        inc(ledger, "$.watermarkIdleAdvances", dIdle);
        inc(ledger, "$.alertsCreated", dCreated);
        inc(ledger, "$.alertsReopened", dReopened);
        inc(ledger, "$.alertsAccumulated", dAccumulated);
        inc(ledger, "$.seenEventIdsTruncated", dTruncated);
        for (Map.Entry<String, Long> en : dRuleHits.entrySet()) {
            if (en.getValue() != null && en.getValue() != 0) ledger.incrementRuleHit(en.getKey(), en.getValue());
        }
        dInput = dOutput = dDuplicate = dLate = dDlq = 0;
        dEvaluated = dInvalid = dLateSkip = dIdle = dCreated = dReopened = dAccumulated = dTruncated = 0;
        dRuleHits.clear();
        pendingOps = 0;
        lastFlushMs = System.currentTimeMillis();
    }

    private static void inc(RiskRunLedger ledger, String path, long delta) {
        if (delta != 0) ledger.incrementMetric(path, delta);
    }
}
