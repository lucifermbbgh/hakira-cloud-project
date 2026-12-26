package com.hakira.ledger.flink.risk.sink;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.rule.DedupePlanner;
import com.hakira.ledger.flink.risk.rule.EventRuleEvaluator;
import com.hakira.ledger.flink.risk.rule.RiskRuleCatalog;
import com.hakira.ledger.flink.risk.util.RiskJson;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PHASE3-03 B1 AlertSinkCore（RecordingJdbc，无 Docker）：
 * NEW / ACCUMULATE_ACTIVE / ACCUMULATE_TERMINAL / REOPEN / SUPPRESSED / duplicate / REPLAY 混合可见性 /
 * rollback+异常传播。
 */
class AlertSinkTest {
    private static final String NOW = "2026-12-26 12:00:00.000";
    private RecordingJdbc.State db;
    private Fixture fx;

    @BeforeEach
    void setUp() {
        db = RecordingJdbc.install();
        fx = new Fixture();
        db.respond(fx);
    }

    @AfterEach
    void tearDown() { if (db != null) db.close(); }

    static class Fixture implements RecordingJdbc.Handler {
        Object[] latest = null; // alert_id, status, cycle_no, occurrence_count, reopen_count, last_seen_at, has_live_occurrence
        Object[] suppression = null; // suppression_id, suppressed_until
        boolean occurrenceDuplicate = false;
        boolean throwOnOccurrence = false;
        SQLException alertInsertError = null;

        @Override
        public RecordingJdbc.Reply handle(RecordingJdbc.Call c) throws SQLException {
            String s = c.oneLineSql();
            if (s.equals("SELECT NOW(3)")) return RecordingJdbc.Reply.rows(new Object[]{NOW});
            if (s.startsWith("SELECT alert_id, status, cycle_no")) {
                return latest == null ? RecordingJdbc.Reply.rows() : RecordingJdbc.Reply.rows(latest);
            }
            if (s.startsWith("SELECT suppression_id")) {
                return suppression == null ? RecordingJdbc.Reply.rows() : RecordingJdbc.Reply.rows(suppression);
            }
            if (s.startsWith("INSERT INTO alert_occurrence")) {
                if (throwOnOccurrence) throw new SQLException("Data too long for column 'occurrence_key'", "22001", 1406);
                if (occurrenceDuplicate) throw new SQLException("Duplicate entry for key uk_alert_occ_key", "23000", 1062);
                return RecordingJdbc.Reply.update(1);
            }
            if (s.startsWith("INSERT INTO realtime_alert")) {
                if (alertInsertError != null) throw alertInsertError;
                return RecordingJdbc.Reply.update(1);
            }
            if (s.startsWith("INSERT INTO alert_disposition")) return RecordingJdbc.Reply.update(1);
            if (s.startsWith("INSERT INTO alert_event_outbox")) return RecordingJdbc.Reply.update(1);
            if (s.startsWith("UPDATE realtime_alert")) return RecordingJdbc.Reply.update(1);
            throw new AssertionError("unexpected SQL: " + c);
        }
    }

    private Connection conn() throws SQLException {
        return DriverManager.getConnection(db.url, "tester", "secret");
    }

    private static Map<String, Object> fillData() {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("fillId", "FILL-1"); d.put("orderId", "ORD-1"); d.put("accountId", "ACC-1");
        d.put("code", "600000"); d.put("side", "BUY"); d.put("price", "100"); d.put("qty", "12000");
        d.put("amount", "1200000.00"); d.put("tradeDate", "2026-12-26");
        return d;
    }

    private static AlertHit bigHit(String eventId, boolean replay) {
        NormalizedEvent e = RiskTestSupport.event(eventId, "ORDER_FILLED", fillData(),
                java.time.LocalDateTime.of(2026, 12, 26, 14, 31, 2), replay);
        return EventRuleEvaluator.evaluateOrderFilled(e, RiskJson.parseData(e.dataJson), 1234567890000L).hits.get(0);
    }

