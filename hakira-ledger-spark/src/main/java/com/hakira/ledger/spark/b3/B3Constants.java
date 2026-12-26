package com.hakira.ledger.spark.b3;

/** PHASE3-05 B3-lite 公共常量（v1.1）。 */
public final class B3Constants {
    private B3Constants() {}

    public static final String PIPELINE_DEFINITION_ID = "P3_B3_DAILY_LITE";
    public static final String STAGE_AUDIT_FULL = "AUDIT_FULL";
    public static final String STAGE_MARKET_QUALITY = "MARKET_QUALITY_SNAPSHOT";
    public static final String STAGE_RECONCILE = "RECONCILE_STREAM_BATCH";

    public static final String ENGINE_VERSION = "phase3-05-v1.1.0";
    public static final String RULE_CATALOG_VERSION = "FULL_AUDIT_1.0";
    public static final String MARKET_DATASET = "MARKET_QUOTE_DAILY";
    public static final String MARKET_SNAPSHOT_TYPE = "MARKET_QUOTE_DAILY";
    public static final String CHECKSUM_VERSION = "MARKET_QUOTE_DAILY_CHECKSUM_V2";
    public static final String QUALITY_RULES_VERSION = "MARKET_QUOTE_DAILY_QUALITY_V1";
    public static final String SELECTION_RULE = "quote_time_desc_visible_at_desc_event_id_desc";
    public static final String MARKET_JOB_CODE = "DAILY_MARKET_QUALITY";
    public static final String SOURCE_KEY_QUOTE = "EASTMONEY_PUSH2_QUOTE";
    public static final String SOURCE_SCOPE = "WATCH";
    public static final String STREAM_RISK_JOB_CODE = "STREAM_RISK_REVIEW";

    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_SKIPPED = "SKIPPED";

    public static final String ERROR_CALENDAR_NOT_COVERED = "CALENDAR_NOT_COVERED";
    public static final String ERROR_TRADE_DATE_IN_FUTURE = "TRADE_DATE_IN_FUTURE";
    public static final String ERROR_NON_TRADING_DAY = "NON_TRADING_DAY";
    public static final String ERROR_WATCH_SCOPE_EMPTY = "WATCH_SCOPE_EMPTY";
    public static final String ERROR_QUALITY_GATE_FAILED = "QUALITY_GATE_FAILED";
    public static final String ERROR_SNAPSHOT_ASOF_FAILED = "SNAPSHOT_ASOF_FAILED";
    public static final String ERROR_SNAPSHOT_SCOPE_CHANGED = "SNAPSHOT_SCOPE_CHANGED";
    public static final String ERROR_SPARK_JOB_FAILED = "SPARK_JOB_FAILED";
    public static final String ERROR_ORPHANED_ATTEMPT = "ORPHANED_ATTEMPT";
    public static final String ERROR_AUDIT_PREREQUISITE_MISSING = "AUDIT_PREREQUISITE_MISSING";
    public static final String ERROR_AUDIT_PREREQUISITE_NOT_SUCCESS = "AUDIT_PREREQUISITE_NOT_SUCCESS";
    public static final String ERROR_RULE_VERSION_MISMATCH = "RULE_VERSION_MISMATCH";
}
