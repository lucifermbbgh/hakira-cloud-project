package com.hakira.ledger.quant.automation.support;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/** A3 稳定 ID 生成。 */
public final class A3Ids {
    private A3Ids() {}
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter COMPACT = DateTimeFormatter.ofPattern("yyyyMMdd");

    public static String hex8() {
        byte[] b = new byte[4];
        RANDOM.nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    public static String pipelineId() { return "P3_A3_" + hex8().toUpperCase(); }
    public static String dailyRunId(LocalDate tradeDate) { return "QDR-" + tradeDate.format(COMPACT) + "-" + hex8(); }
    public static String ledgerForBackfill(String dailyRunId) { return A3Constants.BACKFILL_LEDGER_PREFIX + dailyRunId; }
    public static String runId(String dailyRunId, String stage) {
        return "QPR-" + dailyRunId.substring("QDR-".length()) + "-" + stage;
    }
    public static String attemptId(String dailyRunId, String stage, int attempt) {
        return "QPA-" + dailyRunId.substring("QDR-".length()) + "-" + stage + "-" + String.format("%04d", attempt);
    }
    public static String replayId(LocalDate tradeDate) { return "QCR-" + tradeDate.format(COMPACT) + "-" + hex8(); }
}