    private static AlertHit streamHit(String eventId, boolean replay) {
        NormalizedEvent e = RiskTestSupport.event(eventId, "AUDIT.REVERSE_ENTRY",
                RiskJson.map("operation", "REVERSE_ENTRY", "entityType", "JOURNAL_ENTRY", "entityId", "JE-1",
                        "operator", "tester", "detail", "rev"),
                java.time.LocalDateTime.of(2026, 12, 26, 23, 0, 0), replay);
        return EventRuleEvaluator.evaluateAudit(e, RiskJson.parseData(e.dataJson), 1234567890000L).hits.stream()
                .filter(h -> h.ruleCode.equals("STREAM-001")).findFirst().orElseThrow();
    }

    private static Object[] latest(String alertId, String status, int cycle, int occ, int reopen, String lastSeen, int live) {
        return new Object[]{alertId, status, cycle, occ, reopen, lastSeen, live};
    }

    @Test
    void newHitCreatesAlertOccurrenceCreatedDispositionAndRaisedOutboxInOneTransaction() throws Exception {
        AlertHit hit = bigHit("EVT-NEW", false);
        AlertRuleSpec rule = RiskRuleCatalog.require("BIG_AMOUNT");
        AlertSinkCore.SinkResult r;
        try (Connection conn = conn()) {
            r = AlertSinkCore.process(conn, hit, rule, "RUN-1");
        }
        assertFalse(r.duplicate);
        assertEquals(DedupePlanner.Kind.NEW, r.kind);
        assertTrue(r.alertId.startsWith("ALT-"));
        assertEquals(1, r.cycleNo);
        assertEquals(1, r.occurrenceCount);
        assertEquals(0, r.reopenCount);
        assertTrue(r.occurrenceId.startsWith("AOC-"));
        assertEquals(1, db.commitCount);
        assertEquals(0, db.rollbackCount);

        RecordingJdbc.Call latestCall = db.onlyCallContaining("FROM realtime_alert WHERE dedupe_key=?");
        assertTrue(latestCall.sql.contains("FOR UPDATE"));
        assertTrue(latestCall.oneLineSql().endsWith("LIMIT 1 FOR UPDATE"));

        RecordingJdbc.Call occ = db.onlyCallContaining("INSERT INTO alert_occurrence");
        assertFalse(occ.sql.contains("ON DUPLICATE KEY"), "plain INSERT + 1062 catch: Connector/J no-op upsert returns 1 under CLIENT_FOUND_ROWS");
        assertFalse(occ.sql.contains("INSERT IGNORE"));
        assertEquals(21, occ.args.size());
        assertEquals(r.occurrenceId, occ.arg(1));
        assertEquals(r.alertId, occ.arg(2));
        assertEquals("BIG_AMOUNT", occ.arg(3));
        assertEquals("1.0", occ.arg(4));
        assertEquals("BIG_AMOUNT@1.0|TRADE_FILL:FILL-1", occ.arg(5));
        assertEquals("BIG_AMOUNT@1.0|EVT:EVT-NEW", occ.arg(6));
        assertEquals("EVT-NEW", occ.arg(7));
        assertEquals("[\"EVT-NEW\"]", occ.arg(8));
        assertEquals("2026-12-26 14:31:02.000", occ.arg(9));
        assertEquals("2026-12-26 14:31:02.000", occ.arg(10));
        assertEquals("2026-12-26 14:31:02.000", occ.arg(11));
        assertNull(occ.arg(12));
        assertNull(occ.arg(13));
        assertEquals(hit.detectedAt, occ.arg(14));
        assertEquals(NOW, occ.arg(15), "visible_at is DB NOW(3)");
        assertEquals(0, ((Number) occ.arg(16)).intValue(), "late_arrival");
        assertEquals(0, ((Number) occ.arg(17)).intValue(), "is_replay");
        assertEquals(hit.observedJson, occ.arg(18));
        assertEquals(hit.detectedAt, occ.arg(19), "data_cutoff = detected_at");
        assertEquals("RUN-1", occ.arg(20));
        assertEquals(NOW, occ.arg(21));

        RecordingJdbc.Call alert = db.onlyCallContaining("INSERT INTO realtime_alert");
        assertEquals(37, alert.args.size());
        assertEquals(r.alertId, alert.arg(1));
        assertEquals("BIG_AMOUNT@1.0|TRADE_FILL:FILL-1", alert.arg(2));
        assertEquals("BIG_AMOUNT", alert.arg(3));
        assertEquals("1.0", alert.arg(4));
        assertEquals("LIVE", alert.arg(5), "origin");
        assertEquals(1, ((Number) alert.arg(6)).intValue(), "has_live_occurrence");
        assertEquals(1, ((Number) alert.arg(7)).intValue());
        assertEquals("MEDIUM", alert.arg(8));
        assertEquals("OPEN", alert.arg(9));
        assertEquals("TRADE_FILL", alert.arg(10));
        assertEquals("FILL-1", alert.arg(11));
        assertEquals("ACC-1", alert.arg(12));
        assertEquals("600000", alert.arg(13));
        assertEquals("ORD-1", alert.arg(14));
        assertEquals("FILL-1", alert.arg(15));
        assertNull(alert.arg(16));
        assertEquals(hit.title, alert.arg(17));
        assertEquals(hit.summary, alert.arg(18));
        assertEquals(hit.expectedJson, alert.arg(19));
        assertEquals(hit.actualJson, alert.arg(20));
        assertEquals(hit.actualImpactJson, alert.arg(21));
        assertNull(alert.arg(22));
        assertEquals(NOW, alert.arg(23), "first_seen_at");
        assertEquals("2026-12-26 14:31:02.000", alert.arg(24), "first_event_at");
        assertEquals("2026-12-26 14:31:02.000", alert.arg(25), "first_published_at");
        assertEquals("2026-12-26 14:31:02.000", alert.arg(26), "first_received_at");
        assertEquals(NOW, alert.arg(27), "last_seen_at");
        assertEquals("2026-12-26 14:31:02.000", alert.arg(28));
        assertEquals(1, ((Number) alert.arg(29)).intValue(), "occurrence_count");
        assertEquals(0, ((Number) alert.arg(30)).intValue(), "reopen_count");
        assertEquals(NOW, alert.arg(31));
        String dueAt = "2026-12-27 12:00:00.000";
        assertEquals(dueAt, alert.arg(32), "due_at = now + 1440m (MEDIUM BIG_AMOUNT)");
        assertEquals(hit.detectedAt, alert.arg(33), "data_cutoff");
        assertEquals(hit.detectedAt, alert.arg(34), "evidence_as_of");
        assertNull(alert.arg(35));
        assertEquals(NOW, alert.arg(36));
        assertEquals(NOW, alert.arg(37));

        List<RecordingJdbc.Call> dispositions = db.callsContaining("INSERT INTO alert_disposition");
        assertEquals(1, dispositions.size());
        RecordingJdbc.Call disp = dispositions.get(0);
        assertEquals("CREATED", disp.arg(3));
        assertNull(disp.arg(4));
        assertEquals("OPEN", disp.arg(5));
        assertEquals(dueAt, disp.arg(6));
        assertEquals(NOW, disp.arg(8));
        Map<String, Object> state = RiskJson.parseData(String.valueOf(disp.arg(7)));
        assertEquals("OPEN", state.get("status"));
        assertNull(state.get("owner"));
        assertEquals(dueAt, state.get("dueAt"));
        assertEquals(false, state.get("escalated"));
        assertNull(state.get("escalatedAt"));
        assertEquals(0, ((Number) state.get("reopenCount")).intValue());
        assertNull(state.get("pendingReview"));
        assertNull(state.get("closed"));
        assertNull(state.get("suppressedUntil"));

        RecordingJdbc.Call outbox = db.onlyCallContaining("INSERT INTO alert_event_outbox");
        assertTrue(outbox.sql.contains("ON DUPLICATE KEY UPDATE event_id=event_id"));
        assertEquals("AEV:" + r.alertId + ":OCC:" + r.occurrenceId, outbox.arg(1));
        assertEquals(r.alertId, outbox.arg(2));
        assertEquals("ALERT.RAISED", outbox.arg(3));
        assertEquals("BIG_AMOUNT@1.0|TRADE_FILL:FILL-1", outbox.arg(4));
        assertEquals(NOW, outbox.arg(6));
        Map<String, Object> payload = RiskJson.parseData(String.valueOf(outbox.arg(5)));
        assertEquals("ALERT.RAISED", payload.get("type"));
        assertEquals("flink-risk-review", payload.get("source"));
        assertEquals("1.0", payload.get("schemaVersion"));
        assertEquals("TRADE_FILL:FILL-1", payload.get("subject"));
        assertEquals(r.alertId, payload.get("correlationId"));
        assertNotNull(payload.get("occurredAt"));
        Map<String, Object> pdata = (Map<String, Object>) payload.get("data");
        assertEquals("REALTIME_ALERT", pdata.get("alertType"));
        assertEquals(r.alertId, pdata.get("alertId"));
        assertEquals("MEDIUM", pdata.get("severity"));
        assertEquals("OPEN", pdata.get("status"));
        assertEquals("BIG_AMOUNT", pdata.get("ruleCode"));
        assertEquals("1.0", pdata.get("ruleVersion"));
        assertEquals(1, ((Number) pdata.get("occurrenceCount")).intValue());
    }

