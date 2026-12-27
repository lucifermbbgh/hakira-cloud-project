package com.hakira.ledger.quant.automation.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.automation.mapper.AutomationMapper;
import com.hakira.ledger.quant.automation.support.A3Canonical;
import com.hakira.ledger.quant.automation.support.A3Constants;
import com.hakira.ledger.quant.automation.support.A3Ids;
import com.hakira.ledger.quant.automation.support.A3Lock;
import com.hakira.ledger.quant.automation.support.A3Time;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-10 A3 日跑控制面：ensure&advance、lock、attempt、retry、cancel、verify、finalize。 */
@Service
public class DailyRunService {
    private final AutomationMapper repo;
    private final DailyPipelineDefService defService;
    private final DailyStageExecutor stageExecutor;
    private final DailyQueryService queryService;
    private final DailyReplayService replayService;
    private final A3Lock lock;
    private final Clock clock;
    private final String autoConfirmMode;

    public DailyRunService(AutomationMapper repo, DailyPipelineDefService defService, DailyStageExecutor stageExecutor,
                           DailyQueryService queryService, DailyReplayService replayService, A3Lock lock, Clock clock,
                           @Value("${a3.auto-confirm.mode:OFF}") String autoConfirmMode) {
        this.repo = repo; this.defService = defService; this.stageExecutor = stageExecutor; this.queryService = queryService;
        this.replayService = replayService; this.lock = lock; this.clock = clock; this.autoConfirmMode = autoConfirmMode;
    }

