package com.hakira.ledger.quant.research.mapper;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** PHASE3-07 因子目录/版本/批次/值仓储。 */
@Repository
@RequiredArgsConstructor
public class ResearchFactorRepository {
    private final JdbcTemplate jdbcTemplate;

    private static final String BATCH_COLS = "batch_id, metric_code, metric_version, definition_hash, trade_date, " +
            "dataset_version_id, universe_snapshot_id, engine_version, input_checksum, universe_size, value_count, " +
            "missing_count, invalid_count, anomaly_count, coverage_ratio, missing_reasons_json, stats_json, status, " +
            "error_code, error_msg, started_at, finished_at, created_by, created_at";

    public List<Map<String, Object>> listMetrics() {
        return jdbcTemplate.queryForList("SELECT metric_code, metric_name, category, unit, direction, formula, window_days, " +
                "min_history_bars, data_source, dependencies_json, description, version, definition_hash, status, created_at, updated_at " +
                "FROM quant_metric ORDER BY category ASC, metric_code ASC");
    }

    public Map<String, Object> findMetric(String metricCode) {
        List<Map<String, Object>> l = jdbcTemplate.queryForList("SELECT metric_code, metric_name, category, unit, direction, formula, window_days, " +
                "min_history_bars, data_source, dependencies_json, description, version, definition_hash, status, created_at, updated_at " +
                "FROM quant_metric WHERE metric_code=?", metricCode);
        return l.isEmpty() ? null : l.get(0);
    }

    public Map<String, Object> findMetricVersion(String metricCode, String version) {
        List<Map<String, Object>> l = jdbcTemplate.queryForList("SELECT metric_code, version, metric_name, category, unit, direction, formula, " +
                "window_days, min_history_bars, data_source, dependencies_json, description, definition_hash, status, created_by, created_at " +
                "FROM quant_metric_version WHERE metric_code=? AND version=?", metricCode, version);
        return l.isEmpty() ? null : l.get(0);
    }

    public List<Map<String, Object>> listMetricVersions(String metricCode) {
        return jdbcTemplate.queryForList("SELECT metric_code, version, metric_name, category, unit, direction, formula, window_days, " +
                "min_history_bars, data_source, dependencies_json, description, definition_hash, status, created_by, created_at " +
                "FROM quant_metric_version WHERE metric_code=? ORDER BY version ASC", metricCode);
    }

    public long countMetricVersions() {
        Long n = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM quant_metric_version", Long.class);
        return n == null ? 0L : n;
    }

    public Map<String, Object> findReusableBatch(String metricCode, String version, String definitionHash, LocalDate tradeDate,
                                                 String datasetVersionId, String universeSnapshotId, String engineVersion, String inputChecksum) {
        List<Map<String, Object>> l = jdbcTemplate.queryForList("SELECT " + BATCH_COLS + " FROM quant_factor_batch " +
                "WHERE metric_code=? AND metric_version=? AND definition_hash=? AND trade_date=? AND dataset_version_id=? " +
                "AND universe_snapshot_id=? AND engine_version=? AND input_checksum=? AND status='SUCCESS' " +
                "ORDER BY created_at DESC, batch_id DESC LIMIT 1",
                metricCode, version, definitionHash, java.sql.Date.valueOf(tradeDate), datasetVersionId, universeSnapshotId, engineVersion, inputChecksum);
        return l.isEmpty() ? null : l.get(0);
    }

    public int insertBatch(Map<String, Object> row) {
        List<String> cols = new ArrayList<>(row.keySet());
        StringBuilder sql = new StringBuilder("INSERT INTO quant_factor_batch (" + String.join(",", cols) + ") VALUES (");
        for (int i = 0; i < cols.size(); i++) { if (i > 0) sql.append(','); sql.append('?'); }
        sql.append(')');
        Object[] args = new Object[cols.size()];
        for (int i = 0; i < cols.size(); i++) args[i] = row.get(cols.get(i));
        return jdbcTemplate.update(sql.toString(), args);
    }

    public void insertValues(String batchId, List<Map<String, Object>> values) {
        if (values == null || values.isEmpty()) return;
        List<Object[]> args = new ArrayList<>();
        for (Map<String, Object> v : values) {
            args.add(new Object[]{batchId, v.get("code"), v.get("value"), v.get("valueStatus"), v.get("reasonCode"), v.get("anomalyFlagsJson")});
        }
        jdbcTemplate.batchUpdate("INSERT INTO quant_factor_value(batch_id, code, value, value_status, reason_code, anomaly_flags_json) VALUES (?,?,?,?,?,?)", args);
    }

    public Map<String, Object> findBatch(String batchId) {
        List<Map<String, Object>> l = jdbcTemplate.queryForList("SELECT " + BATCH_COLS + " FROM quant_factor_batch WHERE batch_id=?", batchId);
        return l.isEmpty() ? null : l.get(0);
    }

