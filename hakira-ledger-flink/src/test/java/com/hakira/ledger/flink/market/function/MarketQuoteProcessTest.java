package com.hakira.ledger.flink.market.function;

import com.hakira.ledger.flink.market.metrics.MarketMetrics;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.util.RiskJson;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.util.Collector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B2 QuoteEvaluateFunction 流程：lookup 失败规则掩码（watch→WATCH/DAILY；threshold→仅 STOP/TAKE；positions→3 POSITION）、
 * 正确 reasonCode、stale/out-of-scope、缺字段 skip、多账户各一 hit。
 */
class MarketQuoteProcessTest {
    private static final LocalDateTime T = LocalDateTime.of(2026, 12, 28, 10, 30, 0);
    private RecordingJdbc.State db;
    private RiskRunLedger ledger;
    private MarketMetrics metrics;
    private QuoteEvaluateFunction fn;

    @BeforeEach
    void setUp() throws Exception {
        db = RecordingJdbc.install();
        ledger = RiskTestSupport.ledger(db, "SJR-B2-QUOTE-TEST", "LIVE");
        metrics = new MarketMetrics();
        Field f = MarketMetrics.class.getDeclaredField("lastFlushMs");
        f.setAccessible(true);
        f.setLong(metrics, System.currentTimeMillis());
        fn = new QuoteEvaluateFunction(ledger, metrics);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (fn != null) fn.close();
        if (db != null) db.close();
    }

    static final class Collect implements Collector<AlertHit> {
        final List<AlertHit> out = new ArrayList<>();
        @Override public void collect(AlertHit record) { out.add(record); }
        @Override public void close() { }
    }

