package com.hakira.ledger.quant.automation.mapper;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.automation.support.A3Constants;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-10 A3 持久化（JdbcTemplate）：定义、日跑、actions、ledger、replay。 */
@Component
public class AutomationMapper {
    private final JdbcTemplate jdbc;
    private final ObjectMapper om;

    public AutomationMapper(JdbcTemplate jdbc, ObjectMapper om) { this.jdbc = jdbc; this.om = om; }

    public JdbcTemplate jdbc() { return jdbc; }

    public String json(Object value) {
        if (value == null) return null;
        try { return om.writeValueAsString(value); } catch (Exception e) { throw new IllegalStateException(e); }
    }
    public Map<String,Object> map(Object value) {
        if (value == null) return new LinkedHashMap<>();
        if (value instanceof Map<?,?> m) { Map<String,Object> o = new LinkedHashMap<>(); for (var e : m.entrySet()) o.put(String.valueOf(e.getKey()), e.getValue()); return o; }
        if (value instanceof byte[] b) value = new String(b, StandardCharsets.UTF_8);
        try { return om.readValue(String.valueOf(value), new TypeReference<LinkedHashMap<String,Object>>(){}); }
        catch (Exception e) { return new LinkedHashMap<>(); }
    }
    public List<Map<String,Object>> listOfMaps(Object value) {
        if (value == null) return new ArrayList<>();
        if (value instanceof List<?> l) { List<Map<String,Object>> out = new ArrayList<>(); for (Object x : l) out.add(map(x)); return out; }
        if (value instanceof byte[] b) value = new String(b, StandardCharsets.UTF_8);
        try { List<Map<String,Object>> out = om.readValue(String.valueOf(value), new TypeReference<ArrayList<Map<String,Object>>>(){}); return out; }
        catch (Exception e) { return new ArrayList<>(); }
    }
    private static Map<String,Object> first(List<Map<String,Object>> rows) { return rows.isEmpty() ? null : rows.get(0); }
    private static LocalDateTime ldt(Object v) {
        if (v == null) return null;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        if (v instanceof LocalDateTime d) return d;
        String s = String.valueOf(v); if (s.length() < 19) return null;
        try { return LocalDateTime.parse(s.substring(0,19).replace(' ', 'T')); } catch (Exception e) { return null; }
    }
    public LocalDateTime ldtOf(Object v) { return ldt(v); }
    private static LocalDate ld(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDate d) return d;
        if (v instanceof java.sql.Date d) return d.toLocalDate();
        String s = String.valueOf(v); return s.length() >= 10 ? LocalDate.parse(s.substring(0,10)) : null;
    }
    public LocalDate ldOf(Object v) { return ld(v); }

    // ---------- audit ----------
    public void audit(String operation, String operator, String entityType, String entityId, Object detail) {
        String d = detail == null ? null : (detail instanceof String s ? s : json(detail));
        if (d != null && d.length() > 500) d = d.substring(0, 500);
        jdbc.update("INSERT INTO audit_log(operation, operator, entity_type, entity_id, detail) VALUES(?,?,?,?,?)",
                operation, operator, entityType, entityId, d);
    }

    // ---------- pipelines ----------
    public Map<String,Object> findPipeline(String id) {
        return first(jdbc.queryForList("SELECT pipeline_definition_id AS pipelineDefinitionId, pipeline_name AS pipelineName, version_no AS versionNo, status, definition_json AS definitionJson, definition_hash AS definitionHash, created_by AS createdBy, created_at AS createdAt, updated_by AS updatedBy, updated_at AS updatedAt FROM quant_daily_pipeline_def WHERE pipeline_definition_id=?", id));
    }
    public List<Map<String,Object>> listPipelines(String status, int limit, int offset) {
        String where = status == null ? "" : " WHERE status=?";
        List<Object> args = new ArrayList<>(); if (status != null) args.add(status);
        args.add(limit); args.add(offset);
        return jdbc.queryForList("SELECT pipeline_definition_id AS pipelineDefinitionId, pipeline_name AS pipelineName, version_no AS versionNo, status, definition_json AS definitionJson, definition_hash AS definitionHash, created_by AS createdBy, created_at AS createdAt, updated_by AS updatedBy, updated_at AS updatedAt FROM quant_daily_pipeline_def" + where + " ORDER BY created_at DESC, pipeline_definition_id ASC LIMIT ? OFFSET ?", args.toArray());
    }
    public int countPipelines(String status) {
        Integer n = status == null ? jdbc.queryForObject("SELECT COUNT(*) FROM quant_daily_pipeline_def", Integer.class)
                : jdbc.queryForObject("SELECT COUNT(*) FROM quant_daily_pipeline_def WHERE status=?", Integer.class, status);
        return n == null ? 0 : n;
    }
    public void insertPipeline(String id, String name, String definitionJson, String hash, String operator, LocalDateTime now) {
        jdbc.update("INSERT INTO quant_daily_pipeline_def(pipeline_definition_id,pipeline_name,version_no,status,definition_json,definition_hash,created_by,created_at,updated_at) VALUES(?,?,1,'ACTIVE',?,?,?,?,?)", id, name, definitionJson, hash, operator, now, now);
    }
    public void updatePipeline(String id, String name, String status, String definitionJson, String hash, String operator, LocalDateTime now) {
        jdbc.update("UPDATE quant_daily_pipeline_def SET pipeline_name=?, status=?, definition_json=?, definition_hash=?, version_no=version_no+1, updated_by=?, updated_at=? WHERE pipeline_definition_id=?", name, status, definitionJson, hash, operator, now, id);
    }
    public List<Map<String,Object>> listActivePipelines() {
        return jdbc.queryForList("SELECT pipeline_definition_id AS pipelineDefinitionId, pipeline_name AS pipelineName, version_no AS versionNo, status, definition_json AS definitionJson, definition_hash AS definitionHash FROM quant_daily_pipeline_def WHERE status='ACTIVE' ORDER BY pipeline_definition_id");
    }

    public List<Map<String,Object>> listAllPipelines() {
        return jdbc.queryForList("SELECT pipeline_definition_id AS pipelineDefinitionId, pipeline_name AS pipelineName, version_no AS versionNo, status, definition_json AS definitionJson, definition_hash AS definitionHash FROM quant_daily_pipeline_def ORDER BY pipeline_definition_id");
    }
    public List<Map<String,Object>> listExpiredWaiting(LocalDateTime now) {
        return jdbc.queryForList("SELECT daily_run_id AS dailyRunId, pipeline_definition_id AS pipelineDefinitionId, trade_date AS tradeDate FROM quant_daily_run WHERE status='WAITING_CONFIRMATION' AND formal_deadline_at < ? ORDER BY daily_run_id", now);
    }
    public List<Map<String,Object>> listUnresolvedRuns(String defId) {
        return jdbc.queryForList("SELECT daily_run_id AS dailyRunId, status, trade_date AS tradeDate FROM quant_daily_run WHERE pipeline_definition_id=? AND status IN ('PENDING','RUNNING','WAITING_CONFIRMATION') ORDER BY created_at ASC, daily_run_id ASC", defId);
    }

    // ---------- daily run ----------
    private static final String RUN_COLS = "daily_run_id AS dailyRunId, pipeline_definition_id AS pipelineDefinitionId, pipeline_def_version AS pipelineDefVersion, ledger_pipeline_definition_id AS ledgerPipelineDefinitionId, trade_date AS tradeDate, execution_date AS executionDate, run_mode AS runMode, run_seq AS runSeq, status, current_stage AS currentStage, waiting_reason AS waitingReason, data_cutoff AS dataCutoff, formal_deadline_at AS formalDeadlineAt, definition_hash AS definitionHash, definition_snapshot_json AS definitionSnapshotJson, auto_confirm_policy_json AS autoConfirmPolicyJson, triggered_by AS triggeredBy, trigger_source AS triggerSource, backfill_reason AS backfillReason, request_id AS requestId, request_hash AS requestHash, started_at AS startedAt, finished_at AS finishedAt, created_at AS createdAt, updated_at AS updatedAt";
    public Map<String,Object> findRun(String id) { return first(jdbc.queryForList("SELECT " + RUN_COLS + " FROM quant_daily_run WHERE daily_run_id=?", id)); }
    public Map<String,Object> findRunByRequestId(String requestId) { return first(jdbc.queryForList("SELECT " + RUN_COLS + " FROM quant_daily_run WHERE request_id=?", requestId)); }
    public Map<String,Object> findNormalRun(String defId, LocalDate date) { return first(jdbc.queryForList("SELECT " + RUN_COLS + " FROM quant_daily_run WHERE pipeline_definition_id=? AND trade_date=? AND run_mode='NORMAL' AND run_seq=0", defId, date)); }
    public int nextBackfillSeq(String defId, LocalDate date) {
        Integer n = jdbc.queryForObject("SELECT COALESCE(MAX(run_seq),0) FROM quant_daily_run WHERE pipeline_definition_id=? AND trade_date=? AND run_mode='BACKFILL'", Integer.class, defId, date);
        return (n == null ? 0 : n) + 1;
    }
    public void insertRun(Map<String,Object> r) {
        jdbc.update("INSERT INTO quant_daily_run(daily_run_id,pipeline_definition_id,pipeline_def_version,ledger_pipeline_definition_id,trade_date,execution_date,run_mode,run_seq,status,current_stage,data_cutoff,formal_deadline_at,definition_hash,definition_snapshot_json,auto_confirm_policy_json,triggered_by,trigger_source,backfill_reason,request_id,request_hash,started_at,finished_at,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                r.get("dailyRunId"), r.get("pipelineDefinitionId"), r.get("pipelineDefVersion"), r.get("ledgerPipelineDefinitionId"), r.get("tradeDate"), r.get("executionDate"), r.get("runMode"), r.get("runSeq"), r.get("status"), r.get("currentStage"), r.get("dataCutoff"), r.get("formalDeadlineAt"), r.get("definitionHash"), r.get("definitionSnapshotJson"), r.get("autoConfirmPolicyJson"), r.get("triggeredBy"), r.get("triggerSource"), r.get("backfillReason"), r.get("requestId"), r.get("requestHash"), r.get("startedAt"), r.get("finishedAt"), r.get("createdAt"), r.get("updatedAt"));
    }
    public List<Map<String,Object>> listRuns(LocalDate tradeDate, String defId, String status, String runMode, String experimentId, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT " + RUN_COLS + " FROM quant_daily_run r WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (tradeDate != null) { sql.append(" AND r.trade_date=?"); args.add(tradeDate); }
        if (defId != null) { sql.append(" AND r.pipeline_definition_id=?"); args.add(defId); }
        if (status != null) { sql.append(" AND r.status=?"); args.add(status); }
        if (runMode != null) { sql.append(" AND r.run_mode=?"); args.add(runMode); }
        if (experimentId != null) {
            sql.append(" AND (EXISTS (SELECT 1 FROM quant_daily_action a WHERE a.daily_run_id=r.daily_run_id AND a.action_type='EVALUATION' AND a.subject_key=?) OR EXISTS (SELECT 1 FROM quant_daily_action a JOIN quant_decision d ON d.decision_id=a.target_id AND a.target_type='DECISION' WHERE a.daily_run_id=r.daily_run_id AND a.action_type='DECISION_CREATE' AND d.experiment_id=?))");
            args.add(experimentId); args.add(experimentId);
        }
        sql.append(" ORDER BY r.created_at DESC, r.daily_run_id DESC LIMIT ? OFFSET ?"); args.add(limit); args.add(offset);
        return jdbc.queryForList(sql.toString(), args.toArray());
    }
    public int countRuns(LocalDate tradeDate, String defId, String status, String runMode, String experimentId) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_daily_run r WHERE 1=1"); List<Object> args = new ArrayList<>();
        if (tradeDate != null) { sql.append(" AND r.trade_date=?"); args.add(tradeDate); }
        if (defId != null) { sql.append(" AND r.pipeline_definition_id=?"); args.add(defId); }
        if (status != null) { sql.append(" AND r.status=?"); args.add(status); }
        if (runMode != null) { sql.append(" AND r.run_mode=?"); args.add(runMode); }
        if (experimentId != null) {
            sql.append(" AND (EXISTS (SELECT 1 FROM quant_daily_action a WHERE a.daily_run_id=r.daily_run_id AND a.action_type='EVALUATION' AND a.subject_key=?) OR EXISTS (SELECT 1 FROM quant_daily_action a JOIN quant_decision d ON d.decision_id=a.target_id AND a.target_type='DECISION' WHERE a.daily_run_id=r.daily_run_id AND a.action_type='DECISION_CREATE' AND d.experiment_id=?))");
            args.add(experimentId); args.add(experimentId);
        }
        Integer n = jdbc.queryForObject(sql.toString(), Integer.class, args.toArray()); return n == null ? 0 : n;
    }
    public void setRunStatus(String id, String status, String waitingReason, LocalDateTime finishedAt) {
        jdbc.update("UPDATE quant_daily_run SET status=?, waiting_reason=?, finished_at=?, updated_at=? WHERE daily_run_id=?", status, waitingReason, finishedAt, LocalDateTime.now(), id);
    }
    public void updateRunStage(String id, String stage, LocalDateTime now) {
        jdbc.update("UPDATE quant_daily_run SET current_stage=?, updated_at=? WHERE daily_run_id=?", stage, now, id);
    }
    public void beginRunStage(String id, String stage, LocalDateTime now) {
        jdbc.update("UPDATE quant_daily_run SET status='RUNNING', current_stage=?, waiting_reason=NULL, finished_at=NULL, started_at=COALESCE(started_at,?), updated_at=? WHERE daily_run_id=?", stage, now, now, id);
    }
    public void freezeGuardFields(String id, LocalDate executionDate, LocalDateTime deadline, LocalDateTime cutoff) {
        jdbc.update("UPDATE quant_daily_run SET execution_date=COALESCE(execution_date,?), formal_deadline_at=COALESCE(formal_deadline_at,?), data_cutoff=COALESCE(data_cutoff,?), updated_at=? WHERE daily_run_id=?", executionDate, deadline, cutoff, LocalDateTime.now(), id);
    }

    public int countPendingDraft(String runId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM quant_daily_action a JOIN quant_decision d ON d.decision_id=a.target_id WHERE a.daily_run_id=? AND a.stage='DECISION_CREATE' AND a.action_type='DECISION_CREATE' AND a.status='SUCCESS' AND a.target_type='DECISION' AND d.status='DRAFT'", Integer.class, runId);
        return n == null ? 0 : n;
    }
    public int countActionableNewConfirmation(String runId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM quant_daily_action a JOIN quant_decision d ON d.decision_id=a.target_id WHERE a.daily_run_id=? AND a.stage='DECISION_CREATE' AND a.action_type='DECISION_CREATE' AND a.status='SUCCESS' AND a.target_type='DECISION' AND d.status='CONFIRMED' AND EXISTS (SELECT 1 FROM quant_decision_item i WHERE i.decision_id=d.decision_id AND i.planned_qty > 0) AND NOT EXISTS (SELECT 1 FROM quant_daily_action o WHERE o.daily_run_id=a.daily_run_id AND o.stage='ORDER_CREATE' AND o.action_type='ORDER_CREATE' AND o.subject_key LIKE CONCAT(d.decision_id,'|%'))", Integer.class, runId);
        return n == null ? 0 : n;
    }
    public int countExpiredSkips(String runId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM quant_daily_action WHERE daily_run_id=? AND action_type IN ('AUTO_CONFIRM','ORDER_CREATE') AND error_code='FORMAL_WINDOW_CLOSED'", Integer.class, runId);
        return n == null ? 0 : n;
    }

    // ---------- actions ----------
    public Map<String,Object> findAction(String runId, String stage, String actionType, String subjectKey) {
        return first(jdbc.queryForList("SELECT action_id AS actionId, daily_run_id AS dailyRunId, stage, action_type AS actionType, subject_key AS subjectKey, status, adopted, target_type AS targetType, target_id AS targetId, attempt_id AS attemptId, error_code AS errorCode, error_msg AS errorMsg, detail_json AS detailJson, created_at AS createdAt, updated_at AS updatedAt FROM quant_daily_action WHERE daily_run_id=? AND stage=? AND action_type=? AND subject_key=?", runId, stage, actionType, subjectKey));
    }
    public List<Map<String,Object>> listActions(String runId) {
        return jdbc.queryForList("SELECT action_id AS actionId, daily_run_id AS dailyRunId, stage, action_type AS actionType, subject_key AS subjectKey, status, adopted, target_type AS targetType, target_id AS targetId, attempt_id AS attemptId, error_code AS errorCode, error_msg AS errorMsg, detail_json AS detailJson, created_at AS createdAt, updated_at AS updatedAt FROM quant_daily_action WHERE daily_run_id=? ORDER BY action_id", runId);
    }
    public List<Map<String,Object>> listActions(String runId, String stage, String actionType) {
        return jdbc.queryForList("SELECT action_id AS actionId, daily_run_id AS dailyRunId, stage, action_type AS actionType, subject_key AS subjectKey, status, adopted, target_type AS targetType, target_id AS targetId, attempt_id AS attemptId, error_code AS errorCode, error_msg AS errorMsg, detail_json AS detailJson, created_at AS createdAt, updated_at AS updatedAt FROM quant_daily_action WHERE daily_run_id=? AND stage=? AND action_type=? ORDER BY subject_key, action_id", runId, stage, actionType);
    }
    public void saveAction(String runId, String stage, String actionType, String subjectKey, String status, boolean adopted, String targetType, String targetId, String attemptId, String errorCode, String errorMsg, Object detail) {
        jdbc.update("INSERT INTO quant_daily_action(daily_run_id,stage,action_type,subject_key,status,adopted,target_type,target_id,attempt_id,error_code,error_msg,detail_json) VALUES(?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE status=VALUES(status), adopted=VALUES(adopted), target_type=VALUES(target_type), target_id=VALUES(target_id), attempt_id=VALUES(attempt_id), error_code=VALUES(error_code), error_msg=VALUES(error_msg), detail_json=VALUES(detail_json), updated_at=CURRENT_TIMESTAMP(3)",
                runId, stage, actionType, subjectKey, status, adopted ? 1 : 0, targetType, targetId, attemptId, errorCode, errorMsg == null ? null : errorMsg.substring(0, Math.min(500, errorMsg.length())), detail == null ? null : (detail instanceof String s ? s : json(detail)));
    }
    public Map<String,Object> actionSummary(String runId) {
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT status, COUNT(*) AS n FROM quant_daily_action WHERE daily_run_id=? GROUP BY status", runId);
        int success=0, skipped=0, failed=0, running=0;
        for (Map<String,Object> r : rows) { int n = ((Number) r.get("n")).intValue(); String s = String.valueOf(r.get("status")); if ("SUCCESS".equals(s)) success=n; else if ("SKIPPED".equals(s)) skipped=n; else if ("FAILED".equals(s)) failed=n; else if ("RUNNING".equals(s)) running=n; }
        Map<String,Object> out = new LinkedHashMap<>(); out.put("success", success); out.put("skipped", skipped); out.put("failed", failed); out.put("running", running); return out;
    }

    // ---------- pipeline ledger ----------
    private static final String LEDGER_COLS = "run_id AS runId, pipeline_definition_id AS pipelineDefinitionId, trade_date AS tradeDate, stage, run_key AS runKey, status, attempt, current_attempt_id AS currentAttemptId, run_mode AS runMode, data_cutoff AS dataCutoff, triggered_by AS triggeredBy, created_at AS createdAt, updated_at AS updatedAt";
    public Map<String,Object> findLedgerRun(String runId) { return first(jdbc.queryForList("SELECT " + LEDGER_COLS + " FROM quant_pipeline_run WHERE run_id=?", runId)); }
    public Map<String,Object> findLedgerRunByKey(String defId, LocalDate date, String stage) { return first(jdbc.queryForList("SELECT " + LEDGER_COLS + " FROM quant_pipeline_run WHERE pipeline_definition_id=? AND trade_date=? AND stage=?", defId, date, stage)); }
    public void ensureLedgerRun(String runId, String defId, LocalDate date, String stage, String runMode, String operator, LocalDateTime now) {
        if (findLedgerRun(runId) != null) return;
        String key = defId + "|" + date + "|" + stage;
        jdbc.update("INSERT IGNORE INTO quant_pipeline_run(run_id,pipeline_definition_id,trade_date,stage,run_key,status,attempt,current_attempt_id,run_mode,data_cutoff,triggered_by,created_at,updated_at) VALUES(?,?,?,?,?,'PENDING',0,NULL,?,NULL,?,?,?)", runId, defId, date, stage, key, runMode, operator, now, now);
    }
    public int maxLedgerAttempt(String runId) {
        Integer n = jdbc.queryForObject("SELECT COALESCE(MAX(attempt),0) FROM quant_pipeline_run_attempt WHERE run_id=?", Integer.class, runId); return n == null ? 0 : n;
    }
    public void insertAttempt(String attemptId, String runId, int attempt, LocalDateTime now, String operator) {
        jdbc.update("INSERT INTO quant_pipeline_run_attempt(attempt_id,run_id,attempt,status,started_at,data_cutoff,triggered_by,created_at) VALUES(?,?,?,'RUNNING',?,?,?,?)", attemptId, runId, attempt, now, now, operator, now);
    }
    public void markLedgerRunning(String runId, int attempt, String currentAttemptId, String runMode, LocalDateTime now, String operator) {
        jdbc.update("UPDATE quant_pipeline_run SET status='RUNNING', attempt=?, current_attempt_id=?, run_mode=?, data_cutoff=COALESCE(data_cutoff,?), triggered_by=?, updated_at=? WHERE run_id=?", attempt, currentAttemptId, runMode, now, operator, now, runId);
    }
    public void finishAttempt(String attemptId, String status, String errorCode, String errorMsg, Object metrics, LocalDateTime now) {
        jdbc.update("UPDATE quant_pipeline_run_attempt SET status=?, finished_at=?, metrics_json=?, error_code=?, error_msg=? WHERE attempt_id=? AND status='RUNNING'", status, now, metrics == null ? null : (metrics instanceof String s ? s : json(metrics)), errorCode, errorMsg == null ? null : errorMsg.substring(0, Math.min(500, errorMsg.length())), attemptId);
    }
    public void markLedgerStatusIfCurrent(String runId, String attemptId, String status, LocalDateTime now) {
        jdbc.update("UPDATE quant_pipeline_run SET status=?, updated_at=? WHERE run_id=? AND current_attempt_id=?", status, now, runId, attemptId);
    }
    public List<Map<String,Object>> latestAttempts(String defId, LocalDate date) {
        return jdbc.queryForList("SELECT r.stage, r.run_id AS runId, r.run_mode AS runMode, r.status AS runStatus, r.attempt AS runAttempt, r.current_attempt_id AS currentAttemptId, r.triggered_by AS triggeredBy, a.attempt_id AS attemptId, a.attempt AS attempt, a.status, a.started_at AS startedAt, a.finished_at AS finishedAt, a.data_cutoff AS dataCutoff, a.metrics_json AS metricsJson, a.error_code AS errorCode, a.error_msg AS errorMsg FROM quant_pipeline_run r LEFT JOIN quant_pipeline_run_attempt a ON a.attempt_id = r.current_attempt_id WHERE r.pipeline_definition_id=? AND r.trade_date=? ORDER BY r.stage", defId, date);
    }
    public List<Map<String,Object>> runningAttempts(String defId, LocalDate date) {
        return jdbc.queryForList("SELECT a.attempt_id AS attemptId, a.run_id AS runId, r.current_attempt_id AS currentAttemptId, r.status AS runStatus, a.status FROM quant_pipeline_run_attempt a JOIN quant_pipeline_run r ON r.run_id=a.run_id WHERE r.pipeline_definition_id=? AND r.trade_date=? AND a.status='RUNNING'", defId, date);
    }
    public void markOrphan(String attemptId, String runId) {
        jdbc.update("UPDATE quant_pipeline_run_attempt SET status='FAILED', error_code='ORPHANED_ATTEMPT', error_msg='previous A3 process lost lock/connection; finalized on next lock acquisition', finished_at=NOW(3) WHERE attempt_id=? AND status='RUNNING'", attemptId);
        jdbc.update("UPDATE quant_pipeline_run SET status='FAILED', updated_at=NOW(3) WHERE run_id=? AND current_attempt_id=? AND status='RUNNING'", runId, attemptId);
    }
    public Map<String,Object> findPrereq(String defId, LocalDate date, String stage) {
        return first(jdbc.queryForList("SELECT r.run_id AS runId, r.current_attempt_id AS attemptId, a.status, a.error_code AS errorCode FROM quant_pipeline_run r LEFT JOIN quant_pipeline_run_attempt a ON a.attempt_id=r.current_attempt_id WHERE r.pipeline_definition_id=? AND r.trade_date=? AND r.stage=?", defId, date, stage));
    }

    // ---------- calendar / gate / experiment helpers ----------
    public LocalDate calendarMaxDate() { return ld(jdbc.queryForObject("SELECT MAX(trade_date) FROM market_calendar", Object.class)); }
    public Integer calendarIsOpen(LocalDate d) { List<Integer> l = jdbc.queryForList("SELECT is_open FROM market_calendar WHERE trade_date=?", Integer.class, d); return l.isEmpty() ? null : l.get(0); }
    public LocalDate nextTradingDay(LocalDate d) { return ld(jdbc.queryForObject("SELECT MIN(trade_date) FROM market_calendar WHERE trade_date > ? AND is_open=1", Object.class, d)); }
    public int countBars(LocalDate d) { Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM market_daily_bar WHERE trade_date=?", Integer.class, d); return n == null ? 0 : n; }
    public boolean ruleExists(String ruleId) { Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM quant_rule WHERE rule_id=?", Integer.class, ruleId); return n != null && n > 0; }
    public boolean accountExists(String accountId) { Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM trade_account WHERE account_id=?", Integer.class, accountId); return n != null && n > 0; }
    public boolean portfolioValid(String portfolioId, String accountId) { Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM portfolio WHERE portfolio_id=? AND account_id=?", Integer.class, portfolioId, accountId); return n != null && n > 0; }
    public List<String> industriesForRules(List<String> ruleIds) {
        if (ruleIds.isEmpty()) return new ArrayList<>();
        String in = String.join(",", java.util.Collections.nCopies(ruleIds.size(), "?"));
        List<String> rows = jdbc.queryForList("SELECT DISTINCT industry_code FROM quant_rule WHERE rule_id IN (" + in + ") AND industry_code IS NOT NULL ORDER BY industry_code", String.class, ruleIds.toArray());
        return rows;
    }
    public Map<String,Object> findExperiment(String id) {
        return first(jdbc.queryForList("SELECT e.experiment_id AS experimentId, e.status, e.registered_at AS registeredAt, e.window_start_date AS windowStartDate, e.window_end_date AS windowEndDate, e.strategy_version_id AS strategyVersionId, e.spec_json AS specJson, e.definition_hash AS definitionHash, sv.source_rule_id AS sourceRuleId, sv.source_rule_version AS sourceRuleVersion FROM quant_experiment e LEFT JOIN quant_strategy_version sv ON sv.strategy_version_id=e.strategy_version_id WHERE e.experiment_id=?", id));
    }
    public List<String> listEvaluationExperiments(LocalDate T) {
        return jdbc.queryForList("SELECT experiment_id FROM quant_experiment WHERE status='REGISTERED' AND DATE(registered_at)<=? AND window_start_date<=? ORDER BY experiment_id", String.class, T, T);
    }
    public Map<String,Object> findDecisionRow(String decisionId) {
        return first(jdbc.queryForList("SELECT d.decision_id AS decisionId, d.status, d.source, d.account_id AS accountId, d.experiment_id AS experimentId, d.decision_date AS decisionDate, d.rule_id AS ruleId, d.rule_version AS ruleVersion, d.confirmed_at AS confirmedAt, d.data_cutoff AS dataCutoff, d.backfill, d.run_id AS runId, d.created_by AS createdBy, d.total_budget AS totalBudget, d.max_items AS maxItems, d.note, s.capture_stage AS captureStage, s.frozen_at AS frozenAt FROM quant_decision d LEFT JOIN quant_decision_snapshot s ON s.decision_id=d.decision_id WHERE d.decision_id=?", decisionId));
    }
    public List<Map<String,Object>> listOrders(String decisionId) {
        return jdbc.queryForList("SELECT order_id AS orderId, account_id AS accountId, code, side, order_type AS orderType, qty, status, tif, execution_policy AS executionPolicy, signal_date AS signalDate, trade_date AS tradeDate, portfolio_id AS portfolioId, decision_id AS decisionId, create_time AS createTime, strategy FROM trade_order WHERE decision_id=? ORDER BY order_id", decisionId);
    }
    public List<Map<String,Object>> listPolicyDecisionTargets(String runId) {
        return jdbc.queryForList("SELECT a.subject_key AS laneKey, a.target_id AS decisionId FROM quant_daily_action a WHERE a.daily_run_id=? AND a.stage='DECISION_CREATE' AND a.action_type='DECISION_CREATE' AND a.status='SUCCESS' AND a.target_type='DECISION' ORDER BY a.target_id", runId);
    }
    public List<Map<String,Object>> pendingDraftDecisions(String runId) {
        return jdbc.queryForList("SELECT d.decision_id AS decisionId, d.rule_id AS ruleId, d.account_id AS accountId, d.decision_date AS decisionDate, d.status, d.experiment_id AS experimentId FROM quant_daily_action a JOIN quant_decision d ON d.decision_id=a.target_id WHERE a.daily_run_id=? AND a.stage='DECISION_CREATE' AND a.action_type='DECISION_CREATE' AND a.status='SUCCESS' AND d.status='DRAFT' ORDER BY d.decision_id", runId);
    }
    public List<Map<String,Object>> candidateReviewDecisions(List<String> accountIds, LocalDate T) {
        if (accountIds.isEmpty()) return new ArrayList<>();
        String in = String.join(",", java.util.Collections.nCopies(accountIds.size(), "?"));
        List<Object> args = new ArrayList<>(accountIds); args.add(T);
        return jdbc.queryForList("SELECT d.decision_id AS decisionId FROM quant_decision d WHERE d.status='CONFIRMED' AND d.account_id IN (" + in + ") AND d.decision_date <= ? AND NOT EXISTS (SELECT 1 FROM quant_decision_review r WHERE r.decision_id=d.decision_id) ORDER BY d.decision_date ASC, d.decision_id ASC", args.toArray());
    }
    public List<Map<String,Object>> orderActionCandidateDecisions(String runId) {
        return jdbc.queryForList("SELECT d.decision_id AS decisionId, d.status, d.account_id AS accountId, d.experiment_id AS experimentId, d.decision_date AS decisionDate, d.rule_id AS ruleId, d.rule_version AS ruleVersion, d.confirmed_at AS confirmedAt, d.data_cutoff AS dataCutoff, d.backfill, s.capture_stage AS captureStage, s.frozen_at AS frozenAt FROM quant_daily_action a JOIN quant_decision d ON d.decision_id=a.target_id LEFT JOIN quant_decision_snapshot s ON s.decision_id=d.decision_id WHERE a.daily_run_id=? AND a.stage='DECISION_CREATE' AND a.action_type='DECISION_CREATE' AND a.status='SUCCESS' AND a.target_type='DECISION' ORDER BY d.decision_id", runId);
    }
    public List<Map<String,Object>> listDecisionItems(String decisionId) {
        return jdbc.queryForList("SELECT code, planned_qty AS plannedQty FROM quant_decision_item WHERE decision_id=? ORDER BY code", decisionId);
    }
    public void insertStopIgnore(String experimentId, LocalDateTime now, String reportId, String reportHash, Object triggered) {
        jdbc.update("INSERT IGNORE INTO quant_daily_experiment_stop(experiment_id,stopped_at,report_id,report_hash,triggered_json,created_at) VALUES(?,?,?,?,?,?)", experimentId, now, reportId, reportHash, triggered == null ? null : json(triggered), now);
    }
    public Map<String,Object> findStop(String experimentId) { return first(jdbc.queryForList("SELECT experiment_id AS experimentId, stopped_at AS stoppedAt, report_id AS reportId, report_hash AS reportHash, triggered_json AS triggeredJson FROM quant_daily_experiment_stop WHERE experiment_id=?", experimentId)); }
    public Map<String,Object> latestReportForExperiment(String experimentId) {
        return first(jdbc.queryForList("SELECT report_id AS reportId, as_of_date AS asOfDate, conclusion_level AS conclusionLevel, sample_status AS sampleStatus, verdict, stopping_fired AS stoppingFired, stopping_json AS stoppingJson FROM (SELECT r.*, JSON_UNQUOTE(JSON_EXTRACT(r.stopping_json,'$.fired')) AS stopping_fired FROM quant_evaluation_report r WHERE r.experiment_id=? ORDER BY r.generated_at DESC, r.report_id DESC LIMIT 1) x", experimentId));
    }
    public List<Map<String,Object>> latestReportsForRun(String runId) {
        return jdbc.queryForList("SELECT a.subject_key AS experimentId, a.target_id AS reportId, a.detail_json AS detailJson, a.status FROM quant_daily_action a WHERE a.daily_run_id=? AND a.action_type='EVALUATION' AND a.status='SUCCESS' ORDER BY a.subject_key", runId);
    }
    public Map<String,Object> findReport(String reportId) {
        return first(jdbc.queryForList("SELECT report_id AS reportId, experiment_id AS experimentId, report_hash AS reportHash, conclusion_level AS conclusionLevel, sample_status AS sampleStatus, verdict, stopping_json AS stoppingJson FROM quant_evaluation_report WHERE report_id=?", reportId));
    }
    public Map<String,Object> findReportByHash(String experimentId, String reportHash) { return first(jdbc.queryForList("SELECT report_id AS reportId, experiment_id AS experimentId, report_hash AS reportHash, conclusion_level AS conclusionLevel, sample_status AS sampleStatus, verdict, stopping_json AS stoppingJson FROM quant_evaluation_report WHERE experiment_id=? AND report_hash=?", experimentId, reportHash)); }

    // ---------- replay ----------
    public Map<String,Object> findReplayByHash(String runId, String hash) { return first(jdbc.queryForList("SELECT replay_id AS replayId, daily_run_id AS dailyRunId, trade_date AS tradeDate, manifest_json AS manifestJson, manifest_hash AS manifestHash, valid, issue_count AS issueCount, issues_json AS issuesJson, created_by AS createdBy, created_at AS createdAt FROM quant_chain_replay WHERE daily_run_id=? AND manifest_hash=?", runId, hash)); }
    public Map<String,Object> findReplay(String replayId) { return first(jdbc.queryForList("SELECT replay_id AS replayId, daily_run_id AS dailyRunId, trade_date AS tradeDate, manifest_json AS manifestJson, manifest_hash AS manifestHash, valid, issue_count AS issueCount, issues_json AS issuesJson, created_by AS createdBy, created_at AS createdAt FROM quant_chain_replay WHERE replay_id=?", replayId)); }
    public List<Map<String,Object>> listReplays(String runId, int limit, int offset) { return jdbc.queryForList("SELECT replay_id AS replayId, manifest_hash AS manifestHash, valid, issue_count AS issueCount, created_by AS createdBy, created_at AS createdAt FROM quant_chain_replay WHERE daily_run_id=? ORDER BY created_at DESC, replay_id DESC LIMIT ? OFFSET ?", runId, limit, offset); }
    public int countReplays(String runId) { Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM quant_chain_replay WHERE daily_run_id=?", Integer.class, runId); return n == null ? 0 : n; }
    public Map<String,Object> latestReplay(String runId) { return first(jdbc.queryForList("SELECT replay_id AS replayId, manifest_hash AS manifestHash, valid, issue_count AS issueCount FROM quant_chain_replay WHERE daily_run_id=? ORDER BY created_at DESC, replay_id DESC LIMIT 1", runId)); }
    public void insertReplay(String replayId, String runId, LocalDate tradeDate, String manifestJson, String manifestHash, boolean valid, int issueCount, String issuesJson, String createdBy, LocalDateTime now) {
        jdbc.update("INSERT IGNORE INTO quant_chain_replay(replay_id,daily_run_id,trade_date,manifest_json,manifest_hash,valid,issue_count,issues_json,created_by,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)", replayId, runId, tradeDate, manifestJson, manifestHash, valid ? 1 : 0, issueCount, issuesJson, createdBy, now);
    }

    public List<Map<String,Object>> listDefinitionsForTick() { return listActivePipelines(); }
}
