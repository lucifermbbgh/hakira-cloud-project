package com.hakira.ledger.quant.mapper;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** PHASE3-02 B0 只读查询（stream/quality/snapshot/pipeline 账本）。 */
@Repository
@RequiredArgsConstructor
public class BigDataQueryMapper {

    private final JdbcTemplate jdbcTemplate;

    private static final String STALE_COL =
            "CASE WHEN status = 'RUNNING' AND heartbeat_at < DATE_SUB(NOW(3), INTERVAL 120 SECOND) THEN 1 ELSE 0 END AS is_stale";

    public List<Map<String, Object>> streamJobs() {
        String sql = "SELECT * FROM (SELECT r.*, ROW_NUMBER() OVER (PARTITION BY job_code "
                + "ORDER BY COALESCE(started_at, created_at) DESC, attempt DESC) AS rn, " + STALE_COL
                + " FROM stream_job_run r) t WHERE rn = 1 ORDER BY job_code";
        return jdbcTemplate.queryForList(sql);
    }

    public List<Map<String, Object>> streamRuns(String jobCode, String status, int limit) {
        StringBuilder sql = new StringBuilder("SELECT r.*, " + STALE_COL + " FROM stream_job_run r WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (jobCode != null && !jobCode.isBlank()) { sql.append(" AND r.job_code = ?"); args.add(jobCode.trim()); }
        if (status != null && !status.isBlank()) { sql.append(" AND r.status = ?"); args.add(status.trim().toUpperCase(Locale.ROOT)); }
        sql.append(" ORDER BY COALESCE(r.started_at, r.created_at) DESC, r.attempt DESC LIMIT ?");
        args.add(limit);
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public long countStreamRuns(String jobCode, String status) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM stream_job_run WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (jobCode != null && !jobCode.isBlank()) { sql.append(" AND job_code = ?"); args.add(jobCode.trim()); }
        if (status != null && !status.isBlank()) { sql.append(" AND status = ?"); args.add(status.trim().toUpperCase(Locale.ROOT)); }
        Long n = jdbcTemplate.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    public Map<String, Object> streamRun(String runId) {
        List<Map<String, Object>> list = jdbcTemplate.queryForList(
                "SELECT r.*, " + STALE_COL + " FROM stream_job_run r WHERE r.run_id = ?", runId);
        return list.isEmpty() ? null : list.get(0);
    }

    public Map<String, Object> streamEvent(String eventId) {
        List<Map<String, Object>> list = jdbcTemplate.queryForList(
                "SELECT * FROM stream_event_record WHERE event_id = ?", eventId);
        return list.isEmpty() ? null : list.get(0);
    }

    public List<Map<String, Object>> dlq(String status, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM stream_dlq_event WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            sql.append(" AND status = ?"); args.add(status.trim().toUpperCase(Locale.ROOT));
        }
        sql.append(" ORDER BY first_seen_at DESC, dlq_id DESC LIMIT ?");
        args.add(limit);
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public long countDlq(String status) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM stream_dlq_event WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            sql.append(" AND status = ?"); args.add(status.trim().toUpperCase(Locale.ROOT));
        }
        Long n = jdbcTemplate.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    public List<Map<String, Object>> snapshots(String type, String tradeDate, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM data_snapshot WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (type != null && !type.isBlank()) { sql.append(" AND snapshot_type = ?"); args.add(type.trim()); }
        if (tradeDate != null && !tradeDate.isBlank()) { sql.append(" AND target_date = ?"); args.add(tradeDate.trim()); }
        sql.append(" ORDER BY target_date DESC, as_of DESC LIMIT ?");
        args.add(limit);
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public long countSnapshots(String type, String tradeDate) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM data_snapshot WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (type != null && !type.isBlank()) { sql.append(" AND snapshot_type = ?"); args.add(type.trim()); }
        if (tradeDate != null && !tradeDate.isBlank()) { sql.append(" AND target_date = ?"); args.add(tradeDate.trim()); }
        Long n = jdbcTemplate.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    public Map<String, Object> snapshot(String snapshotId) {
        List<Map<String, Object>> list = jdbcTemplate.queryForList(
                "SELECT * FROM data_snapshot WHERE snapshot_id = ?", snapshotId);
        return list.isEmpty() ? null : list.get(0);
    }

    public List<Map<String, Object>> quality(String dataset, String targetDate, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM data_quality_result WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (dataset != null && !dataset.isBlank()) { sql.append(" AND dataset = ?"); args.add(dataset.trim()); }
        if (targetDate != null && !targetDate.isBlank()) { sql.append(" AND target_date = ?"); args.add(targetDate.trim()); }
        sql.append(" ORDER BY target_date DESC, result_id DESC LIMIT ?");
        args.add(limit);
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public long countQuality(String dataset, String targetDate) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM data_quality_result WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (dataset != null && !dataset.isBlank()) { sql.append(" AND dataset = ?"); args.add(dataset.trim()); }
        if (targetDate != null && !targetDate.isBlank()) { sql.append(" AND target_date = ?"); args.add(targetDate.trim()); }
        Long n = jdbcTemplate.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    public List<Map<String, Object>> pipelineRuns(String definitionId, String tradeDate, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM quant_pipeline_run WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (definitionId != null && !definitionId.isBlank()) { sql.append(" AND pipeline_definition_id = ?"); args.add(definitionId.trim()); }
        if (tradeDate != null && !tradeDate.isBlank()) { sql.append(" AND trade_date = ?"); args.add(tradeDate.trim()); }
        sql.append(" ORDER BY trade_date DESC, updated_at DESC LIMIT ?");
        args.add(limit);
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public long countPipelineRuns(String definitionId, String tradeDate) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_pipeline_run WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (definitionId != null && !definitionId.isBlank()) { sql.append(" AND pipeline_definition_id = ?"); args.add(definitionId.trim()); }
        if (tradeDate != null && !tradeDate.isBlank()) { sql.append(" AND trade_date = ?"); args.add(tradeDate.trim()); }
        Long n = jdbcTemplate.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    public Map<String, Object> pipelineRun(String runId) {
        List<Map<String, Object>> list = jdbcTemplate.queryForList(
                "SELECT * FROM quant_pipeline_run WHERE run_id = ?", runId);
        return list.isEmpty() ? null : list.get(0);
    }

    public List<Map<String, Object>> pipelineAttempts(String runId) {
        return jdbcTemplate.queryForList(
                "SELECT * FROM quant_pipeline_run_attempt WHERE run_id = ? ORDER BY attempt ASC", runId);
    }

    public List<Map<String, Object>> lineage(String targetType, String targetId) {
        return jdbcTemplate.queryForList(
                "SELECT * FROM data_lineage WHERE target_type = ? AND target_id = ? ORDER BY lineage_id ASC",
                targetType, targetId);
    }
}