    private static Map<String, Object> qdata(String price, String changePct, String limitUp, String limitDown, boolean stale) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("code", "600000"); d.put("market", "SSE"); d.put("source", "EASTMONEY_PUSH2");
        d.put("quoteTime", "2026-12-28T10:30:00.000+08:00");
        d.put("fetchedAt", "2026-12-28T10:30:00.500+08:00");
        d.put("isPoc", true); d.put("stale", stale);
        d.put("price", price); d.put("prevClose", "10.00"); d.put("changePct", changePct);
        d.put("high", "10.50"); d.put("low", "9.50"); d.put("limitUp", limitUp); d.put("limitDown", limitDown);
        d.put("volume", 1000); d.put("amount", "1000000.00"); d.put("halted", false);
        d.put("tradeDate", "2026-12-28");
        return d;
    }

    private static NormalizedEvent ev(Map<String, Object> d) {
        return RiskTestSupport.event("EVT-Q-PROC-1", "MARKET.QUOTE_SNAPSHOT", d, T, false);
    }

    /** 通用处理：snapshot insert / eval skip insert / ledger updates。 */
    private static RecordingJdbc.Reply common(RecordingJdbc.Call call) throws SQLException {
        String s = call.oneLineSql();
        if (s.startsWith("INSERT INTO market_quote_snapshot")) return RecordingJdbc.Reply.update(1);
        if (s.startsWith("INSERT INTO alert_eval_skip")) return RecordingJdbc.Reply.update(1);
        if (s.startsWith("UPDATE stream_job_run")) return RecordingJdbc.Reply.update(1);
        return null;
    }

    private List<String[]> skips() {
        List<String[]> out = new ArrayList<>();
        for (RecordingJdbc.Call c : db.callsContaining("INSERT INTO alert_eval_skip")) {
            out.add(new String[]{String.valueOf(c.arg(1)), String.valueOf(c.arg(5))});
        }
        return out;
    }

    private void assertSkipSet(String... expected) {
        Set<String> got = new HashSet<>();
        for (String[] s : skips()) got.add(s[0] + ":" + s[1]);
        Set<String> exp = new HashSet<>(java.util.Arrays.asList(expected));
        assertEquals(exp, got, "eval skips rule:reason");
    }

    @Test
    void watchLookupFailureMasksWatchAndDailyMoveAndWritesWatchReasonCode() throws Exception {
        db.respond(call -> {
            RecordingJdbc.Reply r = common(call);
            if (r != null) return r;
            String s = call.oneLineSql();
            if (s.startsWith("SELECT (SELECT COUNT(*) FROM trade_position WHERE code=? AND qty_total>0)")) {
                return RecordingJdbc.Reply.rows(new Object[]{0, 1});
            }
            if (s.startsWith("SELECT code, enabled, alert_below_price, alert_above_price, change_pct_abs, note FROM market_watch_item")) {
                throw new SQLException("watch lookup failed", "HY000", 0);
            }
            throw new AssertionError("unexpected SQL: " + s);
        });
        fn.open(new Configuration());
        Collect c = new Collect();
        // changePct=6.0 would hit RULE_DEFAULT 5.0 if evaluator fell back; watch failed => must NOT hit
        fn.processElement(ev(qdata("9.90", "6.0", "11.00", "9.90", false)), null, c);
        assertEquals(1, c.out.size(), "only QUOTE_LIMIT_REACHED remains evaluated");
        assertEquals("QUOTE_LIMIT_REACHED", c.out.get(0).ruleCode);
        assertTrue(c.out.stream().noneMatch(h -> h.ruleCode.equals("QUOTE_DAILY_MOVE")));
        assertTrue(c.out.stream().noneMatch(h -> h.ruleCode.equals("WATCH_PRICE_THRESHOLD")));
        assertSkipSet("WATCH_PRICE_THRESHOLD:WATCH_ITEM_LOOKUP_FAILED", "QUOTE_DAILY_MOVE:WATCH_ITEM_LOOKUP_FAILED");
        assertEquals(2, metrics.pendingEvalSkips());
        assertEquals(1, metrics.pendingQuotesEvaluated());
        // hit observed scope.manual remains boolean true (watch item exists; thresholds unknown)
        Map<String, Object> obs = RiskJson.parseData(c.out.get(0).observedJson);
        Map<String, Object> scope = (Map<String, Object>) obs.get("scope");
        assertEquals(Boolean.TRUE, scope.get("manual"));
        assertTrue(scope.containsKey("manualThresholds"));
    }

    @Test
    void positionsLookupFailureWritesPositionReasonCodeAndShieldsThreePositionRules() throws Exception {
        db.respond(call -> {
            RecordingJdbc.Reply r = common(call);
            if (r != null) return r;
            String s = call.oneLineSql();
            if (s.startsWith("SELECT (SELECT COUNT(*) FROM trade_position WHERE code=? AND qty_total>0)")) {
                return RecordingJdbc.Reply.rows(new Object[]{1, 0});
            }
            if (s.startsWith("SELECT account_id, qty_total, qty_available, cost_price FROM trade_position WHERE code=?")) {
                throw new SQLException("positions lookup failed", "HY000", 0);
            }
            throw new AssertionError("unexpected SQL: " + s);
        });
        fn.open(new Configuration());
        Collect c = new Collect();
        fn.processElement(ev(qdata("10.00", "6.0", "11.00", "9.00", false)), null, c);
        assertEquals(1, c.out.size());
        assertEquals("QUOTE_DAILY_MOVE", c.out.get(0).ruleCode);
        assertSkipSet("POSITION_COST_BREAK:POSITION_LOOKUP_FAILED", "POSITION_STOP_LOSS:POSITION_LOOKUP_FAILED",
                "POSITION_TAKE_PROFIT:POSITION_LOOKUP_FAILED");
        assertEquals(3, metrics.pendingEvalSkips());
    }

    @Test
    void thresholdLookupFailureOnlyShieldsStopTakeAndStillEvaluatesCostBreak() throws Exception {
        db.respond(call -> {
            RecordingJdbc.Reply r = common(call);
            if (r != null) return r;
            String s = call.oneLineSql();
            if (s.startsWith("SELECT (SELECT COUNT(*) FROM trade_position WHERE code=? AND qty_total>0)")) {
                return RecordingJdbc.Reply.rows(new Object[]{1, 0});
            }
            if (s.startsWith("SELECT account_id, qty_total, qty_available, cost_price FROM trade_position WHERE code=?")) {
                return RecordingJdbc.Reply.rows(new Object[]{"ACC-1", new BigDecimal("600"), new BigDecimal("600"), new BigDecimal("10.580000")});
            }
            if (s.startsWith("SELECT p.portfolio_id, prl.default_stop_loss_pct")) {
                throw new SQLException("thresholds lookup failed", "HY000", 0);
            }
            throw new AssertionError("unexpected SQL: " + s);
        });
        fn.open(new Configuration());
        Collect c = new Collect();
        fn.processElement(ev(qdata("9.90", "0.0", "11.00", "9.00", false)), null, c);
        assertEquals(1, c.out.size(), "POSITION_COST_BREAK must still fire (needs no portfolio threshold)");
        assertEquals("POSITION_COST_BREAK", c.out.get(0).ruleCode);
        assertTrue(c.out.stream().noneMatch(h -> h.ruleCode.startsWith("POSITION_STOP_LOSS") || h.ruleCode.startsWith("POSITION_TAKE_PROFIT")));
        assertSkipSet("POSITION_STOP_LOSS:POSITION_LOOKUP_FAILED", "POSITION_TAKE_PROFIT:POSITION_LOOKUP_FAILED");
        assertFalse(skips().stream().anyMatch(s -> s[0].equals("POSITION_COST_BREAK")), "threshold failure must not write COST_BREAK skip");
        assertEquals(2, metrics.pendingEvalSkips());
    }

    @Test
    void scopeLookupFailureWritesSixLookupFailedSkipsAndNoHits() throws Exception {
        db.respond(call -> {
            RecordingJdbc.Reply r = common(call);
            if (r != null) return r;
            String s = call.oneLineSql();
            if (s.startsWith("SELECT (SELECT COUNT(*) FROM trade_position WHERE code=? AND qty_total>0)")) {
                throw new SQLException("scope lookup failed", "HY000", 0);
            }
            throw new AssertionError("unexpected SQL: " + s);
        });
        fn.open(new Configuration());
        Collect c = new Collect();
        fn.processElement(ev(qdata("9.90", "6.0", "11.00", "9.00", false)), null, c);
        assertTrue(c.out.isEmpty());
        List<String[]> sk = skips();
        assertEquals(6, sk.size());
        assertTrue(sk.stream().allMatch(s -> s[1].equals("LOOKUP_FAILED")));
        assertEquals(6, new HashSet<>(sk.stream().map(s -> s[0]).toList()).size());
        assertEquals(6, metrics.pendingEvalSkips());
        assertEquals(0, metrics.pendingQuotesEvaluated());
    }

    @Test
    void acceptsTencentQtFallbackSourceAndStoresSnapshot() throws Exception {
        db.respond(call -> {
            RecordingJdbc.Reply r = common(call);
            if (r != null) return r;
            throw new AssertionError("unexpected SQL: " + call.oneLineSql());
        });
        fn.open(new Configuration());
        Collect c = new Collect();
        Map<String, Object> d = qdata("9.90", "0.0", "11.00", "9.00", true);
        d.put("source", "TENCENT_QT");
        fn.processElement(ev(d), null, c);
        assertTrue(c.out.isEmpty());
        RecordingJdbc.Call snap = db.onlyCallContaining("INSERT INTO market_quote_snapshot");
        assertEquals("TENCENT_QT", String.valueOf(snap.arg(16)));
        assertEquals(1, metrics.pendingSnapshotsStored());
        assertEquals(0, metrics.pendingQuotesEvaluated());
    }

    @Test
    void staleSnapshotIsStoredButNotEvaluatedAndCountsQuotesStale() throws Exception {
        db.respond(call -> {
            RecordingJdbc.Reply r = common(call);
            if (r != null) return r;
            throw new AssertionError("unexpected SQL: " + call.oneLineSql());
        });
        fn.open(new Configuration());
        Collect c = new Collect();
        fn.processElement(ev(qdata("9.90", "6.0", "11.00", "9.00", true)), null, c);
        assertTrue(c.out.isEmpty());
        assertEquals(0, skips().size());
        RecordingJdbc.Call snap = db.onlyCallContaining("INSERT INTO market_quote_snapshot");
        assertEquals(1, ((Number) snap.arg(18)).intValue(), "stale column = 1");
        assertEquals(1, metrics.pendingQuotesSeen());
        assertEquals(1, metrics.pendingQuotesStale());
        assertEquals(1, metrics.pendingSnapshotsStored());
        assertEquals(0, metrics.pendingQuotesEvaluated());
    }

    @Test
    void outOfScopeIsStoredButNotEvaluatedAndCountsOutOfScope() throws Exception {
        db.respond(call -> {
            RecordingJdbc.Reply r = common(call);
            if (r != null) return r;
            String s = call.oneLineSql();
            if (s.startsWith("SELECT (SELECT COUNT(*) FROM trade_position WHERE code=? AND qty_total>0)")) {
                return RecordingJdbc.Reply.rows(new Object[]{0, 0});
            }
            throw new AssertionError("unexpected SQL: " + s);
        });
        fn.open(new Configuration());
        Collect c = new Collect();
        fn.processElement(ev(qdata("9.90", "6.0", "11.00", "9.00", false)), null, c);
        assertTrue(c.out.isEmpty());
        assertEquals(0, skips().size());
        assertEquals(1, metrics.pendingQuotesOutOfScope());
        assertEquals(0, metrics.pendingQuotesEvaluated());
    }

    @Test
    void priceMissingForAllRulesWritesSixQuotePriceMissingSkips() throws Exception {
        db.respond(call -> {
            RecordingJdbc.Reply r = common(call);
            if (r != null) return r;
            String s = call.oneLineSql();
            if (s.startsWith("SELECT (SELECT COUNT(*) FROM trade_position WHERE code=? AND qty_total>0)")) {
                return RecordingJdbc.Reply.rows(new Object[]{0, 1});
            }
            if (s.startsWith("SELECT code, enabled, alert_below_price, alert_above_price, change_pct_abs, note FROM market_watch_item")) {
                return RecordingJdbc.Reply.rows(new Object[]{"600000", 1, null, null, null, null});
            }
            throw new AssertionError("unexpected SQL: " + s);
        });
        fn.open(new Configuration());
        Collect c = new Collect();
        fn.processElement(ev(qdata(null, "0.0", "11.00", "9.00", false)), null, c);
        assertTrue(c.out.isEmpty());
        List<String[]> sk = skips();
        assertEquals(6, sk.size());
        assertTrue(sk.stream().allMatch(s -> s[1].equals("QUOTE_PRICE_MISSING")));
    }

    @Test
    void changePctMissingAndLimitUnknownProduceSpecificSkipsNoHits() throws Exception {
        db.respond(call -> {
            RecordingJdbc.Reply r = common(call);
            if (r != null) return r;
            String s = call.oneLineSql();
            if (s.startsWith("SELECT (SELECT COUNT(*) FROM trade_position WHERE code=? AND qty_total>0)")) {
                return RecordingJdbc.Reply.rows(new Object[]{0, 1});
            }
            if (s.startsWith("SELECT code, enabled, alert_below_price, alert_above_price, change_pct_abs, note FROM market_watch_item")) {
                return RecordingJdbc.Reply.rows(new Object[]{"600000", 1, null, null, null, null});
            }
            throw new AssertionError("unexpected SQL: " + s);
        });
        fn.open(new Configuration());
        Collect c = new Collect();
        fn.processElement(ev(qdata("10.00", null, null, null, false)), null, c);
        assertTrue(c.out.isEmpty());
        assertSkipSet("QUOTE_DAILY_MOVE:QUOTE_CHANGE_PCT_MISSING", "QUOTE_LIMIT_REACHED:QUOTE_LIMIT_UNKNOWN");
    }

    @Test
    void multiAccountPositionsEachHitOnce() throws Exception {
        db.respond(call -> {
            RecordingJdbc.Reply r = common(call);
            if (r != null) return r;
            String s = call.oneLineSql();
            if (s.startsWith("SELECT (SELECT COUNT(*) FROM trade_position WHERE code=? AND qty_total>0)")) {
                return RecordingJdbc.Reply.rows(new Object[]{2, 0});
            }
            if (s.startsWith("SELECT account_id, qty_total, qty_available, cost_price FROM trade_position WHERE code=?")) {
                return RecordingJdbc.Reply.rows(
                        new Object[]{"ACC-1", new BigDecimal("600"), new BigDecimal("600"), new BigDecimal("10.580000")},
                        new Object[]{"ACC-2", new BigDecimal("100"), new BigDecimal("100"), new BigDecimal("10.580000")});
            }
            if (s.startsWith("SELECT p.portfolio_id, prl.default_stop_loss_pct")) {
                return RecordingJdbc.Reply.rows();
            }
            throw new AssertionError("unexpected SQL: " + s);
        });
        fn.open(new Configuration());
        Collect c = new Collect();
        fn.processElement(ev(qdata("9.90", "0.0", "11.00", "9.00", false)), null, c);
        assertEquals(2, c.out.size());
        for (AlertHit h : c.out) assertEquals("POSITION_COST_BREAK", h.ruleCode);
        assertEquals(Set.of("ACC-1:600000", "ACC-2:600000"),
                Set.of(c.out.get(0).subjectId, c.out.get(1).subjectId));
        assertFalse(c.out.get(0).occurrenceKey.equals(c.out.get(1).occurrenceKey));
        Map<String, Object> actual = RiskJson.parseData(c.out.get(0).actualJson);
        assertEquals("-0.06427", actual.get("unrealizedPnlPct"));
        Map<String, Object> obs = RiskJson.parseData(c.out.get(0).observedJson);
        Map<String, Object> scope = (Map<String, Object>) obs.get("scope");
        assertEquals(Boolean.FALSE, scope.get("manual"));
        assertNull(scope.get("manualThresholds"));
        assertEquals(2, ((List<?>) obs.get("positions")).size());
    }
}