    @Test
    void existingOccurrenceIsIdempotentAndDuplicateNeverLiftsHasLiveOccurrence() throws Exception {
        fx.latest = latest("ALT-OLD", "OPEN", 1, 1, 0, "2026-12-26 11:50:00.000", 0);
        fx.occurrenceDuplicate = true;
        AlertRuleSpec rule = RiskRuleCatalog.require("BIG_AMOUNT");
        AlertSinkCore.SinkResult r;
        try (Connection conn = conn()) {
            r = AlertSinkCore.process(conn, bigHit("EVT-DUP", false), rule, "RUN-1");
        }
        assertTrue(r.duplicate);
        assertEquals("ALT-OLD", r.alertId);
        assertEquals(DedupePlanner.Kind.ACCUMULATE_ACTIVE, r.kind);
        assertEquals(1, r.occurrenceCount, "duplicate must not increment count");
        assertEquals(1, db.commitCount);
        assertEquals(0, db.rollbackCount);
        // B3 定稿：只有成功插入的 is_replay=0 occurrence 才计入 has_live_occurrence；
        // duplicate 0 行分支只 COMMIT + duplicateCount，LIVE 命中也不得改可见性/状态/计数/outbox。
        assertEquals(0, db.countContaining("SET has_live_occurrence=1, updated_at=?"));
        assertEquals(0, db.countContaining("UPDATE realtime_alert"));
        assertEquals(0, db.countContaining("INSERT INTO realtime_alert"));
        assertEquals(0, db.countContaining("INSERT INTO alert_disposition"));
        assertEquals(0, db.countContaining("INSERT INTO alert_event_outbox"));

        // REPLAY duplicate 同样不触碰任何状态
        try (Connection conn = conn()) {
            AlertSinkCore.SinkResult r2 = AlertSinkCore.process(conn, bigHit("EVT-DUP", true), rule, "RUN-2");
            assertTrue(r2.duplicate);
        }
        assertEquals(2, db.commitCount);
        assertEquals(0, db.countContaining("UPDATE realtime_alert"));

        // duplicate on a brand-new decision (no alert row): no phantom UPDATE
        fx.latest = null;
        try (Connection conn = conn()) {
            AlertSinkCore.SinkResult r3 = AlertSinkCore.process(conn, bigHit("EVT-DUP2", false), rule, "RUN-1");
            assertTrue(r3.duplicate);
            assertNull(r3.alertId);
        }
        assertEquals(0, db.countContaining("UPDATE realtime_alert"));
    }

