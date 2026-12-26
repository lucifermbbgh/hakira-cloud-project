package com.hakira.ledger.spark.b3;

import com.hakira.ledger.spark.job.DailyReconcileJob;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-11/12/13 + cutoff truncation integration：真实 MySQL 上跑 DailyReconcileJob，断言 summary/diff 写入。 */
class B3ReconcileIntegrationTest {
    private static final LocalDateTime CUTOFF = LocalDateTime.of(2026, 12, 25, 18, 5);
    private static final String CUTOFF_DB = "2026-12-25 18:05:00.000";
    private static final String AUDIT_RUN = "QPR-20261225-AUDIT_FULL";
    private static final String AUDIT_ATTEMPT = "QPA-20261225-AUDIT_FULL-0001";
    private static int eventSeq = 0;

    @BeforeAll
    static void beforeAll() throws Exception {
        Assumptions.assumeTrue(B3IntegrationSupport.available(), "local MySQL 3307 unavailable; integration test skipped");
        B3IntegrationSupport.init("reconcile");
    }

    @AfterAll
    static void afterAll() { B3IntegrationSupport.drop(); }

    @BeforeEach
    void setUp() throws Exception {
        B3IntegrationSupport.reset();
        B3IntegrationSupport.seedCalendar(B3IntegrationSupport.T, true);
        B3IntegrationSupport.seedAlertRules();
        eventSeq = 0;
    }

    private static void seedSuccessfulAudit() throws Exception {
        B3IntegrationSupport.insert("quant_pipeline_run", "run_id", AUDIT_RUN,
                "pipeline_definition_id", "P3_B3_DAILY_LITE", "trade_date", B3IntegrationSupport.T,
                "stage", "AUDIT_FULL", "run_key", "P3_B3_DAILY_LITE|" + B3IntegrationSupport.T + "|AUDIT_FULL",
                "status", "SUCCESS", "attempt", 1, "current_attempt_id", AUDIT_ATTEMPT, "run_mode", "NORMAL",
                "data_cutoff", CUTOFF_DB, "triggered_by", "it");
        B3IntegrationSupport.insert("quant_pipeline_run_attempt", "attempt_id", AUDIT_ATTEMPT,
                "run_id", AUDIT_RUN, "attempt", 1, "status", "SUCCESS",
                "started_at", "2026-12-25 18:04:00.000", "finished_at", CUTOFF_DB,
                "data_cutoff", CUTOFF_DB, "metrics_json", B3Json.write(Map.of("observedAt", B3Time.iso(CUTOFF))),
                "triggered_by", "it");
    }

    private static void finding(String rule, String subjectType, String subjectId, String entityDate) throws Exception {
        B3IntegrationSupport.insert("daily_audit_finding", "run_id", AUDIT_RUN, "attempt_id", AUDIT_ATTEMPT,
                "trade_date", B3IntegrationSupport.T, "observed_at", CUTOFF_DB,
                "rule_code", rule, "rule_version", "1.0", "rule_name", rule,
                "severity", "MEDIUM", "delivery_class", "RECONCILE_ONLY",
                "subject_type", subjectType, "subject_id", subjectId, "entity_date", entityDate,
                "detail", "fixture " + rule + " " + subjectId, "evidence_json", "{}");
    }

    private static void liveStart(String runId, String startedAt) throws Exception {
        B3IntegrationSupport.insert("stream_job_run", "run_id", runId, "job_code", B3Constants.STREAM_RISK_JOB_CODE,
                "job_version", "it", "run_mode", "LIVE", "logical_run_key", runId, "attempt", 1,
                "status", "RUNNING", "started_at", startedAt);
    }

