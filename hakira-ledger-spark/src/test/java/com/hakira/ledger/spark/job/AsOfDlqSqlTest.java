package com.hakira.ledger.spark.job;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** PHASE3-02 B0: 日终 DAILY_DLQ_OPEN 的 as-of SQL 条件与边界矩阵（不依赖 Docker/MySQL）。 */
class AsOfDlqSqlTest {

    private static final LocalDate T = LocalDate.parse("2026-12-28");
    private static final LocalDateTime AS_OF = LocalDateTime.parse("2026-12-28T18:00:00.123");

    private static DailyStreamCloseOptions options() {
        return DailyStreamCloseOptions.parse(new String[]{
                "--tradeDate", "2026-12-28",
                "--asOf", "2026-12-28T18:00:00.123",
                "--triggeredBy", "unit-test"
        });
    }

    private static DailyQualityRules.QualityResult find(List<DailyQualityRules.QualityResult> rs, String code) {
        return rs.stream().filter(r -> r.ruleCode.equals(code)).findFirst().orElseThrow();
    }

    /** 与 SQL 条件等价：first_seen_at <= asOf AND (resolved_at IS NULL OR resolved_at > asOf)。 */
    private static boolean asOfOpen(LocalDateTime firstSeenAt, LocalDateTime resolvedAt, LocalDateTime asOf) {
        return !firstSeenAt.isAfter(asOf) && (resolvedAt == null || resolvedAt.isAfter(asOf));
    }

    @Test
    void dlqOpenCountBindsTradeDayWindowAndAsOfTwice() throws Exception {
        DailyStreamCloseOptions o = options();
        String asOfDb = DailyStreamCloseJob.DB_FMT.format(o.asOf);
        assertEquals("2026-12-28 18:00:00.123", asOfDb);

        Connection conn = mock(Connection.class);
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(conn.prepareStatement(anyString())).thenReturn(ps);
        when(ps.executeQuery()).thenReturn(rs);
        when(rs.next()).thenReturn(true);
        when(rs.getLong(1)).thenReturn(3L);

        assertEquals(3L, DailyStreamCloseJob.dlqOpenCount(conn, o, asOfDb));

        ArgumentCaptor<String> sqlCap = ArgumentCaptor.forClass(String.class);
        verify(conn).prepareStatement(sqlCap.capture());
        String sql = sqlCap.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(sql.contains("SELECT COUNT(*) FROM stream_dlq_event"), sql);
        assertTrue(sql.contains("first_seen_at >= ?"), "T 日窗口下界: " + sql);
        assertTrue(sql.contains("first_seen_at < ?"), "T 日窗口上界（[T,T+1)）: " + sql);
        assertTrue(sql.contains("first_seen_at <= ?"), "登记时刻必须 <= asOf（含等号）: " + sql);
        assertTrue(sql.contains("(resolved_at IS NULL OR resolved_at > ?)"), "未关闭或 asOf 之后才关闭: " + sql);
        assertFalse(sql.contains("status"), "as-of 判定不得读取当前 status: " + sql);

        ArgumentCaptor<Integer> idx = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<String> val = ArgumentCaptor.forClass(String.class);
        verify(ps, times(4)).setString(idx.capture(), val.capture());
        Map<Integer, String> bound = new HashMap<>();
        for (int i = 0; i < idx.getAllValues().size(); i++) {
            bound.put(idx.getAllValues().get(i), val.getAllValues().get(i));
        }
        assertEquals("2026-12-28 00:00:00.000", bound.get(1));
        assertEquals("2026-12-29 00:00:00.000", bound.get(2));
        assertEquals(asOfDb, bound.get(3));
        assertEquals(asOfDb, bound.get(4));
        verify(rs).next();
        verify(rs).close();
        verify(ps).close();
    }

    @Test
    void dlqOpenCountReturnsZeroWhenNoOpenRow() throws Exception {
        DailyStreamCloseOptions o = options();
        String asOfDb = DailyStreamCloseJob.DB_FMT.format(o.asOf);
        Connection conn = mock(Connection.class);
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(conn.prepareStatement(anyString())).thenReturn(ps);
        when(ps.executeQuery()).thenReturn(rs);
        when(rs.next()).thenReturn(true);
        when(rs.getLong(1)).thenReturn(0L);

        assertEquals(0L, DailyStreamCloseJob.dlqOpenCount(conn, o, asOfDb));
        verify(ps, times(4)).setString(org.mockito.ArgumentMatchers.anyInt(), anyString());
    }

    @Test
    void dlqOpenCountPropagatesSqlException() throws Exception {
        DailyStreamCloseOptions o = options();
        String asOfDb = DailyStreamCloseJob.DB_FMT.format(o.asOf);
        Connection conn = mock(Connection.class);
        when(conn.prepareStatement(anyString())).thenThrow(new SQLException("db down", "08001", 0));

        SQLException ex = assertThrows(SQLException.class,
                () -> DailyStreamCloseJob.dlqOpenCount(conn, o, asOfDb));
        assertEquals("08001", ex.getSQLState());
    }

    @Test
    void asOfOpenBoundaryMatrixMatchesSqlOperatorStrictness() {
        LocalDateTime before = AS_OF.minusSeconds(60);
        LocalDateTime after = AS_OF.plusNanos(1_000_000);

        assertTrue(asOfOpen(before, null, AS_OF), "未关闭 → OPEN");
        assertTrue(asOfOpen(AS_OF, null, AS_OF), "first_seen_at == asOf 计入（<=）");
        assertTrue(asOfOpen(before, after, AS_OF), "resolved_at > asOf → 当时仍 OPEN");
        assertTrue(asOfOpen(before, AS_OF.plusSeconds(3600), AS_OF));
        assertFalse(asOfOpen(after, null, AS_OF), "first_seen_at > asOf 不计（asOf 之后才登记）");
        assertFalse(asOfOpen(before, AS_OF, AS_OF), "resolved_at == asOf 不计（严格 >）");
        assertFalse(asOfOpen(before, AS_OF.minusNanos(1_000_000), AS_OF), "resolved_at < asOf 时已关闭，不计");
    }

    @Test
    void asOfOpenCountDrivesDailyDlqOpenRule() {
        LocalDateTime[][] rows = {
                {AS_OF.minusSeconds(60), null},
                {AS_OF, null},
                {AS_OF.minusSeconds(60), AS_OF.plusNanos(1_000_000)},
                {AS_OF.plusNanos(1_000_000), null},
                {AS_OF.minusSeconds(60), AS_OF},
                {AS_OF.minusSeconds(60), AS_OF.minusNanos(1_000_000)},
        };
        long open = Arrays.stream(rows).filter(r -> asOfOpen(r[0], r[1], AS_OF)).count();
        assertEquals(3, open, "6 行里只有 3 行在 asOf 时点为 OPEN");

        List<DailyQualityRules.QualityResult> failed = DailyQualityRules.evaluate(
                5, 0, open, false, null, "cs", AS_OF, T, AS_OF.plusSeconds(30));
        assertEquals("FAIL", find(failed, "DAILY_DLQ_OPEN").status);
        assertEquals("FAIL", DailyQualityRules.overall(failed));

        List<DailyQualityRules.QualityResult> passed = DailyQualityRules.evaluate(
                5, 0, 0, false, null, "cs", AS_OF, T, AS_OF.plusSeconds(30));
        assertEquals("PASS", find(passed, "DAILY_DLQ_OPEN").status);
        assertEquals("PASS", DailyQualityRules.overall(passed));
    }
}
