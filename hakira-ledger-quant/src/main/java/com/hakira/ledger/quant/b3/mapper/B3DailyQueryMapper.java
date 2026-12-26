package com.hakira.ledger.quant.b3.mapper;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** PHASE3-05 B3-lite 只读查询（新表 + B0 账本/快照 + 质量）。 */
@Repository
@RequiredArgsConstructor
public class B3DailyQueryMapper {
    private final JdbcTemplate jdbcTemplate;

    private static final String RUNS_SQL = "SELECT r.stage,r.run_id,r.attempt AS run_attempt," +
            "r.status AS run_status,a.attempt_id,a.attempt,a.status,a.started_at,a.finished_at," +
            "a.data_cutoff,a.output_snapshot_id,a.metrics_json,a.error_code,a.error_msg,a.triggered_by " +
            "FROM quant_pipeline_run r LEFT JOIN quant_pipeline_run_attempt a ON a.attempt_id=r.current_attempt_id " +
            "WHERE r.pipeline_definition_id=? AND r.trade_date=? ORDER BY r.stage";
    private static final String ATTEMPT_SQL = "SELECT a.*,r.run_id AS run_id,r.stage AS stage,r.trade_date AS trade_date," +
            "r.status AS run_status FROM quant_pipeline_run_attempt a JOIN quant_pipeline_run r ON r.run_id=a.run_id ";

    public List<Map<String, Object>> latestRuns(String tradeDate) {
        return jdbcTemplate.queryForList(RUNS_SQL, "P3_B3_DAILY_LITE", tradeDate);
    }

    public Map<String, Object> latestAttempt(String tradeDate, String stage) {
        List<Map<String, Object>> list = jdbcTemplate.queryForList(ATTEMPT_SQL +
                "WHERE r.pipeline_definition_id=? AND r.trade_date=? AND r.stage=? " +
                "ORDER BY a.attempt DESC LIMIT 1", "P3_B3_DAILY_LITE", tradeDate, stage);
        return list.isEmpty() ? null : list.get(0);
    }

    public Map<String, Object> attemptInStage(String attemptId, String tradeDate, String stage) {
        List<Map<String, Object>> list = jdbcTemplate.queryForList(ATTEMPT_SQL +
                "WHERE r.pipeline_definition_id=? AND r.trade_date=? AND r.stage=? AND a.attempt_id=?",
                "P3_B3_DAILY_LITE", tradeDate, stage, attemptId);
        return list.isEmpty() ? null : list.get(0);
    }

    public List<Map<String, Object>> findings(String attemptId, String ruleCode, String deliveryClass,
                                               int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT finding_id,run_id,attempt_id,trade_date,observed_at," +
                "rule_code,rule_version,rule_name,severity,delivery_class,subject_type,subject_id," +
                "entity_date,detail,evidence_json,created_at FROM daily_audit_finding WHERE attempt_id=?");
        List<Object> args = new ArrayList<>(); args.add(attemptId);
        appendFindingFilters(sql, args, ruleCode, deliveryClass);
        sql.append(" ORDER BY rule_code ASC, subject_type ASC, subject_id ASC, finding_id ASC LIMIT ? OFFSET ?");
        args.add(limit); args.add(offset);
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public long countFindings(String attemptId, String ruleCode, String deliveryClass) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM daily_audit_finding WHERE attempt_id=?");
        List<Object> args = new ArrayList<>(); args.add(attemptId);
        appendFindingFilters(sql, args, ruleCode, deliveryClass);
        Long n = jdbcTemplate.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    private void appendFindingFilters(StringBuilder sql, List<Object> args, String ruleCode, String deliveryClass) {
        if (ruleCode != null && !ruleCode.isBlank()) { sql.append(" AND rule_code=?"); args.add(ruleCode.trim()); }
        if (deliveryClass != null && !deliveryClass.isBlank()) { sql.append(" AND delivery_class=?"); args.add(deliveryClass.trim()); }
    }

