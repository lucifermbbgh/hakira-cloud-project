package com.hakira.ledger.spark.job;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** B0 日终 5 条质量规则：只依赖 (T, asOf) 与 as-of 切片（AS_OF_RANGE_VALID 的 now 容差 60s）。 */
public final class DailyQualityRules {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private DailyQualityRules() {}

    public static class QualityResult {
        public String ruleCode; public String severity; public String status; public String detail;
        public long checkedCount; public long failedCount;

        public QualityResult(String ruleCode, String severity, String status, long checkedCount, long failedCount, String detail) {
            this.ruleCode = ruleCode; this.severity = severity; this.status = status;
            this.checkedCount = checkedCount; this.failedCount = failedCount; this.detail = detail;
        }
    }

    public static List<QualityResult> evaluate(long rowCount, long lateCount, long dlqOpen,
                                               boolean existingPublished, String existingChecksum, String checksum,
                                               LocalDateTime asOf, LocalDate tradeDate, LocalDateTime now) {
        List<QualityResult> out = new ArrayList<>();
        boolean noEvents = rowCount == 0;
        out.add(new QualityResult("DAILY_HAS_EVENTS", "HIGH", noEvents ? "FAIL" : "PASS", 1, noEvents ? 1 : 0,
                "tradeDate=" + tradeDate + " rowCount=" + rowCount));
        boolean dlqFail = dlqOpen > 0;
        out.add(new QualityResult("DAILY_DLQ_OPEN", "HIGH", dlqFail ? "FAIL" : "PASS", 1, dlqFail ? 1 : 0,
                "asOf=" + asOf + " dlqOpen=" + dlqOpen));
        out.add(new QualityResult("DAILY_LATE_EVENTS", "MEDIUM", lateCount > 0 ? "WARN" : "PASS",
                rowCount, lateCount, "asOf=" + asOf + " lateCount=" + lateCount));
        boolean mismatch = existingPublished && existingChecksum != null && !existingChecksum.equals(checksum);
        out.add(new QualityResult("SNAPSHOT_CHECKSUM_REPRODUCIBLE", "HIGH", mismatch ? "FAIL" : "PASS", 1, mismatch ? 1 : 0,
                "existing=" + existingChecksum + " current=" + checksum));
        long asOfMs = asOf.atZone(SHANGHAI).toInstant().toEpochMilli();
        long nowMs = now.atZone(SHANGHAI).toInstant().toEpochMilli();
        long min = tradeDate.atStartOfDay().atZone(SHANGHAI).toInstant().toEpochMilli();
        boolean badRange = asOfMs < min || asOfMs > nowMs + 60000L;
        out.add(new QualityResult("AS_OF_RANGE_VALID", "HIGH", badRange ? "FAIL" : "PASS", 1, badRange ? 1 : 0,
                "asOf=" + asOf + " min=" + tradeDate + "T00:00 now=" + now + " toleranceMs=60000"));
        return out;
    }

    public static String overall(List<QualityResult> results) {
        boolean warn = false;
        for (QualityResult r : results) {
            if ("FAIL".equals(r.status)) return "FAIL";
            if ("WARN".equals(r.status)) warn = true;
        }
        return warn ? "WARN" : "PASS";
    }
}