    public List<Map<String, Object>> listBatches(String metricCode, LocalDate tradeDate, String universeSnapshotId,
                                                  String datasetVersionId, String status, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT " + BATCH_COLS + " FROM quant_factor_batch WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (metricCode != null && !metricCode.isBlank()) { sql.append(" AND metric_code=?"); args.add(metricCode.trim()); }
        if (tradeDate != null) { sql.append(" AND trade_date=?"); args.add(java.sql.Date.valueOf(tradeDate)); }
        if (universeSnapshotId != null && !universeSnapshotId.isBlank()) { sql.append(" AND universe_snapshot_id=?"); args.add(universeSnapshotId.trim()); }
        if (datasetVersionId != null && !datasetVersionId.isBlank()) { sql.append(" AND dataset_version_id=?"); args.add(datasetVersionId.trim()); }
        if (status != null && !status.isBlank()) { sql.append(" AND status=?"); args.add(status.trim()); }
        sql.append(" ORDER BY created_at DESC, batch_id DESC LIMIT ? OFFSET ?"); args.add(limit); args.add(offset);
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public long countBatches(String metricCode, LocalDate tradeDate, String universeSnapshotId, String datasetVersionId, String status) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_factor_batch WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (metricCode != null && !metricCode.isBlank()) { sql.append(" AND metric_code=?"); args.add(metricCode.trim()); }
        if (tradeDate != null) { sql.append(" AND trade_date=?"); args.add(java.sql.Date.valueOf(tradeDate)); }
        if (universeSnapshotId != null && !universeSnapshotId.isBlank()) { sql.append(" AND universe_snapshot_id=?"); args.add(universeSnapshotId.trim()); }
        if (datasetVersionId != null && !datasetVersionId.isBlank()) { sql.append(" AND dataset_version_id=?"); args.add(datasetVersionId.trim()); }
        if (status != null && !status.isBlank()) { sql.append(" AND status=?"); args.add(status.trim()); }
        Long n = jdbcTemplate.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    public List<Map<String, Object>> values(String batchId, String code, String status, Boolean anomalyOnly, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT code, value, value_status, reason_code, anomaly_flags_json FROM quant_factor_value WHERE batch_id=?");
        List<Object> args = new ArrayList<>(); args.add(batchId);
        if (code != null && !code.isBlank()) { sql.append(" AND code=?"); args.add(code.trim()); }
        if (status != null && !status.isBlank()) { sql.append(" AND value_status=?"); args.add(status.trim().toUpperCase()); }
        if (Boolean.TRUE.equals(anomalyOnly)) sql.append(" AND anomaly_flags_json IS NOT NULL AND JSON_LENGTH(anomaly_flags_json)>0");
        sql.append(" ORDER BY code ASC LIMIT ? OFFSET ?"); args.add(limit); args.add(offset);
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public long countValues(String batchId, String code, String status, Boolean anomalyOnly) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_factor_value WHERE batch_id=?");
        List<Object> args = new ArrayList<>(); args.add(batchId);
        if (code != null && !code.isBlank()) { sql.append(" AND code=?"); args.add(code.trim()); }
        if (status != null && !status.isBlank()) { sql.append(" AND value_status=?"); args.add(status.trim().toUpperCase()); }
        if (Boolean.TRUE.equals(anomalyOnly)) sql.append(" AND anomaly_flags_json IS NOT NULL AND JSON_LENGTH(anomaly_flags_json)>0");
        Long n = jdbcTemplate.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    public List<Map<String, Object>> barsForCodes(List<String> codes, LocalDate from, LocalDate to) {
        if (codes == null || codes.isEmpty()) return List.of();
        StringBuilder sql = new StringBuilder("SELECT code, trade_date, close, amount FROM market_daily_bar WHERE code IN (");
        List<Object> args = new ArrayList<>();
        for (int i = 0; i < codes.size(); i++) { if (i > 0) sql.append(','); sql.append('?'); args.add(codes.get(i)); }
        sql.append(") AND trade_date BETWEEN ? AND ? ORDER BY code ASC, trade_date ASC");
        args.add(java.sql.Date.valueOf(from)); args.add(java.sql.Date.valueOf(to));
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public List<Map<String, Object>> lineageEdges(String batchId) {
        return jdbcTemplate.queryForList("SELECT target_type, target_id, source_type, source_id, relation, job_code, run_id " +
                "FROM data_lineage WHERE target_type='FACTOR_BATCH' AND target_id=? ORDER BY lineage_id ASC", batchId);
    }

    public long countAllBatches() {
        Long n = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM quant_factor_batch", Long.class);
        return n == null ? 0L : n;
    }

    public List<Map<String, Object>> latestDatasetBuildAttempts(int limit) {
        return jdbcTemplate.queryForList("SELECT r.run_id, r.stage, r.trade_date, a.attempt_id, a.status, a.started_at, a.finished_at, " +
                "a.error_code, a.error_msg, a.output_snapshot_id, a.metrics_json FROM quant_pipeline_run r " +
                "JOIN quant_pipeline_run_attempt a ON a.attempt_id=r.current_attempt_id " +
                "WHERE r.pipeline_definition_id='P3_R1_RESEARCH_DATA' AND r.stage='DATASET_BUILD' " +
                "ORDER BY r.trade_date DESC, a.attempt DESC LIMIT ?", limit);
    }
}