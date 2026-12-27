package com.hakira.ledger.quant.research.mapper;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** PHASE3-07 基准目录与序列计算所需只读行情。 */
@Repository
@RequiredArgsConstructor
public class ResearchBenchmarkRepository {
    private final JdbcTemplate jdbcTemplate;

    private static final String BENCH_COLS = "benchmark_code, benchmark_name, benchmark_type, index_code, standard_code, " +
            "industry_code, method_version, weighting, source_table, is_poc, is_official, description, status";

    public List<Map<String, Object>> listActiveBenchmarks() {
        return jdbcTemplate.queryForList("SELECT " + BENCH_COLS + " FROM quant_benchmark WHERE status='ACTIVE' ORDER BY benchmark_type, benchmark_code");
    }

    public Map<String, Object> benchmarkByCode(String code) {
        List<Map<String, Object>> l = jdbcTemplate.queryForList("SELECT " + BENCH_COLS + " FROM quant_benchmark WHERE benchmark_code=?", code);
        return l.isEmpty() ? null : l.get(0);
    }

    public List<LocalDate> openDays(LocalDate from, LocalDate to) {
        List<java.sql.Date> ds = jdbcTemplate.queryForList("SELECT trade_date FROM market_calendar WHERE is_open=1 AND trade_date BETWEEN ? AND ? ORDER BY trade_date ASC",
                java.sql.Date.class, java.sql.Date.valueOf(from), java.sql.Date.valueOf(to));
        List<LocalDate> out = new ArrayList<>();
        for (java.sql.Date d : ds) out.add(d.toLocalDate());
        return out;
    }

    public List<Map<String, Object>> indexBars(String indexCode, LocalDate from, LocalDate to) {
        return jdbcTemplate.queryForList("SELECT trade_date, close FROM market_index_bar WHERE index_code=? AND trade_date BETWEEN ? AND ? ORDER BY trade_date ASC",
                indexCode, java.sql.Date.valueOf(from), java.sql.Date.valueOf(to));
    }

    public List<Map<String, Object>> stockBarsForCodes(List<String> codes, LocalDate from, LocalDate to) {
        if (codes == null || codes.isEmpty()) return List.of();
        StringBuilder sql = new StringBuilder("SELECT b.code, b.trade_date, b.close, b.pre_close, b.trade_status " +
                "FROM market_daily_bar b JOIN market_instrument i ON i.code=b.code AND i.asset_type='STOCK' " +
                "WHERE b.code IN (");
        List<Object> args = new ArrayList<>();
        for (int i = 0; i < codes.size(); i++) { if (i > 0) sql.append(','); sql.append('?'); args.add(codes.get(i)); }
        sql.append(") AND b.trade_date BETWEEN ? AND ? ORDER BY b.code ASC, b.trade_date ASC");
        args.add(java.sql.Date.valueOf(from)); args.add(java.sql.Date.valueOf(to));
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }
}