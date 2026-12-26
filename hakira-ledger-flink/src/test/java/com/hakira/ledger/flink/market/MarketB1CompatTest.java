package com.hakira.ledger.flink.market;

import com.hakira.ledger.flink.contract.DlqEventWriter;
import com.hakira.ledger.flink.market.job.MarketRuleCatalogLoader;
import com.hakira.ledger.flink.risk.job.RuleCatalogLoader;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** B2 对 B1/B0 的兼容小改：C1 family 过滤 loader、C5 DLQ writer 精确新增判定（B0 upsert 保留）。 */
class MarketB1CompatTest {
    private RecordingJdbc.State db;

    @BeforeEach
    void setUp() { db = RecordingJdbc.install(); }

    @AfterEach
    void tearDown() { if (db != null) db.close(); }

    @Test
    void c1B1LoaderFiltersOnlyFourB1FamiliesAndMarketLoaderFiltersFamily() throws Exception {
        db.respond(call -> RecordingJdbc.Reply.rows());
        try (Connection c = DriverManager.getConnection(db.url, "u", "p")) {
            RuleCatalogLoader.loadEnabled(c);
            MarketRuleCatalogLoader.loadEnabled(c);
        }
        List<RecordingJdbc.Call> selects = db.callsContaining("FROM alert_rule");
        assertEquals(2, selects.size());
        String b1 = selects.get(0).sql;
        assertTrue(b1.contains("enabled=1"));
        assertTrue(b1.contains("family IN ('AUDIT_STREAM','TRADE_FLOW','CASH_RISK','FREQUENCY')"), b1);
        String market = selects.get(1).sql;
        assertTrue(market.contains("WHERE enabled=1 AND family='MARKET_QUOTE'"), market);
    }

    @Test
    void c5DlqWriterDistinguishesNewInsertFromExistingUpdate() throws Exception {
        final int[] inserts = {0};
        db.respond(call -> {
            String s = call.oneLineSql();
            if (s.startsWith("INSERT INTO stream_dlq_event")) {
                if (!s.contains("ON DUPLICATE KEY")) {
                    inserts[0]++;
                    if (inserts[0] == 1) return RecordingJdbc.Reply.update(1);
                    throw new SQLException("Duplicate entry for key uk_stream_dlq", "23000", 1062);
                }
                return RecordingJdbc.Reply.update(1);
            }
            if (s.startsWith("UPDATE stream_dlq_event SET last_seen_at=CURRENT_TIMESTAMP(3), ingest_run_id=?,")) {
                return RecordingJdbc.Reply.update(1);
            }
            throw new AssertionError("unexpected SQL: " + call);
        });
        try (Connection c = DriverManager.getConnection(db.url, "u", "p")) {
            assertTrue(DlqEventWriter.write(c, "market-quote", 0, 5L, "E1", "MARKET_QUOTE_FIELD_MISSING", "x", "h", "{}", "RUN-1"));
            assertFalse(DlqEventWriter.write(c, "market-quote", 0, 5L, "E1", "MARKET_QUOTE_FIELD_MISSING", "x2", "h", "{}", "RUN-1"));
        }
        List<RecordingJdbc.Call> ups = db.callsContaining("UPDATE stream_dlq_event SET last_seen_at=CURRENT_TIMESTAMP(3), ingest_run_id=?,");
        assertEquals(1, ups.size());
        assertEquals("RUN-1", ups.get(0).arg(1));
        assertEquals("x2", ups.get(0).arg(2));
        assertEquals("market-quote", ups.get(0).arg(3));
        assertEquals(0, ((Number) ups.get(0).arg(4)).intValue());
        assertEquals(5L, ((Number) ups.get(0).arg(5)).longValue());
        assertEquals("MARKET_QUOTE_FIELD_MISSING", ups.get(0).arg(6));
        // B0 兼容 upsert 入口仍输出 ON DUPLICATE KEY 语义
        try (Connection c = DriverManager.getConnection(db.url, "u", "p")) {
            DlqEventWriter.writeUpsert(c, "trade-events", 0, 1L, "E2", "EVENT_ID_CONFLICT", "d", "h", "{}", "RUN-B0");
        }
        assertTrue(db.callsContaining("ON DUPLICATE KEY UPDATE last_seen_at=CURRENT_TIMESTAMP(3)").size() == 1);
    }
}
