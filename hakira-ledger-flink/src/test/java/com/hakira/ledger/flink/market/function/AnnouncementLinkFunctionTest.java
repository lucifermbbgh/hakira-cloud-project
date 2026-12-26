package com.hakira.ledger.flink.market.function;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.market.metrics.MarketMetrics;
import com.hakira.ledger.flink.market.model.AnnouncementData;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;
import com.hakira.ledger.flink.risk.util.RiskJson;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.apache.flink.configuration.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** B2 公告 link 事务（RecordingJdbc）：新公告+持仓 → revision/link/PENDING_REVIEW；校验失败 → DLQ。 */
class AnnouncementLinkFunctionTest {
    private static final LocalDateTime T = LocalDateTime.of(2026, 12, 28, 10, 30, 0);
    private RecordingJdbc.State db;
    private RiskRunLedger ledger;
    private AnnouncementLinkFunction fn;

    @BeforeEach
    void setUp() throws Exception {
        db = RecordingJdbc.install();
        ledger = RiskTestSupport.ledger(db, "SJR-B2-ANN-TEST", "LIVE");
        fn = new AnnouncementLinkFunction(ledger, new MarketMetrics());
    }

    @AfterEach
    void tearDown() throws Exception {
        if (fn != null) fn.close();
        if (db != null) db.close();
    }

    private static Map<String, Object> annData() {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("announcementId", "1200000001");
        d.put("source", "CNINFO");
        d.put("title", "贵州茅台：2026年度业绩预告");
        d.put("url", "https://www.cninfo.com.cn/new/disclosure/detail?stockCode=600519&announcementId=1200000001");
        d.put("publishedAt", "2026-12-28T10:30:00.000+08:00");
        d.put("fetchedAt", "2026-12-28T10:30:00.500+08:00");
        d.put("contentHash", "a".repeat(64));
        d.put("codes", List.of("600519"));
        return d;
    }

    private static NormalizedEvent ev(Map<String, Object> data) {
        return RiskTestSupport.event("EVT-ANN-1", "ANNOUNCEMENT.PUBLISHED", data, T, false);
    }

