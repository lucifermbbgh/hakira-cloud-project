package com.hakira.ledger.quant.research.mapper;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** PHASE3-07 UniverseSnapshot 读写 + 冻结过滤用的市场只读查询。 */
@Repository
@RequiredArgsConstructor
public class ResearchUniverseRepository {
    private final JdbcTemplate jdbcTemplate;

    private static final String HEADER_COLS = "universe_snapshot_id, universe_kind, as_of_date, dataset_version_id, " +
            "industry_snapshot_id, industry_code, include_descendants, filters_json, checksum, checksum_version, " +
            "base_count, code_count, excluded_count, excluded_summary_json, limitations_json, status, " +
            "created_by, created_at, frozen_at";

    public Map<String, Object> findByChecksum(String checksum) {
        List<Map<String, Object>> l = jdbcTemplate.queryForList("SELECT " + HEADER_COLS + " FROM quant_universe_snapshot WHERE checksum=?", checksum);
        return l.isEmpty() ? null : l.get(0);
    }

    public Map<String, Object> findById(String id) {
        List<Map<String, Object>> l = jdbcTemplate.queryForList("SELECT " + HEADER_COLS + " FROM quant_universe_snapshot WHERE universe_snapshot_id=?", id);
        return l.isEmpty() ? null : l.get(0);
    }

    public Map<String, Object> lockUniverse(String id) {
        List<Map<String, Object>> l = jdbcTemplate.queryForList("SELECT " + HEADER_COLS + " FROM quant_universe_snapshot WHERE universe_snapshot_id=? FOR UPDATE", id);
        return l.isEmpty() ? null : l.get(0);
    }

    public List<Map<String, Object>> list(String datasetVersionId, LocalDate asOfDate, String industryCode, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT " + HEADER_COLS + " FROM quant_universe_snapshot WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (datasetVersionId != null && !datasetVersionId.isBlank()) { sql.append(" AND dataset_version_id=?"); args.add(datasetVersionId.trim()); }
        if (asOfDate != null) { sql.append(" AND as_of_date=?"); args.add(java.sql.Date.valueOf(asOfDate)); }
        if (industryCode != null && !industryCode.isBlank()) { sql.append(" AND industry_code=?"); args.add(industryCode.trim()); }
        sql.append(" ORDER BY created_at DESC, universe_snapshot_id DESC LIMIT ? OFFSET ?");
        args.add(limit); args.add(offset);
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public long count(String datasetVersionId, LocalDate asOfDate, String industryCode) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_universe_snapshot WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (datasetVersionId != null && !datasetVersionId.isBlank()) { sql.append(" AND dataset_version_id=?"); args.add(datasetVersionId.trim()); }
        if (asOfDate != null) { sql.append(" AND as_of_date=?"); args.add(java.sql.Date.valueOf(asOfDate)); }
        if (industryCode != null && !industryCode.isBlank()) { sql.append(" AND industry_code=?"); args.add(industryCode.trim()); }
        Long n = jdbcTemplate.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    public List<Map<String, Object>> items(String universeId, String code, String industryCode, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT code, name, market, board, industry_code FROM quant_universe_snapshot_item WHERE universe_snapshot_id=?");
        List<Object> args = new ArrayList<>(); args.add(universeId);
        if (code != null && !code.isBlank()) { sql.append(" AND code=?"); args.add(code.trim()); }
        if (industryCode != null && !industryCode.isBlank()) { sql.append(" AND industry_code=?"); args.add(industryCode.trim()); }
        sql.append(" ORDER BY code ASC LIMIT ? OFFSET ?"); args.add(limit); args.add(offset);
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public long countItems(String universeId, String code, String industryCode) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_universe_snapshot_item WHERE universe_snapshot_id=?");
        List<Object> args = new ArrayList<>(); args.add(universeId);
        if (code != null && !code.isBlank()) { sql.append(" AND code=?"); args.add(code.trim()); }
        if (industryCode != null && !industryCode.isBlank()) { sql.append(" AND industry_code=?"); args.add(industryCode.trim()); }
        Long n = jdbcTemplate.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    public List<String> itemCodes(String universeId) {
        return jdbcTemplate.queryForList("SELECT code FROM quant_universe_snapshot_item WHERE universe_snapshot_id=? ORDER BY code ASC", String.class, universeId);
    }

    public int insertHeader(Map<String, Object> row) {
        List<String> cols = new ArrayList<>(row.keySet());
        StringBuilder sql = new StringBuilder("INSERT INTO quant_universe_snapshot (" + String.join(",", cols) + ") VALUES (");
        for (int i = 0; i < cols.size(); i++) { if (i > 0) sql.append(','); sql.append('?'); }
        sql.append(')');
        Object[] args = new Object[cols.size()];
        for (int i = 0; i < cols.size(); i++) args[i] = row.get(cols.get(i));
        return jdbcTemplate.update(sql.toString(), args);
    }

    public void insertItems(String universeId, List<Map<String, Object>> items) {
        if (items == null || items.isEmpty()) return;
        List<Object[]> args = new ArrayList<>();
        for (Map<String, Object> it : items) {
            args.add(new Object[]{universeId, it.get("code"), it.get("name"), it.get("market"), it.get("board"), it.get("industryCode")});
        }
        jdbcTemplate.batchUpdate("INSERT INTO quant_universe_snapshot_item(universe_snapshot_id, code, name, market, board, industry_code) VALUES (?,?,?,?,?,?)", args);
    }

    public List<Map<String, Object>> allInstruments() {
        return jdbcTemplate.queryForList("SELECT code, name, market, board, asset_type FROM market_instrument ORDER BY code");
    }

    public List<LocalDate> recentOpenDays(LocalDate asOf, int limit) {
        List<java.sql.Date> ds = jdbcTemplate.queryForList("SELECT trade_date FROM market_calendar WHERE is_open=1 AND trade_date<=? ORDER BY trade_date DESC LIMIT ?",
                java.sql.Date.class, java.sql.Date.valueOf(asOf), limit);
        List<LocalDate> out = new ArrayList<>();
        for (java.sql.Date d : ds) out.add(d.toLocalDate());
        return out;
    }

    public List<Map<String, Object>> barsForDate(LocalDate tradeDate) {
        return jdbcTemplate.queryForList("SELECT code, trade_status FROM market_daily_bar WHERE trade_date=?", java.sql.Date.valueOf(tradeDate));
    }

    public List<Map<String, Object>> amountsForDays(List<LocalDate> days) {
        if (days == null || days.isEmpty()) return List.of();
        StringBuilder sql = new StringBuilder("SELECT code, trade_date, amount FROM market_daily_bar WHERE trade_date IN (");
        List<Object> args = new ArrayList<>();
        for (int i = 0; i < days.size(); i++) { if (i > 0) sql.append(','); sql.append('?'); args.add(java.sql.Date.valueOf(days.get(i))); }
        sql.append(')');
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public long countAll() {
        Long n = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM quant_universe_snapshot", Long.class);
        return n == null ? 0L : n;
    }
}