    private static void event(String eventId, String type, String tradeDate, String visibleAt,
                              int replay, String dataJson) throws Exception {
        eventSeq++;
        B3IntegrationSupport.insert("stream_event_record", "event_id", eventId, "event_type", type,
                "source", "IT", "schema_version", "1.0", "event_id_origin", "IT", "topic", "it",
                "partition_no", 0, "kafka_offset", eventSeq, "occurred_at", visibleAt, "published_at", visibleAt,
                "received_at", visibleAt, "visible_at", visibleAt, "trade_date", tradeDate,
                "late_arrival", 0, "is_replay", replay, "raw_payload_hash", "0".repeat(64),
                "raw_payload", "{}", "data_json", dataJson, "ingest_run_id", "IT");
    }

    private static void alert(String alertId, String rule, String subjectType, String subjectId) throws Exception {
        B3IntegrationSupport.insert("realtime_alert", "alert_id", alertId, "dedupe_key", alertId,
                "rule_code", rule, "rule_version", "1.0", "origin", "LIVE", "has_live_occurrence", 1,
                "cycle_no", 1, "severity", "MEDIUM", "status", "OPEN",
                "subject_type", subjectType, "subject_id", subjectId, "title", alertId,
                "first_seen_at", "2026-12-25 17:20:00.000", "last_seen_at", "2026-12-25 17:20:00.000",
                "status_changed_at", "2026-12-25 17:20:00.000");
    }

    private static void occurrence(String alertId, String rule, String eventId, String visibleAt) throws Exception {
        B3IntegrationSupport.insert("alert_occurrence", "occurrence_id", alertId + "-OCC", "alert_id", alertId,
                "rule_code", rule, "rule_version", "1.0", "dedupe_key", alertId, "occurrence_key", alertId + "-KEY",
                "event_id", eventId, "occurred_at", visibleAt, "detected_at", visibleAt, "visible_at", visibleAt,
                "is_replay", 0);
    }

    private static void skip(String rule, String eventId, String detectedAt) throws Exception {
        B3IntegrationSupport.insert("alert_eval_skip", "rule_code", rule, "rule_version", "1.0",
                "event_id", eventId, "event_type", "ORDER_FILLED", "reason_code", "LOOKUP_NOT_VISIBLE",
                "detail", "fixture skip", "detected_at", detectedAt, "is_replay", 0);
    }

    private static Map<String, Object> latestAttempt() throws Exception {
        return B3IntegrationSupport.one("SELECT a.attempt_id,a.attempt,a.status,a.data_cutoff,a.metrics_json," +
                "a.error_code,a.error_msg,a.output_snapshot_id,r.attempt AS run_attempt,r.current_attempt_id " +
                "FROM quant_pipeline_run_attempt a JOIN quant_pipeline_run r ON r.run_id=a.run_id " +
                "WHERE r.pipeline_definition_id='P3_B3_DAILY_LITE' AND r.trade_date=? AND r.stage='RECONCILE_STREAM_BATCH' " +
                "ORDER BY a.attempt DESC LIMIT 1", B3IntegrationSupport.T);
    }

    private static List<Map<String, Object>> summaries(String aid) throws Exception {
        return B3IntegrationSupport.query("SELECT rule_code,batch_count,stream_count,both_count,batch_only_count," +
                "stream_only_count,explained_count,unexplained_count,overall_status,audit_attempt_id,observed_at " +
                "FROM stream_batch_reconcile_summary WHERE attempt_id=? ORDER BY rule_code", aid);
    }

    private static List<Map<String, Object>> diffs(String aid) throws Exception {
        return B3IntegrationSupport.query("SELECT rule_code,subject_type,subject_id,diff_type,reason_code,explained," +
                "explanation,evidence_json,observed_at FROM stream_batch_reconcile_diff WHERE attempt_id=? " +
                "ORDER BY rule_code,subject_id", aid);
    }