    @Test
    void activeAccumulateIncrementsCountAndWritesUpdatedOutboxWithoutDisposition() throws Exception {
        fx.latest = latest("ALT-A", "OPEN", 1, 2, 0, "2026-12-26 11:50:00.000", 1);
        AlertHit hit = bigHit("EVT-ACC", false);
        AlertSinkCore.SinkResult r;
        try (Connection conn = conn()) {
            r = AlertSinkCore.process(conn, hit, RiskRuleCatalog.require("BIG_AMOUNT"), "RUN-1");
        }
        assertEquals(DedupePlanner.Kind.ACCUMULATE_ACTIVE, r.kind);
        assertFalse(r.duplicate);
        assertEquals("ALT-A", r.alertId);
        assertEquals(3, r.occurrenceCount);
        assertEquals(1, db.commitCount);
        RecordingJdbc.Call upd = db.onlyCallContaining("UPDATE realtime_alert SET occurrence_count=occurrence_count+1");
        assertEquals(13, upd.args.size());
        assertEquals(NOW, upd.arg(1));
        assertEquals("2026-12-26 14:31:02.000", upd.arg(2));
        assertEquals("2026-12-26 14:31:02.000", upd.arg(3));
        assertEquals(hit.detectedAt, upd.arg(4));
        assertEquals(hit.detectedAt, upd.arg(5));
        assertEquals(hit.expectedJson, upd.arg(6));
        assertEquals(hit.actualJson, upd.arg(7));
        assertEquals(hit.summary, upd.arg(8));
        assertEquals(hit.actualImpactJson, upd.arg(9));
        assertNull(upd.arg(10));
        assertEquals(1, ((Number) upd.arg(11)).intValue());
        assertEquals(NOW, upd.arg(12));
        assertEquals("ALT-A", upd.arg(13));
        assertTrue(upd.sql.contains("has_live_occurrence=CASE WHEN ? THEN 1 ELSE has_live_occurrence END"));
        assertEquals(0, db.countContaining("INSERT INTO alert_disposition"));
        assertEquals(0, db.countContaining("INSERT INTO realtime_alert"));
        RecordingJdbc.Call outbox = db.onlyCallContaining("INSERT INTO alert_event_outbox");
        assertEquals("ALERT.UPDATED", outbox.arg(3));
        Map<String, Object> pdata = (Map<String, Object>) RiskJson.parseData(String.valueOf(outbox.arg(5))).get("data");
        assertEquals("OPEN", pdata.get("status"));
        assertEquals(3, ((Number) pdata.get("occurrenceCount")).intValue());
    }

