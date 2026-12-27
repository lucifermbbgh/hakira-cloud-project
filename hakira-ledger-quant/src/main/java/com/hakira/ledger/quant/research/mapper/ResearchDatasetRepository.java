package com.hakira.ledger.quant.research.mapper;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** PHASE3-07 DatasetVersion 读仓储（构建由 Spark ResearchDatasetBuildJob 写入；quant 只读）。 */
@Repository
@RequiredArgsConstructor
public class ResearchDatasetRepository {
    private final JdbcTemplate jdbcTemplate;

    private static final String COLS = "dataset_version_id, dataset_code, version_no, scope, as_of_date, as_of_time, " +
            "date_from, date_to, row_count, checksum, checksum_version, quality_status, status, source, " +
            "source_refs_json, coverage_summary_json, supersedes_dataset_version_id, run_id, engine_version, created_by, created_at";

    public List<Map<String, Object>> listVersions(String datasetCode, LocalDate asOfDate, String status, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT " + COLS + " FROM quant_dataset_version WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (datasetCode != null && !datasetCode.isBlank()) { sql.append(" AND dataset_code=?"); args.add(datasetCode.trim()); }
        if (asOfDate != null) { sql.append(" AND as_of_date=?"); args.add(java.sql.Date.valueOf(asOfDate)); }
        if (status != null && !status.isBlank()) { sql.append(" AND status=?"); args.add(status.trim()); }
        sql.append(" ORDER BY created_at DESC, dataset_version_id DESC LIMIT ? OFFSET ?");
        args.add(limit); args.add(offset);
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public long countVersions(String datasetCode, LocalDate asOfDate, String status) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_dataset_version WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (datasetCode != null && !datasetCode.isBlank()) { sql.append(" AND dataset_code=?"); args.add(datasetCode.trim()); }
        if (asOfDate != null) { sql.append(" AND as_of_date=?"); args.add(java.sql.Date.valueOf(asOfDate)); }
        if (status != null && !status.isBlank()) { sql.append(" AND status=?"); args.add(status.trim()); }
        Long n = jdbcTemplate.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    public Map<String, Object> findVersion(String id) {
        List<Map<String, Object>> l = jdbcTemplate.queryForList("SELECT " + COLS + " FROM quant_dataset_version WHERE dataset_version_id=?", id);
        return l.isEmpty() ? null : l.get(0);
    }

    public List<Map<String, Object>> components(String datasetVersionId) {
        return jdbcTemplate.queryForList("SELECT component_type, source_table, date_from, date_to, row_count, distinct_code_count, " +
                "checksum, checksum_version, quality_status, detail_json FROM quant_dataset_component WHERE dataset_version_id=? " +
                "ORDER BY FIELD(component_type,'MARKET_DAILY_BAR','MARKET_CALENDAR','MARKET_INDEX_BAR'), component_type", datasetVersionId);
    }

    public List<Map<String, Object>> coverage(String datasetVersionId, LocalDate from, LocalDate to, int limit, int offset) {
        return jdbcTemplate.queryForList("SELECT trade_date, row_count, code_count, reference_code_count, coverage_ratio, " +
                "invalid_row_count, status, detail_json FROM quant_dataset_coverage_daily WHERE dataset_version_id=? " +
                "AND trade_date BETWEEN ? AND ? ORDER BY trade_date ASC LIMIT ? OFFSET ?",
                datasetVersionId, java.sql.Date.valueOf(from), java.sql.Date.valueOf(to), limit, offset);
    }

    public long countCoverage(String datasetVersionId, LocalDate from, LocalDate to) {
        Long n = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM quant_dataset_coverage_daily WHERE dataset_version_id=? " +
                "AND trade_date BETWEEN ? AND ?", Long.class, datasetVersionId, java.sql.Date.valueOf(from), java.sql.Date.valueOf(to));
        return n == null ? 0L : n;
    }

    public List<Map<String, Object>> quality(String datasetVersionId) {
        return jdbcTemplate.queryForList("SELECT rule_code, severity, status, checked_count, failed_count, detail, run_id, as_of " +
                "FROM data_quality_result WHERE dataset=? ORDER BY rule_code ASC, result_id ASC", datasetVersionId);
    }

    public List<Map<String, Object>> lineageEdges(String datasetVersionId) {
        return jdbcTemplate.queryForList("SELECT target_type, target_id, source_type, source_id, relation, job_code, run_id " +
                "FROM data_lineage WHERE target_type='DATASET_VERSION' AND target_id=? ORDER BY lineage_id ASC", datasetVersionId);
    }

    public long countAllVersions() {
        Long n = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM quant_dataset_version", Long.class);
        return n == null ? 0L : n;
    }
}