    public Map<String,Object> ensureAndAdvance(Map<String,Object> body, String operator, String triggerSource) {
        if (body == null) throw ResearchSupport.bad("INVALID_TRADE_DATE", "body 不能为空");
        String defId = body.get("pipelineDefinitionId") == null ? null : String.valueOf(body.get("pipelineDefinitionId")).trim();
        if (defId == null || defId.isBlank()) throw ResearchSupport.bad("DAILY_PIPELINE_NOT_FOUND", "pipelineDefinitionId 必填");
        String dateStr = body.get("tradeDate") == null ? null : String.valueOf(body.get("tradeDate")).trim();
        LocalDate T; try { T = LocalDate.parse(dateStr); } catch (Exception e) { throw ResearchSupport.bad("INVALID_TRADE_DATE", dateStr); }
        String runMode = body.get("runMode") == null || String.valueOf(body.get("runMode")).isBlank() ? A3Constants.MODE_NORMAL : String.valueOf(body.get("runMode")).trim();
        if (!A3Constants.MODE_NORMAL.equals(runMode) && !A3Constants.MODE_BACKFILL.equals(runMode)) throw ResearchSupport.bad("INVALID_RUN_MODE", runMode);
        String backfillReason = body.get("backfillReason") == null ? null : String.valueOf(body.get("backfillReason")).trim();
        if (A3Constants.MODE_BACKFILL.equals(runMode)) { if (backfillReason == null || backfillReason.isBlank()) throw ResearchSupport.bad("BACKFILL_REASON_REQUIRED", "BACKFILL 需要 backfillReason"); if (backfillReason.length() > 500) throw ResearchSupport.bad("BACKFILL_REASON_REQUIRED", "backfillReason 超过 500"); }
        else backfillReason = null;
        String requestId = body.get("requestId") == null ? null : String.valueOf(body.get("requestId")).trim();
        if (requestId != null && (requestId.isBlank() || requestId.length() > 64)) throw ResearchSupport.bad("DAILY_PIPELINE_INVALID", "requestId 长度 1..64");
        Map<String,Object> def = repo.findPipeline(defId);
        if (def == null) throw ResearchSupport.bad("DAILY_PIPELINE_NOT_FOUND", defId);
        Map<String,Object> hashInput = new LinkedHashMap<>(); hashInput.put("pipelineDefinitionId", defId); hashInput.put("tradeDate", T.toString()); hashInput.put("runMode", runMode); hashInput.put("backfillReason", backfillReason);
        String reqHash = A3Canonical.sha256(hashInput);
        if (requestId != null) {
            Map<String,Object> ex = repo.findRunByRequestId(requestId);
            if (ex != null) { if (!reqHash.equals(String.valueOf(ex.get("requestHash")))) throw ResearchSupport.bad("REQUEST_ID_CONFLICT", requestId); return queryService.detail(String.valueOf(ex.get("dailyRunId"))); }
        }
        try (A3Lock.Acquired acq = lock.acquire(defId, T)) {
            if (requestId != null) {
                Map<String,Object> ex = repo.findRunByRequestId(requestId);
                if (ex != null) { if (!reqHash.equals(String.valueOf(ex.get("requestHash")))) throw ResearchSupport.bad("REQUEST_ID_CONFLICT", requestId); return queryService.detail(String.valueOf(ex.get("dailyRunId"))); }
            }
            LocalDateTime now = A3Time.now(clock);
            Map<String,Object> run = A3Constants.MODE_NORMAL.equals(runMode) ? repo.findNormalRun(defId, T) : null;
            // PAUSED only blocks NEW runs; existing run (ensure/advance/request replay) stays allowed.
            if (run == null && !"ACTIVE".equals(String.valueOf(def.get("status")))) throw ResearchSupport.bad("DAILY_PIPELINE_NOT_ACTIVE", defId);
            boolean created = false;
            if (run == null) {
                int seq = A3Constants.MODE_NORMAL.equals(runMode) ? 0 : repo.nextBackfillSeq(defId, T);
                String dailyRunId = A3Ids.dailyRunId(T);
                String ledger = A3Constants.MODE_NORMAL.equals(runMode) ? defId : A3Ids.ledgerForBackfill(dailyRunId);
                Map<String,Object> r = new LinkedHashMap<>();
                r.put("dailyRunId", dailyRunId); r.put("pipelineDefinitionId", defId); r.put("pipelineDefVersion", def.get("versionNo")); r.put("ledgerPipelineDefinitionId", ledger);
                r.put("tradeDate", T); r.put("executionDate", null); r.put("runMode", runMode); r.put("runSeq", seq); r.put("status", A3Constants.RUN_PENDING);
                r.put("currentStage", null); r.put("dataCutoff", null); r.put("formalDeadlineAt", null); r.put("definitionHash", def.get("definitionHash"));
                r.put("definitionSnapshotJson", repo.json(repo.map(def.get("definitionJson"))));
                Map<String,Object> policy = new LinkedHashMap<>(); policy.put("mode", autoConfirmMode); policy.put("capturedAt", A3Time.iso(now)); policy.put("source", "CONFIG");
                r.put("autoConfirmPolicyJson", repo.json(policy)); r.put("triggeredBy", operator); r.put("triggerSource", triggerSource);
                r.put("backfillReason", backfillReason); r.put("requestId", requestId); r.put("requestHash", requestId == null ? null : reqHash);
                r.put("startedAt", null); r.put("finishedAt", null); r.put("createdAt", now); r.put("updatedAt", now);
                try { repo.insertRun(r); } catch (DuplicateKeyException dke) { run = A3Constants.MODE_NORMAL.equals(runMode) ? repo.findNormalRun(defId, T) : null; if (run == null) throw dke; }
                if (run == null) { run = repo.findRun(dailyRunId); created = true; }
            }
            if (created) repo.audit("A3_DAILY_RUN_STARTED", operator, "DAILY_RUN", String.valueOf(run.get("dailyRunId")), Map.of("tradeDate", T.toString(), "runMode", runMode, "definitionHash", String.valueOf(def.get("definitionHash"))));
            reconcileOrphans(String.valueOf(run.get("ledgerPipelineDefinitionId")), repo.ldOf(run.get("tradeDate")));
            Map<String,Object> reloaded = repo.findRun(String.valueOf(run.get("dailyRunId")));
            Map<String,Object> result = advanceLocked(reloaded, operator, triggerSource);
            return result;
        }
    }