    @Test
    void terminalAccumulateForMediumRuleKeepsTerminalStatusAndWritesNoOutbox() throws Exception {
        fx.latest = latest("ALT-T", "RESOLVED", 1, 2, 0, "2026-12-26 11:50:00.000", 1);
        AlertHit hit = bigHit("EVT-TERM", false);
        AlertSinkCore.SinkResult r;
        try (Connection conn = conn()) {
            r = AlertSinkCore.process(conn, hit, RiskRuleCatalog.require("BIG_AMOUNT"), "RUN-1");
        }
        assertEquals(DedupePlanner.Kind.ACCUMULATE_TERMINAL, r.kind);
        assertEquals("ALT-T", r.alertId);
        assertEquals(3, r.occurrenceCount);
        assertEquals(1, db.countContaining("UPDATE realtime_alert SET occurrence_count=occurrence_count+1"));
        assertTrue(db.onlyCallContaining("UPDATE realtime_alert SET occurrence_count=occurrence_count+1")
                .sql.contains("status=") == false, "accumulate must not change status");
        assertEquals(0, db.countContaining("INSERT INTO alert_event_outbox"));
        assertEquals(0, db.countContaining("INSERT INTO alert_disposition"));
        assertEquals(0, db.countContaining("INSERT INTO realtime_alert"));
    }

