package com.hakira.ledger.flink.market.rule;

import com.hakira.ledger.flink.job.FlinkTime;

import java.io.Serializable;
import java.time.Instant;
import java.time.LocalDate;

/** §5.7 桶：按 quoteTime 的上海自然日与 dedupe_window_minutes 划分；occurrenceKey = rule@ver|QB:subject:startEpochSec。 */
public final class MarketBucketKey {
    private MarketBucketKey() {}

    public static class Bucket implements Serializable {
        private static final long serialVersionUID = 1L;
        public long startEpochSec;
        public long endEpochSec;
        public String startDb;
        public String endDb;
        public int minutes;
    }

    public static Bucket bucket(long quoteTimeEpochMs, int dedupeWindowMinutes) {
        if (dedupeWindowMinutes <= 0) throw new IllegalArgumentException("dedupeWindowMinutes must be > 0");
        LocalDate day = Instant.ofEpochMilli(quoteTimeEpochMs).atZone(FlinkTime.SHANGHAI).toLocalDate();
        long dayStartMs = day.atStartOfDay(FlinkTime.SHANGHAI).toInstant().toEpochMilli();
        long bucketMs = dedupeWindowMinutes * 60_000L;
        long elapsed = quoteTimeEpochMs - dayStartMs;
        long startMs = dayStartMs + Math.floorDiv(elapsed, bucketMs) * bucketMs;
        long endMs = startMs + bucketMs;
        Bucket b = new Bucket();
        b.startEpochSec = startMs / 1000L;
        b.endEpochSec = endMs / 1000L;
        b.startDb = FlinkTime.formatEpochMs(startMs);
        b.endDb = FlinkTime.formatEpochMs(endMs);
        b.minutes = dedupeWindowMinutes;
        return b;
    }

    public static String occurrenceKey(String ruleCode, String ruleVersion, String subjectId, long bucketStartEpochSec) {
        return ruleCode + "@" + ruleVersion + "|QB:" + subjectId + ":" + bucketStartEpochSec;
    }
}