    /** 对既有 run（tick 用）在锁内 advance；不改自然键、不新建 run。 */
    public Map<String,Object> advanceExisting(String dailyRunId, String operator, String triggerSource) {
        Map<String,Object> pre = repo.findRun(dailyRunId);
        if (pre == null) throw ResearchSupport.bad("DAILY_RUN_NOT_FOUND", dailyRunId);
        try (A3Lock.Acquired acq = lock.acquire(String.valueOf(pre.get("pipelineDefinitionId")), repo.ldOf(pre.get("tradeDate")))) {
            reconcileOrphans(String.valueOf(pre.get("ledgerPipelineDefinitionId")), repo.ldOf(pre.get("tradeDate")));
            Map<String,Object> run = repo.findRun(dailyRunId);
            if (run == null) throw ResearchSupport.bad("DAILY_RUN_NOT_FOUND", dailyRunId);
            return advanceLocked(run, operator, triggerSource);
        }
    }

    private Map<String,Object> advanceLocked(Map<String,Object> run, String operator, String triggerSource) {
        LocalDateTime now = A3Time.now(clock);
        String runId = String.valueOf(run.get("dailyRunId")); String status = String.valueOf(run.get("status"));
        if (A3Constants.RUN_PENDING.equals(status) || A3Constants.RUN_RUNNING.equals(status)) {
            Map<String,Object> after = advanceStages(run, operator, triggerSource);
            return queryService.detail(String.valueOf(after.get("dailyRunId")));
        }
        if (A3Constants.RUN_WAITING.equals(status)) {
            LocalDateTime deadline = repo.ldtOf(run.get("formalDeadlineAt"));
            if (deadline != null && now.isAfter(deadline)) {
                repo.setRunStatus(runId, A3Constants.RUN_EXPIRED, "CONFIRMATION_DEADLINE_PASSED", now);
                repo.audit("A3_DAILY_RUN_EXPIRED", operator, "DAILY_RUN", runId, Map.of("deadline", deadline.toString()));
                return queryService.detail(runId);
            }
            int actionable = repo.countActionableNewConfirmation(runId);
            if (actionable > 0) {
                StageOutcome o = executeStageAttempt(run, "ORDER_CREATE", operator, triggerSource);
                if ("FAILED".equals(o.status())) return queryService.detail(runId);
                Map<String,String> byStage = new LinkedHashMap<>();
                for (Map<String,Object> a : repo.latestAttempts(String.valueOf(run.get("ledgerPipelineDefinitionId")), repo.ldOf(run.get("tradeDate")))) byStage.put(String.valueOf(a.get("stage")), String.valueOf(a.get("status")));
                for (String st : List.of("EVALUATION", "ANCHOR", "CHAIN_VERIFY")) {
                    if ("SUCCESS".equals(byStage.get(st)) || "SKIPPED".equals(byStage.get(st))) continue;
                    Map<String,Object> rr = repo.findRun(runId);
                    StageOutcome oo = executeStageAttempt(rr, st, operator, triggerSource);
                    if ("FAILED".equals(oo.status())) return queryService.detail(runId);
                }
                finalizeDailyStatus(runId, operator);
                return queryService.detail(runId);
            }
            int pending = repo.countPendingDraft(runId);
            if (pending == 0) {
                repo.setRunStatus(runId, A3Constants.RUN_SUCCESS, null, now);
                repo.audit("A3_DAILY_RUN_COMPLETED", operator, "DAILY_RUN", runId, Map.of("status","SUCCESS"));
            }
            return queryService.detail(runId);
        }
        return queryService.detail(runId);
    }