    @Test
    void highRiskTerminalWithinWindowReopensClearsFieldsAndWritesReopenedDispositionAndOutbox() throws Exception {
        fx.latest = latest("ALT-R", "RESOLVED", 1, 2, 1, "2026-12-26 11:50:00.000", 1);
        AlertHit hit = streamHit("EVT-REOPEN", false);
        AlertSinkCore.SinkResult r;
        try (Connection conn = conn()) {
            r = AlertSinkCore.process(conn, hit, RiskRuleCatalog.require("STREAM-001"), "RUN-1");
        }
        assertEquals(DedupePlanner.Kind.REOPEN, r.kind);
        assertEquals("ALT-R", r.alertId);
        assertEquals(3, r.occurrenceCount);
        assertEquals(2, r.reopenCount);
        RecordingJdbc.Call upd = db.onlyCallContaining("UPDATE realtime_alert SET status='OPEN'");
        assertTrue(upd.sql.contains("owner=NULL"));
        assertTrue(upd.sql.contains("escalated=0"));
        assertTrue(upd.sql.contains("pending_review_by=NULL"));
        assertTrue(upd.sql.contains("close_result=NULL"));
        assertTrue(upd.sql.contains("suppressed_until=NULL"));
        assertTrue(upd.sql.contains("reopen_count=reopen_count+1"));
        assertEquals(15, upd.args.size());
        String dueAt = "2026-12-26 16:00:00.000"; // now + 240m (HIGH)
        assertEquals(dueAt, upd.arg(1));
        assertEquals(NOW, upd.arg(2));
        assertEquals("2026-12-26 23:00:00.000", upd.arg(3));
        assertEquals("2026-12-26 23:00:00.000", upd.arg(4));
        assertEquals(NOW, upd.arg(5));
        assertEquals(hit.detectedAt, upd.arg(6));
        assertEquals(hit.detectedAt, upd.arg(7));
        assertEquals(1, ((Number) upd.arg(13)).intValue());
        assertEquals(NOW, upd.arg(14));
        assertEquals("ALT-R", upd.arg(15));

        RecordingJdbc.Call disp = db.onlyCallContaining("INSERT INTO alert_disposition");
        assertEquals("REOPENED", disp.arg(3));
        assertEquals("RESOLVED", disp.arg(4));
        assertEquals("OPEN", disp.arg(5));
        assertEquals(dueAt, disp.arg(6));
        Map<String, Object> state = RiskJson.parseData(String.valueOf(disp.arg(7)));
        assertEquals("OPEN", state.get("status"));
        assertNull(state.get("owner"), "REOPEN snapshot explicitly clears owner");
        assertEquals(dueAt, state.get("dueAt"));
        assertEquals(false, state.get("escalated"));
        assertNull(state.get("closed"));
        assertNull(state.get("pendingReview"));
        assertEquals(2, ((Number) state.get("reopenCount")).intValue());

        RecordingJdbc.Call outbox = db.onlyCallContaining("INSERT INTO alert_event_outbox");
        assertEquals("ALERT.UPDATED", outbox.arg(3));
        Map<String, Object> pdata = (Map<String, Object>) RiskJson.parseData(String.valueOf(outbox.arg(5))).get("data");
        assertEquals("OPEN", pdata.get("status"));
        assertEquals(3, ((Number) pdata.get("occurrenceCount")).intValue());
        assertEquals(0, db.countContaining("INSERT INTO realtime_alert"));
    }

    @Test
    void suppressionOnActiveAlertCountsOccurrenceMarksObservedSuppressedAndEmitsNothing() throws Exception {
        fx.latest = latest("ALT-S", "OPEN", 1, 2, 0, "2026-12-26 11:50:00.000", 1);
        fx.suppression = new Object[]{"ASP-1", "2026-12-26 13:00:00.000"};
        AlertHit hit = bigHit("EVT-SUP", false);
        AlertSinkCore.SinkResult r;
        try (Connection conn = conn()) {
            r = AlertSinkCore.process(conn, hit, RiskRuleCatalog.require("BIG_AMOUNT"), "RUN-1");
        }
        assertEquals(DedupePlanner.Kind.SUPPRESSED, r.kind);
        assertFalse(r.duplicate);
        assertEquals("ALT-S", r.alertId);
        assertEquals(3, r.occurrenceCount);
        RecordingJdbc.Call occ = db.onlyCallContaining("INSERT INTO alert_occurrence");
        Map<String, Object> observed = RiskJson.parseData(String.valueOf(occ.arg(18)));
        assertEquals(true, observed.get("suppressed"));
        assertNotNull(observed.get("expected"), "original observed fields preserved");
        assertNotNull(observed.get("lookups"));
        assertTrue(db.countContaining("UPDATE realtime_alert SET occurrence_count=occurrence_count+1") == 1);
        assertEquals(0, db.countContaining("INSERT INTO alert_event_outbox"), "suppressed active hit emits no ALERT.UPDATED");
        assertEquals(0, db.countContaining("INSERT INTO alert_disposition"));
        assertEquals(0, db.countContaining("INSERT INTO realtime_alert"));
        assertEquals(0, db.countContaining("SET has_live_occurrence=1, updated_at=?"));
        // observed_json mutation happens on a copy for the request; a second hit with suppression must keep suppressed flag
        AlertHit hit2 = bigHit("EVT-SUP2", false);
        try (Connection conn = conn()) {
            AlertSinkCore.process(conn, hit2, RiskRuleCatalog.require("BIG_AMOUNT"), "RUN-1");
        }
        // Still no outbox (suppression branch has highest priority over active accumulation)
        assertEquals(0, db.countContaining("INSERT INTO alert_event_outbox"));
    }