    public Map<String, Object> snapshot(String snapshotId) {
        List<Map<String, Object>> list = jdbcTemplate.queryForList("SELECT * FROM data_snapshot WHERE snapshot_id=?", snapshotId);
        return list.isEmpty() ? null : list.get(0);
    }

    public List<Map<String, Object>> snapshotItems(String snapshotId, int limit, int offset) {
        String sql = "SELECT i.code,i.event_id,i.trade_date,q.event_id AS quote_event_id,q.quote_time,q.fetched_at," +
                "q.source,q.is_poc,q.stale,q.stale_reason,q.visible_at,q.is_replay," +
                "CAST(q.price AS CHAR) AS price,CAST(q.prev_close AS CHAR) AS prev_close," +
                "CAST(q.change_pct AS CHAR) AS change_pct,CAST(q.volume AS CHAR) AS volume," +
                "CAST(q.amount AS CHAR) AS amount,CAST(q.high AS CHAR) AS high,CAST(q.low AS CHAR) AS low," +
                "CAST(q.limit_up AS CHAR) AS limit_up,CAST(q.limit_down AS CHAR) AS limit_down,q.halted," +
                "CASE WHEN q.event_id IS NULL THEN 1 ELSE 0 END AS quote_missing " +
                "FROM market_daily_snapshot_item i LEFT JOIN market_quote_snapshot q ON q.event_id=i.event_id " +
                "WHERE i.snapshot_id=? ORDER BY i.code ASC LIMIT ? OFFSET ?";
        return jdbcTemplate.queryForList(sql, snapshotId, limit, offset);
    }

    public long countSnapshotItems(String snapshotId) {
        Long n = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM market_daily_snapshot_item WHERE snapshot_id=?", Long.class, snapshotId);
        return n == null ? 0L : n;
    }

    public List<Map<String, Object>> lineage(String snapshotId) {
        return jdbcTemplate.queryForList("SELECT * FROM data_lineage WHERE target_type='SNAPSHOT' AND target_id=? " +
                "ORDER BY lineage_id ASC", snapshotId);
    }

    public List<Map<String, Object>> reconcileSummaries(String attemptId) {
        return jdbcTemplate.queryForList("SELECT run_id,attempt_id,observed_at,audit_attempt_id,rule_code," +
                "rule_version,batch_count,stream_count,both_count,batch_only_count,stream_only_count," +
                "explained_count,unexplained_count,overall_status FROM stream_batch_reconcile_summary " +
                "WHERE attempt_id=? ORDER BY rule_code ASC", attemptId);
    }

    public List<Map<String, Object>> reconcileDiffs(String attemptId, String ruleCode, Boolean explained,
                                                    int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT diff_id,run_id,attempt_id,trade_date,observed_at," +
                "rule_code,rule_version,subject_type,subject_id,diff_type,reason_code,explained,explanation," +
                "evidence_json,created_at FROM stream_batch_reconcile_diff WHERE attempt_id=?");
        List<Object> args = new ArrayList<>(); args.add(attemptId);
        if (ruleCode != null && !ruleCode.isBlank()) { sql.append(" AND rule_code=?"); args.add(ruleCode.trim()); }
        if (explained != null) { sql.append(" AND explained=?"); args.add(explained ? 1 : 0); }
        sql.append(" ORDER BY rule_code ASC, subject_id ASC, diff_id ASC LIMIT ? OFFSET ?");
        args.add(limit); args.add(offset);
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public long countReconcileDiffs(String attemptId, String ruleCode, Boolean explained) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM stream_batch_reconcile_diff WHERE attempt_id=?");
        List<Object> args = new ArrayList<>(); args.add(attemptId);
        if (ruleCode != null && !ruleCode.isBlank()) { sql.append(" AND rule_code=?"); args.add(ruleCode.trim()); }
        if (explained != null) { sql.append(" AND explained=?"); args.add(explained ? 1 : 0); }
        Long n = jdbcTemplate.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }
}