    /** 从 firstNeedingAttempt 起顺序执行，成功后 finalize；返回最新 run。 */
    private Map<String,Object> advanceStages(Map<String,Object> run, String operator, String triggerSource) {
        String runId = String.valueOf(run.get("dailyRunId")); String mode = String.valueOf(run.get("runMode")); LocalDate T = repo.ldOf(run.get("tradeDate"));
        List<String> stageList = A3Constants.stages(mode);
        Map<String,Map<String,Object>> byStage = new LinkedHashMap<>();
        for (Map<String,Object> a : repo.latestAttempts(String.valueOf(run.get("ledgerPipelineDefinitionId")), T)) byStage.put(String.valueOf(a.get("stage")), a);
        int start = 0;
        for (int i = 0; i < stageList.size(); i++) { Map<String,Object> a = byStage.get(stageList.get(i)); if (a == null || (!"SUCCESS".equals(String.valueOf(a.get("status"))) && !"SKIPPED".equals(String.valueOf(a.get("status"))))) { start = i; break; } start = i + 1; }
        for (int i = start; i < stageList.size(); i++) {
            Map<String,Object> cur = repo.findRun(runId);
            StageOutcome o = executeStageAttempt(cur, stageList.get(i), operator, triggerSource);
            if ("FAILED".equals(o.status()) || "SKIPPED".equals(o.status())) break;
        }
        Map<String,Object> cur = repo.findRun(runId);
        if (A3Constants.RUN_RUNNING.equals(String.valueOf(cur.get("status")))) finalizeDailyStatus(runId, operator);
        return repo.findRun(runId);
    }

    private StageOutcome executeStageAttempt(Map<String,Object> run, String stage, String operator, String triggerSource) {
        LocalDateTime started = A3Time.now(clock);
        String dailyRunId = String.valueOf(run.get("dailyRunId")); String ledgerDef = String.valueOf(run.get("ledgerPipelineDefinitionId"));
        LocalDate T = repo.ldOf(run.get("tradeDate")); String mode = String.valueOf(run.get("runMode"));
        String ledgerRunId = A3Ids.runId(dailyRunId, stage);
        repo.ensureLedgerRun(ledgerRunId, ledgerDef, T, stage, mode, operator, started);
        int attemptNo = repo.maxLedgerAttempt(ledgerRunId) + 1;
        String attemptId = A3Ids.attemptId(dailyRunId, stage, attemptNo);
        repo.insertAttempt(attemptId, ledgerRunId, attemptNo, started, operator);
        repo.markLedgerRunning(ledgerRunId, attemptNo, attemptId, mode, started, operator);
        repo.beginRunStage(dailyRunId, stage, started);
        StageOutcome outcome = stageExecutor.execute(run, stage, attemptId, attemptNo, started);
        LocalDateTime finished = A3Time.now(clock);
        Map<String,Object> metrics = new LinkedHashMap<>();
        metrics.put("schemaVersion", A3Constants.SCHEMA_ATTEMPT); metrics.put("stage", stage); metrics.put("engineVersion", A3Constants.ENGINE_VERSION);
        metrics.put("tradeDate", T.toString()); metrics.put("runId", ledgerRunId); metrics.put("attempt", attemptNo); metrics.put("attemptId", attemptId);
        metrics.put("startedAt", started.toString()); metrics.put("finishedAt", finished.toString()); metrics.put("durationMs", java.time.Duration.between(started, finished).toMillis());
        metrics.put("warnings", new java.util.ArrayList<>()); metrics.put("knownLimitations", List.of("LEGACY_RULE_MEMBERS_NOT_PIT", "LEGACY_RULE_DEFINITION_NOT_HISTORIZED"));
        metrics.putAll(outcome.metrics());
        repo.finishAttempt(attemptId, outcome.status(), outcome.errorCode(), outcome.errorMsg(), metrics, finished);
        repo.markLedgerStatusIfCurrent(ledgerRunId, attemptId, outcome.status(), finished);
        repo.updateRunStage(dailyRunId, stage, finished);
        if ("FAILED".equals(outcome.status())) {
            repo.setRunStatus(dailyRunId, A3Constants.RUN_FAILED, null, finished);
            repo.audit("A3_DAILY_RUN_FAILED", operator, "DAILY_RUN", dailyRunId, Map.of("stage", stage, "errorCode", outcome.errorCode() == null ? "" : outcome.errorCode()));
        } else if ("SKIPPED".equals(outcome.status())) {
            repo.setRunStatus(dailyRunId, A3Constants.RUN_SKIPPED, null, finished);
        }
        return outcome;
    }

