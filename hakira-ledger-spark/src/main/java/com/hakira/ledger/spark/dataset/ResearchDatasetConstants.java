package com.hakira.ledger.spark.dataset;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/** PHASE3-07 DatasetVersion 构建固定口径（详设 v1.2 §4）。 */
public final class ResearchDatasetConstants {
    private ResearchDatasetConstants() {}

    public static final String PIPELINE_DEFINITION_ID = "P3_R1_RESEARCH_DATA";
    public static final String STAGE = "DATASET_BUILD";
    public static final String JOB_CODE = "RESEARCH_DATASET_BUILD";
    public static final String DATASET_CODE = "MARKET_DAILY_STOCK";
    public static final String DATASET_SCOPE = "CN_A_SHARE_STOCK";
    public static final String CHECKSUM_VERSION = "RESEARCH_DATASET_V1";
    public static final String COMPONENT_CHECKSUM_VERSION = "RESEARCH_DS_COMPONENT_V1";
    public static final String ENGINE_VERSION = "p3-07-dataset-v1";
    public static final String SOURCE = "market_daily_bar+market_calendar+market_index_bar";
    public static final String SOURCE_BASIS = "PUBLIC_POC_MARKET_DATA";
    public static final String SOURCE_NOTE = "public POC market data; not claimed official";
    public static final String TYPE_DAILY_BAR = "MARKET_DAILY_BAR";
    public static final String TYPE_CALENDAR = "MARKET_CALENDAR";
    public static final String TYPE_INDEX_BAR = "MARKET_INDEX_BAR";
    public static final String COVERAGE_KEY = "MARKET_DAILY_BAR";
    public static final String REFERENCE_BASIS = "CURRENT_INSTRUMENT_TABLE_SURVIVORSHIP_BIASED";
    public static final String COVERAGE_ASOF_NOTE = "coverage vs current instrument table, not historical listing count";

    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_FAILED = "FAILED";
    public static final String ERROR_AS_OF_NOT_TRADING_DAY = "AS_OF_NOT_TRADING_DAY";
    public static final String ERROR_TRADE_DATE_IN_FUTURE = "TRADE_DATE_IN_FUTURE";
    public static final String ERROR_CALENDAR_NOT_COVERED = "CALENDAR_NOT_COVERED";
    public static final String ERROR_QUALITY_GATE_FAILED = "QUALITY_GATE_FAILED";
    public static final String ERROR_ORPHANED_ATTEMPT = "ORPHANED_ATTEMPT";
    public static final String ERROR_SPARK_JOB_FAILED = "SPARK_JOB_FAILED";

    public static final LocalDate DEFAULT_FROM = LocalDate.of(2018, 1, 2);
    private static final DateTimeFormatter YMD = DateTimeFormatter.ofPattern("yyyyMMdd");

    public static String lockName(LocalDate asOf) {
        return "hakira:research:dataset:" + asOf;
    }

    public static String runId(LocalDate asOf) {
        return "QPR-" + asOf.format(YMD) + "-" + STAGE;
    }

    public static String runKey(LocalDate asOf) {
        return PIPELINE_DEFINITION_ID + "|" + asOf + "|" + STAGE;
    }

    public static String attemptId(LocalDate asOf, int attempt) {
        return String.format(java.util.Locale.ROOT, "QPA-%s-%s-%04d", asOf.format(YMD), STAGE, attempt);
    }

    public static String datasetVersionId(LocalDate asOf, int versionNo) {
        return String.format(java.util.Locale.ROOT, "DSV-%s-%04d", asOf.format(YMD), versionNo);
    }

    public static String sourceTable(String componentType) {
        switch (componentType) {
            case TYPE_DAILY_BAR: return "market_daily_bar";
            case TYPE_CALENDAR: return "market_calendar";
            case TYPE_INDEX_BAR: return "market_index_bar";
            default: throw new IllegalArgumentException("unknown component type: " + componentType);
        }
    }
}