    private static Map<String, Map<String, Object>> bySubject(List<Map<String, Object>> diffs) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (Map<String, Object> d : diffs) out.put(String.valueOf(d.get("subject_id")), d);
        return out;
    }

    private static Map<String, Object> summaryOf(List<Map<String, Object>> sums, String rule) {
        return sums.stream().filter(s -> rule.equals(s.get("rule_code"))).findFirst().orElseThrow();
    }

    @Test
    void threeRulesConsistentStrictZeroWritesThreeSummariesNoDiffAndAuditCutoff() throws Exception {
        seedSuccessfulAudit();
        finding("BIG_AMOUNT", "TRADE_FILL", "F-BIG", B3IntegrationSupport.T);
        finding("FILL_WITHOUT_VOUCHER", "TRADE_FILL", "F-FILL", B3IntegrationSupport.T);
        finding("NEGATIVE_CASH", "TRADE_ACCOUNT", "A-NEG", null);
        liveStart("LIVE-1", "2026-12-25 17:00:00.000");
        event("E-BIG", "ORDER_FILLED", B3IntegrationSupport.T, "2026-12-25 17:30:00.000", 0,
                B3Json.write(Map.of("fillId", "F-BIG")));
        event("E-FILL", "ORDER_FILLED", B3IntegrationSupport.T, "2026-12-25 17:31:00.000", 0,
                B3Json.write(Map.of("fillId", "F-FILL")));
        event("E-NEG", "ORDER_FILLED", B3IntegrationSupport.T, "2026-12-25 17:32:00.000", 0,
                B3Json.write(Map.of("accountId", "A-NEG")));
        alert("ALT-BIG", "BIG_AMOUNT", "TRADE_FILL", "F-BIG");
        occurrence("ALT-BIG", "BIG_AMOUNT", "E-BIG", "2026-12-25 17:30:00.000");
        alert("ALT-FILL", "FILL_WITHOUT_VOUCHER", "TRADE_FILL", "F-FILL");
        occurrence("ALT-FILL", "FILL_WITHOUT_VOUCHER", "E-FILL", "2026-12-25 17:31:00.000");
        alert("ALT-NEG", "NEGATIVE_CASH", "TRADE_ACCOUNT", "A-NEG");
        occurrence("ALT-NEG", "NEGATIVE_CASH", "E-NEG", "2026-12-25 17:32:00.000");
        String alertsBefore = B3IntegrationSupport.query("SELECT alert_id,subject_type,subject_id,has_live_occurrence FROM realtime_alert ORDER BY alert_id").toString();

        int rc = DailyReconcileJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T, "--strict", "--triggeredBy", "it"});
        assertEquals(0, rc);
        Map<String, Object> att = latestAttempt();
        assertEquals("SUCCESS", att.get("status"));
        String aid = String.valueOf(att.get("attempt_id"));
        Map<String, Object> m = B3Json.readMap(String.valueOf(att.get("metrics_json")));
        assertEquals("CONSISTENT", m.get("overallStatus")); assertEquals(0, ((Number) m.get("diffCount")).intValue());
        assertEquals(0, ((Number) m.get("unexplainedCount")).intValue());
        assertEquals(AUDIT_ATTEMPT, m.get("auditAttemptId"));
        assertEquals(B3Time.iso(CUTOFF), m.get("cutoffAt"));
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_pipeline_run_attempt WHERE attempt_id=? AND data_cutoff=?", aid, CUTOFF_DB));
        List<Map<String, Object>> sums = summaries(aid);
        assertEquals(3, sums.size()); assertEquals(List.of("BIG_AMOUNT", "FILL_WITHOUT_VOUCHER", "NEGATIVE_CASH"),
                sums.stream().map(s -> s.get("rule_code")).toList());
        for (Map<String, Object> s : sums) {
            assertEquals(1, ((Number) s.get("batch_count")).intValue()); assertEquals(1, ((Number) s.get("stream_count")).intValue());
            assertEquals(1, ((Number) s.get("both_count")).intValue()); assertEquals(0, ((Number) s.get("batch_only_count")).intValue());
            assertEquals(0, ((Number) s.get("stream_only_count")).intValue()); assertEquals("CONSISTENT", s.get("overall_status"));
            assertEquals(AUDIT_ATTEMPT, s.get("audit_attempt_id"));
        }
        assertEquals(3L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM stream_batch_reconcile_summary WHERE attempt_id=? AND observed_at=?", aid, CUTOFF_DB));
        assertEquals(0, diffs(aid).size());
        assertEquals(alertsBefore, B3IntegrationSupport.query("SELECT alert_id,subject_type,subject_id,has_live_occurrence FROM realtime_alert ORDER BY alert_id").toString());
    }

    @Test
    void explainedDifferencesIncludeReplayOnlyGraceStateChangedBeforeStartAndSkip() throws Exception {
        seedSuccessfulAudit();
        // FILL_WITHOUT_VOUCHER batch-only: live event within 120s grace
        finding("FILL_WITHOUT_VOUCHER", "TRADE_FILL", "F-GRACE", B3IntegrationSupport.T);
        event("E-GRACE", "ORDER_FILLED", B3IntegrationSupport.T, "2026-12-25 18:04:30.000", 0,
                B3Json.write(Map.of("fillId", "F-GRACE")));
        // BIG_AMOUNT batch-only: pure canonical replay (no live event / no live alert) -> REPLAY_ONLY_EVENT
        finding("BIG_AMOUNT", "TRADE_FILL", "F-REPLAY", B3IntegrationSupport.T);
        event("E-REPLAY", "ORDER_FILLED", B3IntegrationSupport.T, "2026-12-25 17:20:00.000", 1,
                B3Json.write(Map.of("fillId", "F-REPLAY")));
        // BIG_AMOUNT batch-only: live event + canonical live skip -> STREAM_EVAL_SKIPPED
        finding("BIG_AMOUNT", "TRADE_FILL", "F-SKIP", B3IntegrationSupport.T);
        event("E-SKIP", "ORDER_FILLED", B3IntegrationSupport.T, "2026-12-25 18:02:00.000", 0,
                B3Json.write(Map.of("fillId", "F-SKIP")));
        skip("BIG_AMOUNT", "E-SKIP", "2026-12-25 18:02:05.000");
        // FILL_WITHOUT_VOUCHER batch-only: live event before firstLiveStart=18:00 -> BEFORE_LIVE_START
        finding("FILL_WITHOUT_VOUCHER", "TRADE_FILL", "F-OLD", B3IntegrationSupport.T);
        event("E-OLD", "ORDER_FILLED", B3IntegrationSupport.T, "2026-12-25 17:30:00.000", 0,
                B3Json.write(Map.of("fillId", "F-OLD")));
        // BIG_AMOUNT stream-only: current fill amount 500000 < threshold -> STATE_CHANGED_AFTER_STREAM
        B3IntegrationSupport.insert("trade_fill", "fill_id", "F-STATE", "order_id", "O-STATE",
                "account_id", "A-SIM", "code", "600000", "side", "BUY", "price", 50,
                "qty", 10000, "amount", 500000, "trade_date", B3IntegrationSupport.T, "trade_time", "2026-12-25 14:00:00");
        event("E-STATE", "ORDER_FILLED", B3IntegrationSupport.T, "2026-12-25 18:01:00.000", 0,
                B3Json.write(Map.of("fillId", "F-STATE")));
        alert("ALT-STATE", "BIG_AMOUNT", "TRADE_FILL", "F-STATE");
        occurrence("ALT-STATE", "BIG_AMOUNT", "E-STATE", "2026-12-25 18:01:00.000");
        // NEGATIVE_CASH batch-only with no live event -> EVENT_TRIGGERED_ONLY
        finding("NEGATIVE_CASH", "TRADE_ACCOUNT", "A-EVENTONLY", null);
        // NEGATIVE_CASH stream-only: current cash_total 100 >= 0 -> STATE_CHANGED_AFTER_STREAM
        B3IntegrationSupport.insert("trade_account", "account_id", "A-NEG-NOWPOS", "name", "pos",
                "initial_cash", 0, "cash_total", 100, "cash_available", 100);
        event("E-NEGSTATE", "ORDER_FILLED", B3IntegrationSupport.T, "2026-12-25 18:01:30.000", 0,
                B3Json.write(Map.of("accountId", "A-NEG-NOWPOS")));
        alert("ALT-NEGSTATE", "NEGATIVE_CASH", "TRADE_ACCOUNT", "A-NEG-NOWPOS");
        occurrence("ALT-NEGSTATE", "NEGATIVE_CASH", "E-NEGSTATE", "2026-12-25 18:01:30.000");
        liveStart("LIVE-1", "2026-12-25 18:00:00.000");

        int rc = DailyReconcileJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T, "--strict", "--triggeredBy", "it"});
        assertEquals(0, rc);
        Map<String, Object> att = latestAttempt();
        assertEquals("SUCCESS", att.get("status"));
        String aid = String.valueOf(att.get("attempt_id"));
        Map<String, Object> m = B3Json.readMap(String.valueOf(att.get("metrics_json")));
        assertEquals("EXPLAINED", m.get("overallStatus"));
        assertEquals(0, ((Number) m.get("unexplainedCount")).intValue());
        assertEquals("2026-12-25T18:00:00.000+08:00", m.get("firstLiveStartAt"));
        List<Map<String, Object>> ds = diffs(aid);
        assertEquals(7, ds.size());
        Map<String, Map<String, Object>> by = bySubject(ds);
        assertEquals("GRACE_PENDING", by.get("F-GRACE").get("reason_code"));
        assertEquals("REPLAY_ONLY_EVENT", by.get("F-REPLAY").get("reason_code"));
        assertEquals("STREAM_EVAL_SKIPPED", by.get("F-SKIP").get("reason_code"));
        assertEquals("BEFORE_LIVE_START", by.get("F-OLD").get("reason_code"));
        assertEquals("STATE_CHANGED_AFTER_STREAM", by.get("F-STATE").get("reason_code"));
        assertEquals("EVENT_TRIGGERED_ONLY", by.get("A-EVENTONLY").get("reason_code"));
        assertEquals("STATE_CHANGED_AFTER_STREAM", by.get("A-NEG-NOWPOS").get("reason_code"));
        for (Map<String, Object> d : ds) {
            assertEquals(1, ((Number) d.get("explained")).intValue(), String.valueOf(d.get("subject_id")));
            assertNotNull(d.get("explanation")); assertNotNull(d.get("evidence_json"));
        }
        Map<?, ?> replayEv = B3Json.readMap(String.valueOf(by.get("F-REPLAY").get("evidence_json")));
        assertEquals(List.of("E-REPLAY"), replayEv.get("replayEventIds"));
        assertEquals(List.of(), replayEv.get("orderEventIds"));
        Map<?, ?> graceEv = B3Json.readMap(String.valueOf(by.get("F-GRACE").get("evidence_json")));
        assertEquals(120000L, ((Number) graceEv.get("graceMs")).longValue());
        List<Map<String, Object>> sums = summaries(aid);
        assertEquals(3, sums.size());
        Map<String, Object> big = summaryOf(sums, "BIG_AMOUNT");
        assertEquals(2, ((Number) big.get("batch_count")).intValue());
        assertEquals(1, ((Number) big.get("stream_count")).intValue());
        assertEquals(2, ((Number) big.get("batch_only_count")).intValue());
        assertEquals(1, ((Number) big.get("stream_only_count")).intValue());
        assertEquals("EXPLAINED", big.get("overall_status"));
        assertEquals("EXPLAINED", summaryOf(sums, "FILL_WITHOUT_VOUCHER").get("overall_status"));
        assertEquals("EXPLAINED", summaryOf(sums, "NEGATIVE_CASH").get("overall_status"));
    }

    @Test
    void unexplainedDifferenceKeepsAttemptSuccessAndStrictOnlyFlipsExitCode() throws Exception {
        seedSuccessfulAudit();
        finding("BIG_AMOUNT", "TRADE_FILL", "F-UNEX", B3IntegrationSupport.T);
        event("E-UNEX", "ORDER_FILLED", B3IntegrationSupport.T, "2026-12-25 18:02:00.000", 0,
                B3Json.write(Map.of("fillId", "F-UNEX")));
        liveStart("LIVE-1", "2026-12-25 18:00:00.000");
        long alertsBefore = B3IntegrationSupport.longVal("SELECT COUNT(*) FROM realtime_alert");
        long occBefore = B3IntegrationSupport.longVal("SELECT COUNT(*) FROM alert_occurrence");

        int rcDefault = DailyReconcileJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T, "--triggeredBy", "it"});
        assertEquals(0, rcDefault);
        Map<String, Object> a1 = latestAttempt();
        assertEquals("SUCCESS", a1.get("status"));
        String aid1 = String.valueOf(a1.get("attempt_id"));
        Map<String, Object> m1 = B3Json.readMap(String.valueOf(a1.get("metrics_json")));
        assertEquals("NEEDS_REVIEW", m1.get("overallStatus")); assertEquals(1, ((Number) m1.get("unexplainedCount")).intValue());
        List<Map<String, Object>> d1 = diffs(aid1);
        assertEquals(1, d1.size()); assertEquals("UNEXPLAINED", d1.get(0).get("reason_code"));
        assertEquals(0, ((Number) d1.get(0).get("explained")).intValue());
        assertEquals("NEEDS_REVIEW", summaryOf(summaries(aid1), "BIG_AMOUNT").get("overall_status"));
        assertEquals(alertsBefore, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM realtime_alert"));
        assertEquals(occBefore, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM alert_occurrence"));

        int rcStrict = DailyReconcileJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T, "--strict", "--triggeredBy", "it"});
        assertEquals(1, rcStrict);
        Map<String, Object> a2 = latestAttempt();
        assertEquals("SUCCESS", a2.get("status"));
        String aid2 = String.valueOf(a2.get("attempt_id")); assertFalse(aid1.equals(aid2));
        assertEquals("NEEDS_REVIEW", B3Json.readMap(String.valueOf(a2.get("metrics_json"))).get("overallStatus"));
        List<Map<String, Object>> d2 = diffs(aid2);
        assertEquals(1, d2.size()); assertEquals("UNEXPLAINED", d2.get(0).get("reason_code")); assertEquals(0, ((Number) d2.get(0).get("explained")).intValue());
        // strict must not rewrite prior attempt/diff, nor create alerts
        assertEquals(d1, diffs(aid1));
        assertEquals(alertsBefore, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM realtime_alert"));
        assertEquals(occBefore, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM alert_occurrence"));
        assertEquals(2L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM stream_batch_reconcile_summary WHERE attempt_id IN (?,?)", aid1, aid2) / 3);
    }

    @Test
    void futureLiveStartAfterAuditCutoffIsIgnoredSoReasonIsNotBeforeLiveStart() throws Exception {
        seedSuccessfulAudit();
        finding("BIG_AMOUNT", "TRADE_FILL", "F-FUTURE-LIVE", B3IntegrationSupport.T);
        // only LIVE run started after audit cutoff: must not be used as firstLiveStart for reasons
        liveStart("LIVE-AFTER-CUTOFF", "2026-12-25 18:30:00.000");
        int rc = DailyReconcileJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T, "--strict", "--triggeredBy", "it"});
        assertEquals(0, rc);
        Map<String, Object> att = latestAttempt();
        assertEquals("SUCCESS", att.get("status"));
        String aid = String.valueOf(att.get("attempt_id"));
        Map<String, Object> m = B3Json.readMap(String.valueOf(att.get("metrics_json")));
        assertNull(m.get("firstLiveStartAt"));
        List<Map<String, Object>> ds = diffs(aid); assertEquals(1, ds.size());
        assertEquals("STREAM_LIVE_NOT_STARTED", ds.get(0).get("reason_code"));
        assertEquals(1, ((Number) ds.get(0).get("explained")).intValue());
        Map<?, ?> ev = B3Json.readMap(String.valueOf(ds.get(0).get("evidence_json")));
        assertNull(ev.get("firstLiveStartAt"));
    }
}
