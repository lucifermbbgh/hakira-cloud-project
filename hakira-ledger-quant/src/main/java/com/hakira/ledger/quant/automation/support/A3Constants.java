package com.hakira.ledger.quant.automation.support;

import java.util.List;

/** PHASE3-10 A3 常量。 */
public final class A3Constants {
    private A3Constants() {}
    public static final List<String> STAGES_NORMAL = List.of(
            "GUARD", "EXECUTE_ORDERS", "REVIEW", "METRIC", "RULE_RUN", "DECISION_CREATE",
            "AUTO_CONFIRM", "ORDER_CREATE", "EVALUATION", "ANCHOR", "CHAIN_VERIFY");
    public static final List<String> STAGES_BACKFILL = List.of(
            "GUARD", "METRIC", "RULE_RUN", "DECISION_CREATE", "EVALUATION", "CHAIN_VERIFY");
    public static final String MODE_NORMAL = "NORMAL";
    public static final String MODE_BACKFILL = "BACKFILL";
    public static final String SYSTEM_DAILY = "system:a3-daily";
    public static final String SYSTEM_AUTO_CONFIRM = "system:a3-auto-confirm";
    public static final String ENGINE_VERSION = "A3_ORCH_V1";
    public static final String SCHEMA_ATTEMPT = "a3-attempt-v1";
    public static final String SCHEMA_DEF = "a3-daily-def-v1";
    public static final String SCHEMA_REPLAY = "a3-chain-replay-v1";
    public static final String RUN_PENDING = "PENDING";
    public static final String RUN_RUNNING = "RUNNING";
    public static final String RUN_WAITING = "WAITING_CONFIRMATION";
    public static final String RUN_SUCCESS = "SUCCESS";
    public static final String RUN_FAILED = "FAILED";
    public static final String RUN_CANCELLED = "CANCELLED";
    public static final String RUN_SKIPPED = "SKIPPED";
    public static final String RUN_EXPIRED = "EXPIRED";
    public static final String ACT_SUCESS = "SUCCESS";
    public static final String ACT_RUNNING = "RUNNING";
    public static final String ACT_FAILED = "FAILED";
    public static final String ACT_SKIPPED = "SKIPPED";
    public static final String BACKFILL_LEDGER_PREFIX = "P3_A3_BACKFILL:";

    public static List<String> stages(String runMode) {
        return MODE_BACKFILL.equals(runMode) ? STAGES_BACKFILL : STAGES_NORMAL;
    }
}
