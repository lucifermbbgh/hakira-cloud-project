package com.hakira.ledger.quant.attribution.brinson;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Read-only repository for PHASE3-12 Brinson attribution. Never writes business data. */
@Repository
@RequiredArgsConstructor
public class BrinsonAttributionRepository {
    private final JdbcTemplate jdbc;

    private static Date d(LocalDate v) { return Date.valueOf(v); }
    private static String in(int n) { return String.join(",", Collections.nCopies(n, "?")); }

    public Map<String, Object> findAccount(String accountId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT account_id, initial_cash, cash_total, cash_available FROM trade_account WHERE account_id = ?", accountId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public LocalDate firstFillDate(String accountId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT MIN(trade_date) AS d FROM trade_fill WHERE account_id = ?", accountId);
        Object v = rows.isEmpty() ? null : rows.get(0).get("d");
        return v == null ? null : ((Date) v).toLocalDate();
    }

    public LocalDate lastFillDate(String accountId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT MAX(trade_date) AS d FROM trade_fill WHERE account_id = ?", accountId);
        Object v = rows.isEmpty() ? null : rows.get(0).get("d");
        return v == null ? null : ((Date) v).toLocalDate();
    }

    public List<LocalDate> tradingDates(LocalDate from, LocalDate to) {
        return jdbc.query("SELECT trade_date FROM market_calendar WHERE is_open = 1 AND trade_date BETWEEN ? AND ? ORDER BY trade_date ASC",
                (rs, i) -> rs.getDate(1).toLocalDate(), d(from), d(to));
    }

    public List<Map<String, Object>> listFills(String accountId, LocalDate to) {
        return jdbc.queryForList("SELECT trade_date, trade_time, code, side, qty, amount, commission, stamp_duty, transfer_fee " +
                "FROM trade_fill WHERE account_id = ? AND trade_date <= ? ORDER BY trade_date ASC, trade_time ASC, fill_id ASC",
                accountId, d(to));
    }

    /** Static research membership; there is only one as_of snapshot in quant_industry_member for this period. */
    public List<Map<String, Object>> industryMembers() {
        return jdbc.queryForList("SELECT DISTINCT code, CASE WHEN industry_code LIKE 'SW21-MED%' THEN 'SW21-MED' " +
                "WHEN industry_code LIKE 'SW21-BANK%' THEN 'SW21-BANK' ELSE industry_code END AS industryCode " +
                "FROM quant_industry_member WHERE industry_code LIKE 'SW21-MED%' OR industry_code LIKE 'SW21-BANK%'");
    }

    /** Medical + semiconductor static membership for the PHASE3-17 internal policy benchmark. */
    public List<Map<String, Object>> industryMembersMedSemi() {
        return jdbc.queryForList("SELECT DISTINCT code, CASE WHEN industry_code LIKE 'SW21-MED%' THEN 'SW21-MED' " +
                "WHEN industry_code = 'SW21-SEMI' THEN 'SW21-SEMI' ELSE industry_code END AS industryCode " +
                "FROM quant_industry_member WHERE industry_code LIKE 'SW21-MED%' OR industry_code = 'SW21-SEMI'");
    }

    /** PHASE3-18 IT服务资格成员快照：只取已发布的108只，不能回退到 quant_industry_member 的当前全行业。 */
    public List<Map<String, Object>> industryMembersItService() {
        return jdbc.queryForList("SELECT DISTINCT code, 'SW21-IT-SERV' AS industryCode " +
                "FROM quant_industry_snapshot_member WHERE snapshot_id = 'IND-SW2021-20261229-da8ab1b1' " +
                "AND industry_code = 'SW21-IT-SERV'");
    }

    public LocalDate membershipAsOf() {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT MAX(as_of_date) AS d FROM quant_industry_member");
        Object v = rows.isEmpty() ? null : rows.get(0).get("d");
        return v == null ? null : ((Date) v).toLocalDate();
    }

    public List<Map<String, Object>> dailyBars(Collection<String> codes, LocalDate from, LocalDate to) {
        if (codes == null || codes.isEmpty()) return List.of();
        List<Object> args = new ArrayList<>();
        args.add(d(from)); args.add(d(to)); args.addAll(codes);
        return jdbc.queryForList("SELECT code, trade_date, close, pre_close, trade_status FROM market_daily_bar " +
                "WHERE trade_date BETWEEN ? AND ? AND code IN (" + in(codes.size()) + ")", args.toArray());
    }
}
