package com.hakira.ledger.flink.market.metrics;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;

import java.io.Serializable;

/**
 * B2 自有 metrics_json 键（§4.8）；与 B1 RiskMetrics 的 ruleHits、alerts 系列、output_count、duplicate_count 互不冲突。
 * 每 20 操作或 1s flush；checkpoint 时由所属算子调用 flush。
 */
public class MarketMetrics implements Serializable {
    private static final long serialVersionUID = 1L;
    public static final int FLUSH_EVERY = 20;
    public static final long FLUSH_INTERVAL_MS = 1000L;

    private long dInput, dDlq, dCanonicalInserted, dCanonicalDuplicates, dSnapshotsStored, dSnapshotDuplicates;
    private long dQuotesSeen, dQuotesStale, dQuotesOutOfScope, dQuotesEvaluated, dEvalSkips;
    private long dAnnouncementsSeen, dAnnouncementsNew, dAnnouncementsRevised, dAnnouncementsDuplicate;
    private long dAnnouncementLinksCreated, dPendingReviewCreated;
    private transient long pendingOps = 0L;
    private transient long lastFlushMs = 0L;

    public void recordInput() { dInput++; pendingOps++; }
    public void recordDlq() { dDlq++; pendingOps++; }
    public void recordCanonicalInserted() { dCanonicalInserted++; pendingOps++; }
    public void recordCanonicalDuplicate() { dCanonicalDuplicates++; pendingOps++; }
    public void recordSnapshotStored() { dSnapshotsStored++; pendingOps++; }
    public void recordSnapshotDuplicate() { dSnapshotDuplicates++; pendingOps++; }
    public void recordQuotesSeen() { dQuotesSeen++; pendingOps++; }
    public void recordQuoteStale() { dQuotesStale++; pendingOps++; }
    public void recordQuoteOutOfScope() { dQuotesOutOfScope++; pendingOps++; }
    public void recordQuoteEvaluated() { dQuotesEvaluated++; pendingOps++; }
    public void recordEvalSkip() { dEvalSkips++; pendingOps++; }
    public void recordAnnouncementSeen() { dAnnouncementsSeen++; pendingOps++; }
    public void recordAnnouncementNew() { dAnnouncementsNew++; pendingOps++; }
    public void recordAnnouncementRevised() { dAnnouncementsRevised++; pendingOps++; }
    public void recordAnnouncementDuplicate() { dAnnouncementsDuplicate++; pendingOps++; }
    public void recordAnnouncementLinkCreated() { dAnnouncementLinksCreated++; pendingOps++; }
    public void recordPendingReviewCreated() { dPendingReviewCreated++; pendingOps++; }

    public boolean hasPending() { return pendingOps > 0; }
    public long pendingInput() { return dInput; }
    public long pendingDlq() { return dDlq; }
    public long pendingCanonicalInserted() { return dCanonicalInserted; }
    public long pendingCanonicalDuplicates() { return dCanonicalDuplicates; }
    public long pendingSnapshotsStored() { return dSnapshotsStored; }
    public long pendingSnapshotDuplicates() { return dSnapshotDuplicates; }
    public long pendingQuotesSeen() { return dQuotesSeen; }
    public long pendingQuotesStale() { return dQuotesStale; }
    public long pendingQuotesOutOfScope() { return dQuotesOutOfScope; }
    public long pendingQuotesEvaluated() { return dQuotesEvaluated; }
    public long pendingEvalSkips() { return dEvalSkips; }
    public long pendingAnnouncementLinksCreated() { return dAnnouncementLinksCreated; }

    public boolean due(long nowMs) {
        return pendingOps >= FLUSH_EVERY || (pendingOps > 0 && nowMs - lastFlushMs >= FLUSH_INTERVAL_MS);
    }

    public void maybeFlush(RiskRunLedger ledger, long nowMs) {
        if (due(nowMs)) flush(ledger);
    }

    public void flush(RiskRunLedger ledger) {
        if (pendingOps <= 0) return;
        ledger.addCounts(dInput, 0, 0, 0, dDlq);
        inc(ledger, "$.canonicalInserted", dCanonicalInserted);
        inc(ledger, "$.canonicalDuplicates", dCanonicalDuplicates);
        inc(ledger, "$.snapshotsStored", dSnapshotsStored);
        inc(ledger, "$.snapshotDuplicates", dSnapshotDuplicates);
        inc(ledger, "$.quotesSeen", dQuotesSeen);
        inc(ledger, "$.quotesStale", dQuotesStale);
        inc(ledger, "$.quotesOutOfScope", dQuotesOutOfScope);
        inc(ledger, "$.quotesEvaluated", dQuotesEvaluated);
        inc(ledger, "$.evalSkips", dEvalSkips);
        inc(ledger, "$.announcementsSeen", dAnnouncementsSeen);
        inc(ledger, "$.announcementsNew", dAnnouncementsNew);
        inc(ledger, "$.announcementsRevised", dAnnouncementsRevised);
        inc(ledger, "$.announcementsDuplicate", dAnnouncementsDuplicate);
        inc(ledger, "$.announcementLinksCreated", dAnnouncementLinksCreated);
        inc(ledger, "$.pendingReviewCreated", dPendingReviewCreated);
        inc(ledger, "$.dlqCount", dDlq);
        ledger.mergeMetrics("{\"lastWriteAt\":\"" + FlinkTime.nowDb() + "\"}");
        dInput = dDlq = dCanonicalInserted = dCanonicalDuplicates = dSnapshotsStored = dSnapshotDuplicates = 0;
        dQuotesSeen = dQuotesStale = dQuotesOutOfScope = dQuotesEvaluated = dEvalSkips = 0;
        dAnnouncementsSeen = dAnnouncementsNew = dAnnouncementsRevised = dAnnouncementsDuplicate = 0;
        dAnnouncementLinksCreated = dPendingReviewCreated = 0;
        pendingOps = 0;
        lastFlushMs = System.currentTimeMillis();
    }

    private static void inc(RiskRunLedger ledger, String path, long delta) {
        if (delta != 0) ledger.incrementMetric(path, delta);
    }
}