    @Test
    void suppressionOnTerminalAlertWinsOverReopenAndEmitsNothing() throws Exception {
        fx.latest = latest("ALT-ST", "RESOLVED", 1, 2, 1, "2026-12-26 11:50:00.000", 1);
        fx.suppression = new Object[]{"ASP-2", "2026-12-26 13:00:00.000"};
        AlertHit hit = streamHit("EVT-SUP3", false);
        AlertSinkCore.SinkResult r;
        try (Connection conn = conn()) {
            r = AlertSinkCore.process(conn, hit, RiskRuleCatalog.require("STREAM-001"), "RUN-1");
        }
        assertEquals(DedupePlanner.Kind.SUPPRESSED, r.kind);
        assertEquals("ALT-ST", r.alertId);
        assertEquals(3, r.occurrenceCount);
        assertEquals(0, db.countContaining("UPDATE realtime_alert SET status='OPEN'"), "no REOPEN under suppression");
        assertEquals(0, db.countContaining("INSERT INTO alert_disposition"));
        assertEquals(0, db.countContaining("INSERT INTO alert_event_outbox"));
        assertEquals(1, db.countContaining("UPDATE realtime_alert SET occurrence_count=occurrence_count+1"));
        Map<String, Object> observed = RiskJson.parseData(String.valueOf(db.onlyCallContaining("INSERT INTO alert_occurrence").arg(18)));
        assertEquals(true, observed.get("suppressed"));
    }

    @Test
    void replayNewAlertHasOriginReplayAndNoLiveOccurrenceThenLiveHitLiftsVisibility() throws Exception {
        AlertHit replayHit = bigHit("EVT-RP", true);
        AlertSinkCore.SinkResult r;
        try (Connection conn = conn()) {
            r = AlertSinkCore.process(conn, replayHit, RiskRuleCatalog.require("BIG_AMOUNT"), "RUN-REPLAY");
        }
        RecordingJdbc.Call alert = db.onlyCallContaining("INSERT INTO realtime_alert");
        assertEquals("REPLAY", alert.arg(5));
        assertEquals(0, ((Number) alert.arg(6)).intValue(), "has_live_occurrence=0 for REPLAY-created alert");
        RecordingJdbc.Call occ = db.onlyCallContaining("INSERT INTO alert_occurrence");
        assertEquals(1, ((Number) occ.arg(17)).intValue(), "occurrence.is_replay=1");
        assertEquals("RUN-REPLAY", occ.arg(20));

        // a later LIVE hit on the same (REPLAY-origin) alert: ACCUMULATE_ACTIVE, has_live lifted to 1, origin stays REPLAY
        fx.latest = latest(r.alertId, "OPEN", 1, 1, 0, "2026-12-26 11:50:00.000", 0);
        try (Connection conn = conn()) {
            AlertSinkCore.SinkResult r2 = AlertSinkCore.process(conn, bigHit("EVT-RP-LIVE", false),
                    RiskRuleCatalog.require("BIG_AMOUNT"), "RUN-LIVE");
            assertEquals(DedupePlanner.Kind.ACCUMULATE_ACTIVE, r2.kind);
        }
        List<RecordingJdbc.Call> ups = db.callsContaining("UPDATE realtime_alert SET occurrence_count=occurrence_count+1");
        assertEquals(1, ups.size());
        assertEquals(1, ((Number) ups.get(0).arg(11)).intValue(), "has_live lifted because hit is LIVE");

        // REPLAY hit again while alert has_live=1: must not reset to 0 (CASE WHEN 0 THEN 1 ELSE has_live_occurrence END)
        fx.latest = latest(r.alertId, "OPEN", 1, 2, 0, "2026-12-26 11:50:00.000", 1);
        try (Connection conn = conn()) {
            AlertSinkCore.process(conn, bigHit("EVT-RP-2", true), RiskRuleCatalog.require("BIG_AMOUNT"), "RUN-REPLAY");
        }
        List<RecordingJdbc.Call> ups2 = db.callsContaining("UPDATE realtime_alert SET occurrence_count=occurrence_count+1");
        assertEquals(2, ups2.size());
        assertEquals(0, ((Number) ups2.get(1).arg(11)).intValue());
        assertTrue(ups2.get(1).sql.contains("CASE WHEN ? THEN 1 ELSE has_live_occurrence END"));
    }