    private void finalizeDailyStatus(String runId, String operator) {
        Map<String,Object> run = repo.findRun(runId); if (run == null) return;
        LocalDateTime now = A3Time.now(clock);
        String mode = String.valueOf(run.get("runMode"));
        if (A3Constants.MODE_BACKFILL.equals(mode)) { repo.setRunStatus(runId, A3Constants.RUN_SUCCESS, null, now); repo.audit("A3_DAILY_RUN_COMPLETED", operator, "DAILY_RUN", runId, Map.of("status", "SUCCESS")); return; }
        int pending = repo.countPendingDraft(runId); int expiredSkip = repo.countExpiredSkips(runId);
        LocalDateTime deadline = repo.ldtOf(run.get("formalDeadlineAt"));
        if (deadline != null && now.isAfter(deadline) && (pending > 0 || expiredSkip > 0)) {
            repo.setRunStatus(runId, A3Constants.RUN_EXPIRED, "CONFIRMATION_DEADLINE_PASSED", now);
            repo.audit("A3_DAILY_RUN_EXPIRED", operator, "DAILY_RUN", runId, Map.of("deadline", deadline.toString()));
        } else if (pending > 0) {
            repo.setRunStatus(runId, A3Constants.RUN_WAITING, "PENDING_HUMAN_CONFIRMATION", null);
        } else {
            repo.setRunStatus(runId, A3Constants.RUN_SUCCESS, null, now);
            repo.audit("A3_DAILY_RUN_COMPLETED", operator, "DAILY_RUN", runId, Map.of("status", "SUCCESS"));
        }
    }

    public Map<String,Object> retry(String dailyRunId, Map<String,Object> body, String operator) {
        Map<String,Object> pre = repo.findRun(dailyRunId);
        if (pre == null) throw ResearchSupport.bad("DAILY_RUN_NOT_FOUND", dailyRunId);
        try (A3Lock.Acquired acq = lock.acquire(String.valueOf(pre.get("pipelineDefinitionId")), repo.ldOf(pre.get("tradeDate")))) {
            reconcileOrphans(String.valueOf(pre.get("ledgerPipelineDefinitionId")), repo.ldOf(pre.get("tradeDate")));
            Map<String,Object> run = repo.findRun(dailyRunId); String status = String.valueOf(run.get("status"));
            if (A3Constants.RUN_FAILED.equals(status)) {
                auditRetry(dailyRunId, operator);
                repo.setRunStatus(dailyRunId, A3Constants.RUN_RUNNING, null, null);
                advanceStages(repo.findRun(dailyRunId), operator, String.valueOf(run.get("triggerSource")));
            } else if (A3Constants.RUN_RUNNING.equals(status)) {
                advanceStages(run, operator, String.valueOf(run.get("triggerSource")));
            } else throw ResearchSupport.bad("DAILY_RUN_INVALID_STATE", "仅 FAILED（或崩溃 RUNNING）可 retry: " + status);
            return queryService.detail(dailyRunId);
        }
    }
    private void auditRetry(String runId, String operator) {
        repo.audit("A3_DAILY_RUN_RETRIED", operator, "DAILY_RUN", runId, Map.of("dailyRunId", runId));
    }

    public Map<String,Object> cancel(String dailyRunId, Map<String,Object> body, String operator) {
        String reason = body == null || body.get("reason") == null ? null : String.valueOf(body.get("reason")).trim();
        if (reason == null || reason.isBlank() || reason.length() > 500) throw ResearchSupport.bad("DAILY_RUN_INVALID_STATE", "reason 必填 1..500");
        Map<String,Object> pre = repo.findRun(dailyRunId);
        if (pre == null) throw ResearchSupport.bad("DAILY_RUN_NOT_FOUND", dailyRunId);
        try (A3Lock.Acquired acq = lock.acquire(String.valueOf(pre.get("pipelineDefinitionId")), repo.ldOf(pre.get("tradeDate")))) {
            Map<String,Object> run = repo.findRun(dailyRunId); String status = String.valueOf(run.get("status"));
            if (!List.of(A3Constants.RUN_PENDING, A3Constants.RUN_WAITING, A3Constants.RUN_EXPIRED, A3Constants.RUN_FAILED).contains(status))
                throw ResearchSupport.bad("DAILY_RUN_INVALID_STATE", "当前状态不可取消: " + status);
            LocalDateTime now = A3Time.now(clock);
            repo.setRunStatus(dailyRunId, A3Constants.RUN_CANCELLED, "CANCELLED_BY_OPERATOR", now);
            repo.audit("A3_DAILY_RUN_CANCELLED", operator, "DAILY_RUN", dailyRunId, Map.of("reason", reason, "priorStatus", status));
            return queryService.detail(dailyRunId);
        }
    }

