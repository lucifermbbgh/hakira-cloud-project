package com.hakira.ledger.quant.research.r2.support;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** §9.1 TS detail contract: warnings/limitations always exist (空则 []), camelCase keys present. */
class R2DetailContractTest {
    private static void hasAll(Map<String, Object> m, String... keys) {
        for (String k : keys) assertTrue(m.containsKey(k), "missing " + k);
    }
    private static void arrays(Map<String, Object> m) {
        assertTrue(m.get("warnings") instanceof List);
        assertTrue(m.get("limitations") instanceof List);
    }

    @Test
    void panelDetailHasTsFieldsAndArrays() {
        Map<String, Object> v = R2Views.panel(Map.of("panel_id", "FP1"));
        hasAll(v, "panelId", "metricCode", "metricVersion", "definitionHash", "datasetVersionId", "universeSnapshotId",
                "dateFrom", "dateTo", "engineVersion", "inputChecksum", "universeSize", "tradeDayCount", "rowCount",
                "okCount", "missingCount", "invalidCount", "anomalyCount", "coverageRatio", "missingReasons", "stats",
                "warnings", "limitations", "status", "errorCode", "errorMsg", "createdBy", "createdAt", "startedAt", "finishedAt");
        arrays(v);
    }

    @Test
    void validationDetailHasTsFieldsAndArrays() {
        Map<String, Object> v = R2Views.validation(Map.of("validation_id", "VL1"));
        hasAll(v, "validationId", "panelId", "metricCode", "metricVersion", "definitionHash", "datasetVersionId",
                "universeSnapshotId", "dateFrom", "dateTo", "horizons", "quantileCount", "minObs", "minDates",
                "forwardReturnMethod", "engineVersion", "inputChecksum", "sampleStatus", "warnings", "limitations",
                "status", "errorCode", "errorMsg", "reproduceOf", "resultHash", "createdBy", "createdAt", "startedAt", "finishedAt");
        arrays(v);
        @SuppressWarnings("unchecked") List<String> l = (List<String>) v.get("limitations");
        assertTrue(l.contains("FACTOR_VALIDATION_DESCRIPTIVE_ONLY"));
    }

    @Test
    void correlationDetailHasTsFieldsAndArrays() {
        Map<String, Object> v = R2Views.correlation(Map.of("correlation_id", "FC1"));
        hasAll(v, "correlationId", "panelAId", "panelBId", "metricA", "metricB", "datasetVersionId", "universeSnapshotId",
                "dateFrom", "dateTo", "method", "minObs", "minDates", "engineVersion", "inputChecksum", "nDates", "nObs",
                "meanCorr", "stdCorr", "minCorr", "maxCorr", "positiveRatio", "sampleStatus", "daily", "warnings", "limitations",
                "status", "errorCode", "resultHash");
        arrays(v);
    }

    @Test
    void backtestDetailHasTsFieldsAndArrays() {
        Map<String, Object> v = R2Views.backtest(Map.of("backtest_id", "BT1"));
        hasAll(v, "backtestId", "status", "strategyVersionId", "datasetVersionId", "universeSnapshotId", "factorPanelIds",
                "startDate", "endDate", "benchmark", "initialPortfolioState", "initialEquity", "participationRate", "feeModel",
                "executionPolicy", "orderType", "tif", "engineVersion", "inputChecksum", "metrics", "warnings", "limitations",
                "reproduceOf", "resultHash", "errorCode", "createdBy", "createdAt", "startedAt", "finishedAt");
        arrays(v);
    }

    @Test
    void experimentDetailHasTsFieldsAndArrays() {
        Map<String, Object> v = R2Views.experiment(Map.of("experiment_id", "E1"), 0);
        hasAll(v, "experimentId", "experimentGroupId", "versionNo", "previousExperimentId", "status", "schemaVersion",
                "title", "hypothesis", "falsificationCondition", "primaryMetric", "successCriteria", "minSamples", "sampleUnit",
                "windowStartDate", "windowEndDate", "datasetVersionId", "universeSnapshotId", "strategyVersionId",
                "backtestRunId", "benchmark", "spec", "definitionHash", "registeredBy", "registeredAt", "warnings", "limitations",
                "linkedDecisionCount");
        arrays(v);
    }
}