    @Test
    void sqlErrorsRollbackAndPropagateInsteadOfBeingSwallowed() {
        fx.latest = null;
        fx.throwOnOccurrence = true;
        try (Connection conn = conn()) {
            SQLException ex = assertThrows(SQLException.class, () -> AlertSinkCore.process(conn,
                    bigHit("EVT-ERR", false), RiskRuleCatalog.require("BIG_AMOUNT"), "RUN-1"));
            assertEquals(1406, ex.getErrorCode());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        assertEquals(0, db.commitCount);
        assertEquals(1, db.rollbackCount);
        assertEquals(0, db.countContaining("INSERT INTO realtime_alert"));

        db.close();
        db = RecordingJdbc.install();
        fx = new Fixture();
        fx.alertInsertError = new SQLException("Invalid JSON text in argument", "22032", 3140);
        db.respond(fx);
        try (Connection conn = conn()) {
            SQLException ex = assertThrows(SQLException.class, () -> AlertSinkCore.process(conn,
                    bigHit("EVT-ERR2", false), RiskRuleCatalog.require("BIG_AMOUNT"), "RUN-1"));
            assertEquals(3140, ex.getErrorCode());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        assertEquals(0, db.commitCount);
        assertEquals(1, db.rollbackCount, "inserted occurrence must be rolled back with the failed alert insert");
        assertEquals(0, db.countContaining("INSERT INTO alert_disposition"));
        assertEquals(0, db.countContaining("INSERT INTO alert_event_outbox"));
    }

    @Test
    void duplicateKeyConflictOnAlertInsertIsNotAbsorbedBySinkCore() {
        fx.latest = null;
        fx.alertInsertError = new SQLException("Duplicate entry for key 'uk_alert_dedupe_cycle'", "23000", 1062);
        try (Connection conn = conn()) {
            SQLException ex = assertThrows(SQLException.class, () -> AlertSinkCore.process(conn,
                    bigHit("EVT-CONFLICT", false), RiskRuleCatalog.require("BIG_AMOUNT"), "RUN-1"));
            assertEquals(1062, ex.getErrorCode());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        assertEquals(0, db.commitCount);
        assertEquals(1, db.rollbackCount);
    }

    @Test
    void terminalOutsideDedupeWindowCreatesNextCycle() throws Exception {
        // last_seen 2 days ago > 60m dedupe window for BIG_AMOUNT
        fx.latest = latest("ALT-OLD", "RESOLVED", 2, 4, 0, "2026-12-24 12:00:00.000", 1);
        AlertSinkCore.SinkResult r;
        try (Connection conn = conn()) {
            r = AlertSinkCore.process(conn, bigHit("EVT-CYCLE", false), RiskRuleCatalog.require("BIG_AMOUNT"), "RUN-1");
        }
        assertEquals(DedupePlanner.Kind.NEW, r.kind);
        assertEquals(3, r.cycleNo);
        assertTrue(r.alertId != null && !r.alertId.equals("ALT-OLD"));
        RecordingJdbc.Call alert = db.onlyCallContaining("INSERT INTO realtime_alert");
        assertEquals(3, ((Number) alert.arg(7)).intValue(), "cycle_no");
        assertEquals(0, db.countContaining("UPDATE realtime_alert SET status='OPEN'"));
        assertEquals(0, db.countContaining("UPDATE realtime_alert SET occurrence_count"));
    }
}