    public Map<String,Object> verify(String dailyRunId, String operator) {
        Map<String,Object> run = repo.findRun(dailyRunId);
        if (run == null) throw ResearchSupport.bad("DAILY_RUN_NOT_FOUND", dailyRunId);
        if (A3Constants.RUN_RUNNING.equals(String.valueOf(run.get("status")))) throw ResearchSupport.bad("DAILY_RUN_LOCK_BUSY", "run is RUNNING");
        Map<String,Object> r = replayService.buildAndVerify(run, operator);
        Map<String,Object> d = new LinkedHashMap<>(); d.put("replayId", r.get("replayId")); d.put("valid", r.get("valid")); d.put("issueCount", r.get("issueCount")); d.put("manifestHash", r.get("manifestHash")); d.put("reused", r.get("reused")); d.put("manifest", r.get("manifest"));
        repo.audit("A3_DAILY_RUN_VERIFIED", operator, "DAILY_RUN", dailyRunId, Map.of("replayId", r.get("replayId"), "valid", r.get("valid"), "issueCount", r.get("issueCount"), "reused", r.get("reused")));
        return d;
    }

    private void reconcileOrphans(String ledgerDef, LocalDate T) {
        for (Map<String,Object> a : repo.runningAttempts(ledgerDef, T)) repo.markOrphan(String.valueOf(a.get("attemptId")), String.valueOf(a.get("runId")));
    }

    /** tick 用：仅当 today 开市且在覆盖内 + 前置校验通过时创建今日 NORMAL run。 */
    public boolean readinessPrecheck(Map<String,Object> def, LocalDate today) {
        LocalDate max = repo.calendarMaxDate(); if (max == null || today.isAfter(max)) return false;
        Integer open = repo.calendarIsOpen(today); if (open == null || open != 1) return false;
        if (repo.nextTradingDay(today) == null) return false;
        Map<String,Object> definition = repo.map(def.get("definitionJson")); Map<String,Object> dr = repo.map(definition.get("dataReadiness"));
        List<Map<String,Object>> lanes = new ArrayList<>(); if (definition.get("lanes") instanceof List<?> ll) for (Object o : ll) { Map<String,Object> l = repo.map(o); if (Boolean.TRUE.equals(l.getOrDefault("enabled", true))) lanes.add(l); }
        if (lanes.isEmpty()) return false;
        int min = dr.get("minBarRows") instanceof Number n ? n.intValue() : 1; if (repo.countBars(today) < min) return false;
        boolean rb0 = !Boolean.FALSE.equals(dr.get("requireB0DailyClose")); boolean rb3 = !Boolean.FALSE.equals(dr.get("requireB3Daily"));
        if (rb0) { Map<String,Object> b0 = repo.findPrereq("P3_B0_DAILY_CLOSE", today, "STREAM_DAILY_CLOSE"); if (b0 == null || b0.get("attemptId") == null || !"SUCCESS".equals(String.valueOf(b0.get("status")))) return false; }
        if (rb3) for (String st : List.of("AUDIT_FULL", "MARKET_QUALITY_SNAPSHOT", "RECONCILE_STREAM_BATCH")) { Map<String,Object> b3 = repo.findPrereq("P3_B3_DAILY_LITE", today, st); String s = b3 == null ? null : String.valueOf(b3.get("status")); String ec = b3 == null ? null : String.valueOf(b3.get("errorCode")); boolean ok = "SUCCESS".equals(s) || ("MARKET_QUALITY_SNAPSHOT".equals(st) && "SKIPPED".equals(s) && "WATCH_SCOPE_EMPTY".equals(ec)); if (!ok) return false; }
        return true;
    }
}
