package com.hakira.ledger.flink.market.rule;

import com.hakira.ledger.flink.market.MarketTestSupport;
import com.hakira.ledger.flink.market.model.QuoteData;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** §4.5 快照写入：普通 INSERT 24 列 + 仅吸收 1062 重复；其它 SQLException 抛出。 */
class MarketQuoteSnapshotWriterTest {
    private RecordingJdbc.State db;

    @BeforeEach
    void setUp() { db = RecordingJdbc.install(); }

    @AfterEach
    void tearDown() { if (db != null) db.close(); }

    private static NormalizedEvent event() {
        NormalizedEvent ev = MarketTestSupport.event("EVT-SNAP-1", "MARKET.QUOTE_SNAPSHOT");
        ev.receivedAt = "2026-12-28 10:30:00.200";
        ev.tradeDate = "2026-12-28";
        return ev;
    }

    @Test
    void insertBindsAll24ColumnsAndReturnsTrue() throws Exception {
        db.respond(call -> RecordingJdbc.Reply.update(1));
        QuoteData q = MarketTestSupport.quote("10.00", "1.5", "11.00", "9.00");
        q.stale = true; q.staleReason = "QUOTE_TIME_OLD";
        try (Connection c = DriverManager.getConnection(db.url, "u", "p")) {
            boolean inserted = MarketQuoteSnapshotWriter.write(c, event(), q, "2026-12-28 10:30:01.000", false, "RUN-1");
            assertTrue(inserted);
        }
        RecordingJdbc.Call call = db.onlyCallContaining("INSERT INTO market_quote_snapshot");
        assertTrue(call.sql.contains("VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)"));
        assertEquals(24, call.args.size());
        assertEquals("EVT-SNAP-1", call.arg(1));
        assertEquals("600000", call.arg(2));
        assertEquals("2026-12-28", call.arg(3));
        assertEquals(new BigDecimal("10.00"), call.arg(4));
        assertEquals(new BigDecimal("1.5"), call.arg(6));
        assertEquals(1000L, ((Number) call.arg(7)).longValue());
        assertEquals(0, ((Number) call.arg(13)).intValue());
        assertEquals("2026-12-28 10:30:00.000", call.arg(14));
        assertEquals("2026-12-28 10:30:00.100", call.arg(15));
        assertEquals("EASTMONEY_PUSH2", call.arg(16));
        assertEquals(1, ((Number) call.arg(17)).intValue());
        assertEquals(1, ((Number) call.arg(18)).intValue());
        assertEquals("QUOTE_TIME_OLD", call.arg(19));
        assertEquals(100L, ((Number) call.arg(20)).longValue(), "quote_age_ms_at_fetch = fetched_at - quote_time");
        assertEquals("2026-12-28 10:30:00.200", call.arg(21));
        assertEquals("2026-12-28 10:30:01.000", call.arg(22));
        assertEquals(0, ((Number) call.arg(23)).intValue());
        assertEquals("RUN-1", call.arg(24));
    }

    @Test
    void duplicateKey1062IsAbsorbedAsDuplicateAndOtherErrorsPropagate() throws Exception {
        db.respond(call -> { throw new SQLException("Duplicate entry for key PRIMARY", "23000", 1062); });
        try (Connection c = DriverManager.getConnection(db.url, "u", "p")) {
            assertFalse(MarketQuoteSnapshotWriter.write(c, event(), MarketTestSupport.quote("10.00", "1.0", "11.00", "9.00"),
                    "2026-12-28 10:30:01.000", true, "RUN-2"));
        }
        Record:
        {
            db.respond(call -> { throw new SQLException("Data too long", "22001", 1406); });
            try (Connection c = DriverManager.getConnection(db.url, "u", "p")) {
                SQLException ex = assertThrows(SQLException.class, () -> MarketQuoteSnapshotWriter.write(c, event(),
                        MarketTestSupport.quote("10.00", "1.0", "11.00", "9.00"), "2026-12-28 10:30:01.000", false, "RUN-3"));
                assertEquals(1406, ex.getErrorCode());
            }
            break Record;
        }
    }
}
