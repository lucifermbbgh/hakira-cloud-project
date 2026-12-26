package com.hakira.ledger.quant.b3.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.b3.mapper.B3DailyQueryMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class B3DailyQueryServiceTest extends SurefireWarmupBase {
    private B3DailyQueryMapper mapper;
    private B3DailyQueryService service;

    @BeforeEach
    void setUp() {
        mapper = mock(B3DailyQueryMapper.class);
        service = new B3DailyQueryService(mapper, new ObjectMapper());
    }

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static Timestamp ts(String s) { return Timestamp.valueOf(s); }

    private static Map<String, Object> att(String id, String status) {
        return row("attempt_id", id, "run_id", "QPR-20261225-RECONCILE_STREAM_BATCH", "stage", "RECONCILE_STREAM_BATCH",
                "trade_date", "2026-12-25", "attempt", 1, "status", status, "data_cutoff", ts("2026-12-25 18:05:00"),
                "started_at", ts("2026-12-25 18:05:00"), "finished_at", ts("2026-12-25 18:06:00"));
    }

    @Test
    void overviewMapsThreeStagesAndSummaries() {
        String t = "2026-12-25";
        String auditMetrics = "{\"observedAt\":\"2026-12-25T18:05:00.000+08:00\",\"ruleCount\":8,\"dailyAnomalyHits\":2,\"reconcileOnlyHits\":1,\"rules\":[{\"ruleCode\":\"COST_MISMATCH\",\"deliveryClass\":\"DAILY_ANOMALY\",\"hitCount\":2},{\"ruleCode\":\"BIG_AMOUNT\",\"deliveryClass\":\"RECONCILE_ONLY\",\"hitCount\":1}]}";
        String marketMetrics = "{\"asOf\":\"2026-12-25T18:00:00.000+08:00\",\"qualityOverall\":\"WARN\",\"snapshotId\":\"SNP-X\",\"selectedRowCount\":1,\"scopeCount\":2,\"missingCount\":1,\"snapshotReused\":true,\"scopeCapturedAt\":\"2026-12-25T18:05:00.000+08:00\"}";
        String recMetrics = "{\"overallStatus\":\"EXPLAINED\",\"diffCount\":1,\"explainedCount\":1,\"unexplainedCount\":0,\"reconciledAt\":\"2026-12-25T18:06:00.000+08:00\"}";
        when(mapper.latestRuns(t)).thenReturn(List.of(
                row("stage", "AUDIT_FULL", "run_id", "R1", "attempt_id", "A1", "attempt", 1, "status", "SUCCESS",
                        "data_cutoff", ts("2026-12-25 18:05:00"), "metrics_json", auditMetrics),
                row("stage", "MARKET_QUALITY_SNAPSHOT", "run_id", "R2", "attempt_id", "A2", "attempt", 1, "status", "SUCCESS",
                        "data_cutoff", ts("2026-12-25 18:00:00"), "metrics_json", marketMetrics, "output_snapshot_id", "SNP-X"),
                row("stage", "RECONCILE_STREAM_BATCH", "run_id", "R3", "attempt_id", "A3", "attempt", 1, "status", "SUCCESS",
                        "data_cutoff", ts("2026-12-25 18:05:00"), "metrics_json", recMetrics)));
        when(mapper.snapshot("SNP-X")).thenReturn(row("snapshot_id", "SNP-X", "status", "PUBLISHED",
                "source_refs_json", "{\"coverageScope\":\"WATCH_UNIVERSE\",\"notFullMarket\":true,\"isPoc\":true," +
                        "\"scopeCapturedAt\":\"2026-12-25T18:05:00.000+08:00\"}"));
        when(mapper.reconcileSummaries("A3")).thenReturn(List.of(row("rule_code", "BIG_AMOUNT", "rule_version", "1.0",
                "observed_at", ts("2026-12-25 18:05:00"), "audit_attempt_id", "AP-AUDIT", "run_id", "R3",
                "batch_count", 2, "stream_count", 2, "both_count", 2, "batch_only_count", 0, "stream_only_count", 0,
                "explained_count", 0, "unexplained_count", 0, "overall_status", "CONSISTENT")));

        Map<String, Object> d = service.overview(t);
        assertEquals(3, ((List<?>) d.get("stages")).size());
        @SuppressWarnings("unchecked") Map<String, Object> audit = (Map<String, Object>) d.get("audit");
        assertEquals(8, audit.get("ruleCount")); assertEquals(2, audit.get("dailyAnomalyCount"));
        assertEquals(1, audit.get("reconcileOnlyCount")); assertEquals(2, ((List<?>) audit.get("byRule")).size());
        @SuppressWarnings("unchecked") Map<String, Object> md = (Map<String, Object>) d.get("marketDaily");
        assertEquals("SNP-X", md.get("snapshotId")); assertEquals("PUBLISHED", md.get("status"));
        assertEquals("WARN", md.get("qualityStatus")); assertEquals("WATCH_UNIVERSE", md.get("coverageScope"));
        assertEquals(Boolean.TRUE, md.get("notFullMarket")); assertEquals("2026-12-25T18:05:00.000+08:00", md.get("scopeCapturedAt"));
        @SuppressWarnings("unchecked") Map<String, Object> rec = (Map<String, Object>) d.get("reconcile");
        assertEquals("EXPLAINED", rec.get("overallStatus")); assertEquals("AP-AUDIT", rec.get("auditAttemptId"));
        assertEquals(1, rec.get("diffCount")); assertEquals(1, ((List<?>) rec.get("rules")).size());
    }

    @Test
    void overviewWithoutRunsIsAllNotRun() {
        when(mapper.latestRuns("2026-12-25")).thenReturn(List.of());
        Map<String, Object> d = service.overview("2026-12-25");
        @SuppressWarnings("unchecked") List<Map<String, Object>> stages = (List<Map<String, Object>>) d.get("stages");
        assertEquals(3, stages.size()); assertTrue(stages.stream().allMatch(s -> "NOT_RUN".equals(s.get("status"))));
        assertNull(d.get("audit")); assertNull(d.get("marketDaily")); assertNull(d.get("reconcile"));
    }

    @Test
    void findingsUseBareSubjectIdAndEmptyState() {
        String t = "2026-12-25";
        when(mapper.latestAttempt(t, "AUDIT_FULL")).thenReturn(att("AUD", "SUCCESS"));
        when(mapper.findings("AUD", null, null, 20, 0)).thenReturn(List.of(row(
                "finding_id", 7L, "run_id", "QPR", "attempt_id", "AUD", "trade_date", java.sql.Date.valueOf(t),
                "observed_at", ts("2026-12-25 18:05:00"), "rule_code", "BIG_AMOUNT", "rule_version", "1.0",
                "rule_name", "大额成交", "severity", "MEDIUM", "delivery_class", "RECONCILE_ONLY",
                "subject_type", "TRADE_FILL", "subject_id", "FILL-1", "entity_date", java.sql.Date.valueOf(t),
                "detail", "d", "evidence_json", "{\"amount\":\"1000000\"}", "created_at", ts("2026-12-25 18:05:01"))));
        when(mapper.countFindings("AUD", null, null)).thenReturn(1L);
        Map<String, Object> d = service.findings(t, null, null, null, null, null);
        @SuppressWarnings("unchecked") Map<String, Object> it = ((List<Map<String, Object>>) d.get("items")).get(0);
        assertEquals("TRADE_FILL", it.get("subjectType")); assertEquals("FILL-1", it.get("subjectId"));
        assertFalse(String.valueOf(it.get("subjectId")).contains(":"));
        assertEquals("1000000", ((Map<?, ?>) it.get("evidence")).get("amount"));
        assertTrue(String.valueOf(it.get("observedAt")).endsWith("+08:00"));
        assertEquals(20, d.get("limit")); assertEquals(0, d.get("offset")); assertEquals(1L, d.get("total"));
        when(mapper.latestAttempt(t, "AUDIT_FULL")).thenReturn(null);
        Map<String, Object> empty = service.findings(t, null, null, null, null, null);
        assertNull(empty.get("attemptId")); assertEquals(List.of(), empty.get("items")); assertEquals(0L, empty.get("total"));
    }

    @Test
    void findingsValidationAndAttemptErrors() {
        assertThrows(BizException.class, () -> service.findings(null, null, null, null, null, null));
        assertThrows(BizException.class, () -> service.findings("2026-12-25", null, null, "BAD", null, null));
        assertThrows(BizException.class, () -> service.findings("2026-12-25", null, null, null, "500", null));
        assertThrows(BizException.class, () -> service.findings("2026-12-25", null, null, null, "1", "-1"));
        when(mapper.attemptInStage("NOPE", "2026-12-25", "AUDIT_FULL")).thenReturn(null);
        BizException ex = assertThrows(BizException.class, () -> service.findings("2026-12-25", "NOPE", null, null, "1", "0"));
        assertEquals("1000", ex.getErrorCode());
    }

    @Test
    void marketDailyExposesScopeAndItems() {
        String refs = "{\"coverageScope\":\"WATCH_UNIVERSE\",\"notFullMarket\":true,\"isPoc\":true," +
                "\"scopeCapturedAt\":\"2026-12-25T18:05:00.000+08:00\",\"scopeCodes\":[\"600000\",\"510300\"]," +
                "\"missingCodes\":[\"510300\"],\"scopeCount\":2,\"missingCount\":1,\"snapshotKind\":\"LAST_OBSERVED_QUOTE\"}";
        when(mapper.snapshot("SNP-X")).thenReturn(row("snapshot_id", "SNP-X", "snapshot_type", "MARKET_QUOTE_DAILY",
                "target_date", java.sql.Date.valueOf("2026-12-25"), "as_of", ts("2026-12-25 18:00:00"),
                "row_count", 1, "checksum", "abc", "quality_status", "WARN", "status", "PUBLISHED",
                "run_id", "R", "created_by", "ops", "created_at", ts("2026-12-25 18:05:00"), "source_refs_json", refs));
        when(mapper.snapshotItems("SNP-X", 100, 0)).thenReturn(List.of(row("code", "600000", "event_id", "Q1",
                "quote_time", ts("2026-12-25 15:00:00"), "fetched_at", ts("2026-12-25 15:00:01"), "source", "EASTMONEY_PUSH2",
                "is_poc", 1, "stale", 0, "stale_reason", null, "visible_at", ts("2026-12-25 15:00:02"), "is_replay", 0,
                "price", "10.00", "prev_close", "9.80", "change_pct", "1.0", "volume", "100", "amount", "1000.00",
                "high", "10.20", "low", "9.90", "limit_up", "11.00", "limit_down", "9.00", "halted", 0, "quote_missing", 0)));
        when(mapper.countSnapshotItems("SNP-X")).thenReturn(1L);
        Map<String, Object> d = service.marketDaily("SNP-X", null, null);
        assertEquals("WATCH_UNIVERSE", d.get("coverageScope")); assertEquals("2026-12-25T18:05:00.000+08:00", d.get("scopeCapturedAt"));
        assertEquals(List.of("510300"), d.get("missingCodes")); assertEquals(2, d.get("scopeCount")); assertEquals(1, d.get("missingCount"));
        @SuppressWarnings("unchecked") Map<String, Object> it = ((List<Map<String, Object>>) d.get("items")).get(0);
        assertEquals("10.00", it.get("price")); assertEquals(Boolean.FALSE, it.get("quoteMissing")); assertEquals(Boolean.TRUE, it.get("isPoc"));
        assertTrue(String.valueOf(it.get("quoteTime")).endsWith("+08:00"));
        assertThrows(BizException.class, () -> service.marketDaily("MISSING", null, null));
        when(mapper.snapshot("OTHER")).thenReturn(row("snapshot_id", "OTHER", "snapshot_type", "STREAM_EVENT_DAILY"));
        assertThrows(BizException.class, () -> service.marketDaily("OTHER", null, null));
    }

    @Test
    void reconcileSummaryAndDiffsEmptyAndFilled() {
        String t = "2026-12-25";
        when(mapper.latestAttempt(t, "RECONCILE_STREAM_BATCH")).thenReturn(null);
        Map<String, Object> none = service.reconcileSummary(t, null);
        assertEquals("NOT_RUN", none.get("overallStatus")); assertEquals(List.of(), none.get("rules"));
        assertEquals(0, none.get("diffCount"));

        Map<String, Object> a = att("REC", "SUCCESS");
        when(mapper.latestAttempt(t, "RECONCILE_STREAM_BATCH")).thenReturn(a);
        when(mapper.reconcileSummaries("REC")).thenReturn(List.of(row("run_id", "R", "attempt_id", "REC",
                "observed_at", ts("2026-12-25 18:05:00"), "audit_attempt_id", "AUD", "rule_code", "BIG_AMOUNT",
                "rule_version", "1.0", "batch_count", 2, "stream_count", 1, "both_count", 1, "batch_only_count", 1,
                "stream_only_count", 0, "explained_count", 1, "unexplained_count", 0, "overall_status", "EXPLAINED")));
        Map<String, Object> s = service.reconcileSummary(t, null);
        assertEquals("EXPLAINED", s.get("overallStatus")); assertEquals(1, s.get("diffCount"));
        assertEquals(1, s.get("explainedCount")); assertEquals("AUD", s.get("auditAttemptId"));
        assertEquals("2026-12-25T18:05:00.000+08:00", s.get("cutoffAt"));
        @SuppressWarnings("unchecked") Map<String, Object> sr = ((List<Map<String, Object>>) s.get("rules")).get(0);
        assertEquals("BIG_AMOUNT", sr.get("ruleCode")); assertEquals(1, sr.get("batchOnlyCount"));

        when(mapper.reconcileDiffs("REC", null, Boolean.FALSE, 20, 0)).thenReturn(List.of(row("diff_id", 9L,
                "run_id", "R", "attempt_id", "REC", "trade_date", java.sql.Date.valueOf(t), "observed_at", ts("2026-12-25 18:05:00"),
                "rule_code", "BIG_AMOUNT", "rule_version", "1.0", "subject_type", "TRADE_FILL", "subject_id", "FILL-1",
                "diff_type", "BATCH_ONLY", "reason_code", "NO_ORDER_FILLED_EVENT", "explained", 1, "explanation", "x",
                "evidence_json", "{\"a\":1}", "created_at", ts("2026-12-25 18:05:01"))));
        when(mapper.countReconcileDiffs("REC", null, Boolean.FALSE)).thenReturn(1L);
        Map<String, Object> d = service.reconcileDiffs(t, null, null, "false", null, null);
        @SuppressWarnings("unchecked") Map<String, Object> di = ((List<Map<String, Object>>) d.get("items")).get(0);
        assertEquals("FILL-1", di.get("subjectId")); assertEquals(Boolean.TRUE, di.get("explained"));
        assertEquals("NO_ORDER_FILLED_EVENT", di.get("reasonCode")); assertEquals(1L, d.get("total"));
        assertThrows(BizException.class, () -> service.reconcileDiffs(t, null, null, "maybe", null, null));
    }
}
