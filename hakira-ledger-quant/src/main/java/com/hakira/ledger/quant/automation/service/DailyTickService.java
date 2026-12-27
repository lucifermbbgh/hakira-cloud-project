package com.hakira.ledger.quant.automation.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.automation.mapper.AutomationMapper;
import com.hakira.ledger.quant.automation.support.A3Constants;
import com.hakira.ledger.quant.automation.support.A3Lock;
import com.hakira.ledger.quant.automation.support.A3Time;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A3 tick：过期、续跑未终态 run（含跨日 WAITING）、仅就绪时创建 today NORMAL run。 */
@Service
public class DailyTickService {
    private final AutomationMapper repo;
    private final DailyRunService runService;
    private final DailyPipelineDefService defService;
    private final A3Lock lock;
    private final Clock clock;
    public DailyTickService(AutomationMapper repo, DailyRunService runService, DailyPipelineDefService defService, A3Lock lock, Clock clock) {
        this.repo = repo; this.runService = runService; this.defService = defService; this.lock = lock; this.clock = clock;
    }

    public Map<String,Object> tick(String pipelineDefinitionId, String operator) {
        LocalDateTime now = A3Time.now(clock); LocalDate today = A3Time.today(clock);
        List<Map<String,Object>> results = new ArrayList<>();
        // 1) expire all WAITING beyond deadline
        for (Map<String,Object> row : repo.jdbc().queryForList("SELECT daily_run_id AS dailyRunId, pipeline_definition_id AS pipelineDefinitionId, trade_date AS tradeDate FROM quant_daily_run WHERE status='WAITING_CONFIRMATION' AND formal_deadline_at < ? ORDER BY daily_run_id", now)) {
            String id = String.valueOf(row.get("dailyRunId")); String def = String.valueOf(row.get("pipelineDefinitionId")); LocalDate T = repo.ldOf(row.get("tradeDate"));
            try (A3Lock.Acquired a = lock.acquire(def, T)) {
                Map<String,Object> r = repo.findRun(id);
                if (r != null && A3Constants.RUN_WAITING.equals(String.valueOf(r.get("status"))) && repo.ldtOf(r.get("formalDeadlineAt")) != null && now.isAfter(repo.ldtOf(r.get("formalDeadlineAt")))) {
                    repo.setRunStatus(id, A3Constants.RUN_EXPIRED, "CONFIRMATION_DEADLINE_PASSED", now);
                    repo.audit("A3_DAILY_RUN_EXPIRED", operator, "DAILY_RUN", id, Map.of("deadline", String.valueOf(r.get("formalDeadlineAt"))));
                }
                results.add(result(def, "EXPIRED", id, "EXPIRED", "deadline passed"));
            } catch (BizException e) {
                if (String.valueOf(e.getMessage()).contains("DAILY_RUN_LOCK_BUSY")) results.add(result(def, "LOCK_BUSY", id, null, "lock busy"));
                else throw e;
            }
        }
        // 2) active defs
        List<Map<String,Object>> defs = repo.listActivePipelines();
        for (Map<String,Object> def : defs) {
            String defId = String.valueOf(def.get("pipelineDefinitionId"));
            if (pipelineDefinitionId != null && !pipelineDefinitionId.isBlank() && !pipelineDefinitionId.equals(defId)) continue;
            // 3a all unresolved runs for this def (including previous-day WAITING)
            for (Map<String,Object> r : repo.jdbc().queryForList("SELECT daily_run_id AS dailyRunId, status, trade_date AS tradeDate FROM quant_daily_run WHERE pipeline_definition_id=? AND status IN ('PENDING','RUNNING','WAITING_CONFIRMATION') ORDER BY created_at ASC, daily_run_id ASC", defId)) {
                String id = String.valueOf(r.get("dailyRunId"));
                try {
                    Map<String,Object> detail = runService.advanceExisting(id, operator, "SCHEDULE");
                    Map<String,Object> dr = repo.map(detail.get("dailyRun"));
                    String st = String.valueOf(dr.get("status"));
                    String outcome = A3Constants.RUN_FAILED.equals(st) ? "FAILED" : (A3Constants.RUN_SKIPPED.equals(st) ? "SKIPPED" : (A3Constants.RUN_EXPIRED.equals(st) ? "EXPIRED" : "ADVANCED"));
                    results.add(result(defId, outcome, id, st, null));
                } catch (BizException e) {
                    if (String.valueOf(e.getMessage()).contains("DAILY_RUN_LOCK_BUSY")) results.add(result(defId, "LOCK_BUSY", id, null, "lock busy"));
                    else results.add(result(defId, "FAILED", id, null, String.valueOf(e.getMessage())));
                }
            }
            // 3b create today's normal run only when calendar open and readiness precheck passes
            LocalDate max = repo.calendarMaxDate(); Integer open = repo.calendarIsOpen(today);
            if (max == null || today.isAfter(max)) { results.add(result(defId, "NOOP", null, null, "CALENDAR_NOT_COVERED")); continue; }
            if (open == null || open != 1) { results.add(result(defId, "NOOP", null, null, "NOT_TRADING_DAY")); continue; }
            if (repo.findNormalRun(defId, today) != null) continue;
            if (!runService.readinessPrecheck(def, today)) { results.add(result(defId, "NOOP", null, null, "NOT_READY")); continue; }
            try {
                Map<String,Object> body = new LinkedHashMap<>(); body.put("pipelineDefinitionId", defId); body.put("tradeDate", today.toString()); body.put("runMode", A3Constants.MODE_NORMAL);
                Map<String,Object> detail = runService.ensureAndAdvance(body, operator, "SCHEDULE");
                Map<String,Object> dr = repo.map(detail.get("dailyRun"));
                results.add(result(defId, "ADVANCED", String.valueOf(dr.get("dailyRunId")), String.valueOf(dr.get("status")), null));
            } catch (BizException e) {
                if (String.valueOf(e.getMessage()).contains("DAILY_RUN_LOCK_BUSY")) results.add(result(defId, "LOCK_BUSY", null, null, "lock busy"));
                else results.add(result(defId, "FAILED", null, null, String.valueOf(e.getMessage())));
            }
        }
        Map<String,Object> out = new LinkedHashMap<>(); out.put("asOf", A3Time.iso(now)); out.put("results", results); return out;
    }
    private static Map<String,Object> result(String defId, String outcome, String runId, String status, String reason) {
        Map<String,Object> x = new LinkedHashMap<>(); x.put("pipelineDefinitionId", defId); x.put("outcome", outcome); if (runId != null) x.put("dailyRunId", runId); if (status != null) x.put("status", status); if (reason != null) x.put("reason", reason); return x;
    }
}
