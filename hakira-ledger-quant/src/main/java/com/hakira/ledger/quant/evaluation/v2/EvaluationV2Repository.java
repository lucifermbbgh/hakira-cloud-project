package com.hakira.ledger.quant.evaluation.v2;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-12 评估 v2 只读仓储：读取 trade_fill/trade_account/行情/指数/投入资本；不写库。 */
@Repository
@RequiredArgsConstructor
public class EvaluationV2Repository {
    private final JdbcTemplate jdbc;

    private static Date d(LocalDate v) { return Date.valueOf(v); }
    private static String in(int n) { return String.join(",", Collections.nCopies(n, "?")); }

    public Map<String, Object> findAccount(String accountId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT account_id, initial_cash, cash_total, cash_available FROM trade_account WHERE account_id = ?", accountId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public LocalDate firstFillDate(String accountId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT MIN(trade_date) AS d FROM trade_fill WHERE account_id = ?", accountId);
        Object v = rows.isEmpty() ? null : rows.get(0).get("d");
        return v == null ? null : ((Date) v).toLocalDate();
    }

    public LocalDate lastFillDate(String accountId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT MAX(trade_date) AS d FROM trade_fill WHERE account_id = ?", accountId);
        Object v = rows.isEmpty() ? null : rows.get(0).get("d");
        return v == null ? null : ((Date) v).toLocalDate();
    }

    public List<Map<String, Object>> listFills(String accountId, LocalDate toDate) {
        return jdbc.queryForList("SELECT trade_date, trade_time, code, side, qty, amount, " +
                "commission, stamp_duty, transfer_fee FROM trade_fill " +
                "WHERE account_id = ? AND trade_date <= ? ORDER BY trade_date ASC, trade_time ASC, fill_id ASC",
                accountId, d(toDate));
    }

    public List<LocalDate> tradingDates(LocalDate from, LocalDate to) {
        return jdbc.query("SELECT trade_date FROM market_calendar WHERE is_open = 1 " +
                        "AND trade_date BETWEEN ? AND ? ORDER BY trade_date ASC",
                (rs, i) -> rs.getDate(1).toLocalDate(), d(from), d(to));
    }

    public LocalDate previousTradingDate(LocalDate date) {
        List<LocalDate> rows = jdbc.query("SELECT trade_date FROM market_calendar WHERE is_open = 1 " +
                        "AND trade_date < ? ORDER BY trade_date DESC LIMIT 1",
                (rs, i) -> rs.getDate(1).toLocalDate(), d(date));
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** code + "|" + yyyy-MM-dd -> close. */
    public Map<String, BigDecimal> dailyCloses(Collection<String> codes, LocalDate from, LocalDate to) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        if (codes == null || codes.isEmpty()) return out;
        List<Object> args = new ArrayList<>();
        args.add(d(from)); args.add(d(to)); args.addAll(codes);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT code, trade_date, close FROM market_daily_bar " +
                "WHERE trade_date BETWEEN ? AND ? AND code IN (" + in(codes.size()) + ")", args.toArray());
        for (Map<String, Object> r : rows) {
            LocalDate ld = ((Date) r.get("trade_date")).toLocalDate();
            out.put(r.get("code") + "|" + ld, (BigDecimal) r.get("close"));
        }
        return out;
    }

    /** Latest close on or before the given date for each code; used only to value suspended holdings (no future data). */
    public Map<String, BigDecimal> latestClosesOnOrBefore(Collection<String> codes, LocalDate date) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        if (codes == null || codes.isEmpty()) return out;
        List<Object> args = new ArrayList<>();
        args.add(d(date));
        args.addAll(codes);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT b.code, b.close FROM market_daily_bar b JOIN (" +
                "SELECT code, MAX(trade_date) AS md FROM market_daily_bar WHERE trade_date <= ? AND close IS NOT NULL " +
                "AND code IN (" + in(codes.size()) + ") GROUP BY code) x " +
                "ON b.code = x.code AND b.trade_date = x.md", args.toArray());
        for (Map<String, Object> r : rows) out.put(String.valueOf(r.get("code")), (BigDecimal) r.get("close"));
        return out;
    }

    public Map<String, Object> findBenchmark(String benchmarkCode) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT benchmark_code, benchmark_type, index_code, " +
                "method_version, status FROM quant_benchmark WHERE benchmark_code = ?", benchmarkCode);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Map<LocalDate, BigDecimal> indexCloses(String indexCode, LocalDate from, LocalDate to) {
        Map<LocalDate, BigDecimal> out = new LinkedHashMap<>();
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT trade_date, close FROM market_index_bar " +
                "WHERE index_code = ? AND trade_date BETWEEN ? AND ? ORDER BY trade_date ASC", indexCode, d(from), d(to));
        for (Map<String, Object> r : rows) out.put(((Date) r.get("trade_date")).toLocalDate(), (BigDecimal) r.get("close"));
        return out;
    }

    /** 外部资本注入/撤资：实收资本(4001)且带 TRADE_ACCOUNT 辅助核算的 POSTED 分录。 */
    public List<Map<String, Object>> capitalFlows(String accountId, LocalDate toDate) {
        return jdbc.queryForList("SELECT e.entry_date, e.voucher_no, e.entry_id, l.subject_code, " +
                "COALESCE(l.credit_amount,0) - COALESCE(l.debit_amount,0) AS amount, l.description " +
                "FROM journal_entry e JOIN journal_entry_line l ON l.entry_id = e.entry_id " +
                "JOIN journal_entry_line_aux a ON a.line_id = l.line_id " +
                "WHERE e.status = 'POSTED' AND a.dimension_code = 'TRADE_ACCOUNT' AND a.value_code = ? " +
                "AND l.subject_code = '4001' AND e.entry_date <= ? ORDER BY e.entry_date ASC, e.entry_id ASC",
                accountId, d(toDate));
    }
}