    @Test
    void newAnnouncementWithHoldingCreatesLinkRevisionAndPendingReview() throws Exception {
        final String[] sqls = {""};
        db.respond(call -> {
            String s = call.oneLineSql();
            sqls[0] = s;
            if (s.startsWith("SELECT title, url, pdf_url, published_at")) return RecordingJdbc.Reply.rows();
            if (s.startsWith("INSERT INTO announcement_event (")) return RecordingJdbc.Reply.update(1);
            if (s.startsWith("INSERT INTO announcement_revision")) return RecordingJdbc.Reply.update(1);
            if (s.startsWith("SELECT code, name, market, asset_type, status FROM market_instrument")) {
                return RecordingJdbc.Reply.rows(new Object[]{"600519", "贵州茅台", "SSE", "STOCK", "ACTIVE"});
            }
            if (s.startsWith("SELECT (SELECT COUNT(*) FROM trade_position WHERE code=? AND qty_total>0)")) {
                return RecordingJdbc.Reply.rows(new Object[]{1, 0});
            }
            if (s.startsWith("SELECT link_status FROM announcement_event_stock")) return RecordingJdbc.Reply.rows();
            if (s.startsWith("SELECT account_id, qty_total, qty_available, cost_price FROM trade_position WHERE code=?")) {
                return RecordingJdbc.Reply.rows(new Object[]{"ACC-1", new BigDecimal("600"), new BigDecimal("600"), new BigDecimal("10.580000")});
            }
            if (s.startsWith("SELECT price, quote_time, source, stale FROM market_quote_snapshot")) {
                return RecordingJdbc.Reply.rows(new Object[]{new BigDecimal("10.5000"), "2026-12-28 10:29:00.000", "EASTMONEY_PUSH2", 0});
            }
            if (s.startsWith("SELECT portfolio_id FROM portfolio WHERE account_id=?")) {
                return RecordingJdbc.Reply.rows(new Object[]{"PF-001"});
            }
            if (s.startsWith("SELECT pi.portfolio_id FROM portfolio p JOIN portfolio_item pi")) {
                return RecordingJdbc.Reply.rows(new Object[]{"PF-001"});
            }
            if (s.startsWith("SELECT cash_total FROM trade_account")) return RecordingJdbc.Reply.rows(new Object[]{new BigDecimal("10000.00")});
            if (s.startsWith("SELECT code, qty_total, qty_available, cost_price FROM trade_position WHERE account_id=?")) {
                return RecordingJdbc.Reply.rows(new Object[]{"600519", new BigDecimal("600"), new BigDecimal("600"), new BigDecimal("10.580000")});
            }
            if (s.startsWith("INSERT INTO announcement_event_stock")) return RecordingJdbc.Reply.update(1);
            if (s.startsWith("SELECT COUNT(*) FROM announcement_event_stock s WHERE s.announcement_key=?")) {
                return RecordingJdbc.Reply.rows(new Object[]{1});
            }
            if (s.startsWith("SELECT COUNT(*) FROM announcement_event_stock WHERE announcement_key=?")) {
                return RecordingJdbc.Reply.rows(new Object[]{0});
            }
            if (s.startsWith("UPDATE announcement_event SET review_status=?")) return RecordingJdbc.Reply.update(1);
            if (s.startsWith("UPDATE stream_job_run")) return RecordingJdbc.Reply.update(1);
            throw new AssertionError("unexpected SQL: " + s);
        });
        fn.open(new Configuration());
        fn.processElement(ev(annData()), null, null);

        assertEquals(1, db.commitCount);
        assertEquals(0, db.rollbackCount);
        RecordingJdbc.Call insEvent = db.onlyCallContaining("INSERT INTO announcement_event (");
        assertEquals("ANN-" + AnnouncementData.keyOf("CNINFO", "1200000001").substring(4), insEvent.arg(1));
        assertEquals("CNINFO", insEvent.arg(2));
        assertEquals("[\"600519\"]", insEvent.arg(13));
        assertEquals("NOT_LINKED", insEvent.arg(20));
        RecordingJdbc.Call insRev = db.onlyCallContaining("INSERT INTO announcement_revision");
        assertEquals(1, ((Number) insRev.arg(2)).intValue());
        assertEquals("EVT-ANN-1", insRev.arg(4));
        RecordingJdbc.Call insLink = db.onlyCallContaining("INSERT INTO announcement_event_stock");
        assertEquals("600519", insLink.arg(2));
        assertEquals("HOLDING", insLink.arg(3));
        String holdingsJson = String.valueOf(insLink.arg(4));
        assertTrue(holdingsJson.contains("\"accountId\":\"ACC-1\""), holdingsJson);
        assertTrue(holdingsJson.contains("\"weightPct\":\"0.3865\""), holdingsJson);
        assertTrue(holdingsJson.contains("\"portfolioIds\":[\"PF-001\"]"), holdingsJson);
        assertNull(insLink.arg(5), "watch_json null for holding-only link");
        assertTrue(String.valueOf(insLink.arg(6)).contains("持有：ACC-1"));
        // 新公告有 pending link → PENDING_REVIEW 且清 reviewed 字段
        RecordingJdbc.Call upd = db.onlyCallContaining("UPDATE announcement_event SET review_status=?, pending_since=?, reviewed_by=NULL");
        assertEquals("PENDING_REVIEW", upd.arg(1));
        assertNotNull(upd.arg(2));
        assertTrue(db.callsContaining("UPDATE stream_job_run").size() >= 1, "metrics flush on first op");
    }

    @Test
    void invalidAnnouncementWritesDlqWithoutTransaction() throws Exception {
        db.respond(call -> {
            String s = call.oneLineSql();
            if (s.startsWith("INSERT INTO stream_dlq_event")) return RecordingJdbc.Reply.update(1);
            if (s.startsWith("UPDATE stream_job_run")) return RecordingJdbc.Reply.update(1);
            throw new AssertionError("unexpected SQL: " + s);
        });
        Map<String, Object> d = annData();
        d.remove("title");
        fn.open(new Configuration());
        fn.processElement(ev(d), null, null);
        RecordingJdbc.Call dlq = db.onlyCallContaining("INSERT INTO stream_dlq_event");
        assertEquals("ANNOUNCEMENT_FIELD_MISSING", dlq.arg(5));
        assertEquals("EVT-ANN-1", dlq.arg(4));
        assertEquals(0, db.commitCount);
        assertEquals(0, db.countContaining("INSERT INTO announcement_event"));
    }
}