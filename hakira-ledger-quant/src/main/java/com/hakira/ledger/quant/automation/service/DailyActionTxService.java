package com.hakira.ledger.quant.automation.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.automation.gate.ExperimentStopGate;
import com.hakira.ledger.quant.automation.mapper.AutomationMapper;
import com.hakira.ledger.quant.automation.support.A3Constants;
import com.hakira.ledger.quant.automation.support.A3Time;
import com.hakira.ledger.quant.dto.QuantDecisionCreateRequest;
import com.hakira.ledger.quant.service.QuantDecisionService;
import com.hakira.ledger.quant.service.QuantRuleService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** PHASE3-10 A3 quant 侧 action+effect 同事务（独立 Bean，避免 @Transactional 自调用失效）。 */
@Service
public class DailyActionTxService {
    private final AutomationMapper repo;
    private final QuantRuleService ruleService;
    private final QuantDecisionService decisionService;
    private final ExperimentStopGate stopGate;
    private final Clock clock;

    public DailyActionTxService(AutomationMapper repo, QuantRuleService ruleService,
                                QuantDecisionService decisionService, ExperimentStopGate stopGate, Clock clock) {
        this.repo = repo; this.ruleService = ruleService; this.decisionService = decisionService; this.stopGate = stopGate; this.clock = clock;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String,Object> runRule(String runId, String laneKey, String ruleId, LocalDate tradeDate, String attemptId, LocalDateTime now) {
        Map<String,Object> old = repo.findAction(runId, "RULE_RUN", "RULE_RUN", laneKey);
        if (old != null && ("SUCCESS".equals(old.get("status")) || "SKIPPED".equals(old.get("status")))) return old;
        Map<String,Object> r = ruleService.run(ruleId, tradeDate.toString());
        Map<String,Object> run = repo.map(r.get("run"));
        String ruleRunId = run.get("runId") == null ? null : String.valueOf(run.get("runId"));
        if (ruleRunId == null) throw new IllegalStateException("QuantRuleService.run 返回缺少 run.runId");
        Map<String,Object> detail = new LinkedHashMap<>();
        detail.put("ruleId", ruleId);
        detail.put("ruleVersion", run.get("ruleVersion"));
        detail.put("tradeDate", tradeDate.toString());
        detail.put("industryCode", run.get("industryCode"));
        detail.put("universeSize", run.get("universeSize"));
        detail.put("hitCount", run.get("hitCount"));
        detail.put("avgScore", run.get("avgScore"));
        detail.put("topN", run.get("topN"));
        repo.saveAction(runId, "RULE_RUN", "RULE_RUN", laneKey, "SUCCESS", false, "RULE_RUN", ruleRunId, attemptId, null, null, detail);
        return repo.findAction(runId, "RULE_RUN", "RULE_RUN", laneKey);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String,Object> createDecision(String runId, Map<String,Object> lane, String laneKey, String ruleRunId,
                                             String runMode, String backfillReason, LocalDate tradeDate,
                                             String attemptId, LocalDateTime now) {
        Map<String,Object> old = repo.findAction(runId, "DECISION_CREATE", "DECISION_CREATE", laneKey);
        if (old != null && ("SUCCESS".equals(old.get("status")) || "SKIPPED".equals(old.get("status")))) return old;
        QuantDecisionCreateRequest req = new QuantDecisionCreateRequest();
        req.setRunId(ruleRunId);
        req.setAccountId(String.valueOf(lane.get("accountId")));
        req.setTotalBudget(new BigDecimal(String.valueOf(lane.get("totalBudget"))));
        Object max = lane.get("maxItems");
        req.setMaxItems(max instanceof Number n ? n.intValue() : (max == null ? 10 : Integer.parseInt(String.valueOf(max))));
        if (lane.get("exitPolicy") instanceof Map<?,?> ep) {
            Map<String,Object> m = new LinkedHashMap<>();
            for (var e : ep.entrySet()) m.put(String.valueOf(e.getKey()), e.getValue());
            req.setExitPolicy(m);
        }
        Object note = lane.get("note"); if (note != null) req.setNote(String.valueOf(note));
        Object exp = lane.get("experimentId"); if (exp != null && !String.valueOf(exp).isBlank()) req.setExperimentId(String.valueOf(exp));
        boolean backfill = A3Constants.MODE_BACKFILL.equals(runMode);
        req.setBackfill(backfill); if (backfill) req.setBackfillReason(backfillReason);
        Map<String,Object> created = decisionService.create(req, A3Constants.SYSTEM_DAILY);
        Map<String,Object> dec = repo.map(created.get("decision"));
        String decisionId = dec.get("decisionId") == null ? null : String.valueOf(dec.get("decisionId"));
        if (decisionId == null) throw new IllegalStateException("QuantDecisionService.create 缺少 decision.decisionId");
        Map<String,Object> detail = new LinkedHashMap<>();
        detail.put("laneKey", laneKey); detail.put("runId", ruleRunId); detail.put("decisionId", decisionId);
        detail.put("experimentId", req.getExperimentId()); detail.put("backfill", backfill); detail.put("decisionStatus", "DRAFT");
        repo.saveAction(runId, "DECISION_CREATE", "DECISION_CREATE", laneKey, "SUCCESS", false, "DECISION", decisionId, attemptId, null, null, detail);
        return repo.findAction(runId, "DECISION_CREATE", "DECISION_CREATE", laneKey);
    }

    /**
     * v2 review fix：业务拒绝的 SKIPPED 必须在 createDecision 事务已经回滚之后、用独立新事务保存。
     * 调用方是 DailyStageExecutor（另一个 Bean），只在外层 catch BIZ 后调用本方法；不能在同一事务内 catch 内层 BizException。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public Map<String,Object> recordDecisionSkipped(String runId, String laneKey, String attemptId, String message) {
        Map<String,Object> old = repo.findAction(runId, "DECISION_CREATE", "DECISION_CREATE", laneKey);
        if (old != null && "SUCCESS".equals(old.get("status"))) return old;
        Map<String,Object> detail = new LinkedHashMap<>();
        detail.put("laneKey", laneKey); detail.put("reason", message);
        repo.saveAction(runId, "DECISION_CREATE", "DECISION_CREATE", laneKey, "SKIPPED", false, null, null, attemptId, "DECISION_CREATE_REJECTED", message, detail);
        return repo.findAction(runId, "DECISION_CREATE", "DECISION_CREATE", laneKey);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String,Object> autoConfirm(String runId, String decisionId, String attemptId, String experimentId, String experimentDefinitionHash,
                                          String ruleId, String ruleVersion, String ruleRunId, LocalDateTime formalDeadlineAt) {
        Map<String,Object> old = repo.findAction(runId, "AUTO_CONFIRM", "AUTO_CONFIRM", decisionId);
        if (old != null && ("SUCCESS".equals(old.get("status")) || "SKIPPED".equals(old.get("status")))) return old;
        // v2 review fix：事务内再次用当前 Clock 判断 deadline（跨 09:30 的慢确认必须 SKIPPED）
        if (formalDeadlineAt == null || A3Time.now(clock).isAfter(formalDeadlineAt)) {
            repo.saveAction(runId, "AUTO_CONFIRM", "AUTO_CONFIRM", decisionId, "SKIPPED", false, "DECISION", decisionId, attemptId, "FORMAL_WINDOW_CLOSED", "已过正式确认截止", Map.of("decisionId", decisionId));
            return repo.findAction(runId, "AUTO_CONFIRM", "AUTO_CONFIRM", decisionId);
        }
        Map<String,Object> locked = null;
        var rows = repo.jdbc().queryForList("SELECT decision_id AS decisionId, status FROM quant_decision WHERE decision_id=? FOR UPDATE", decisionId);
        if (!rows.isEmpty()) locked = rows.get(0);
        if (locked == null || !"DRAFT".equals(locked.get("status"))) {
            repo.saveAction(runId, "AUTO_CONFIRM", "AUTO_CONFIRM", decisionId, "SKIPPED", false, "DECISION", decisionId, attemptId,
                    "AUTO_CONFIRM_ALREADY_CONFIRMED", "决策已非 DRAFT", Map.of("decisionId", decisionId));
            return repo.findAction(runId, "AUTO_CONFIRM", "AUTO_CONFIRM", decisionId);
        }
        if (stopGate.isStopped(experimentId)) {
            repo.saveAction(runId, "AUTO_CONFIRM", "AUTO_CONFIRM", decisionId, "SKIPPED", false, "DECISION", decisionId, attemptId,
                    "AUTO_CONFIRM_EXPERIMENT_STOPPED", "实验已停止", Map.of("experimentId", experimentId));
            return repo.findAction(runId, "AUTO_CONFIRM", "AUTO_CONFIRM", decisionId);
        }
        decisionService.confirm(decisionId, A3Constants.SYSTEM_AUTO_CONFIRM);
        Map<String,Object> after = repo.findDecisionRow(decisionId);
        Map<String,Object> detail = new LinkedHashMap<>();
        detail.put("decisionId", decisionId); detail.put("experimentId", experimentId);
        detail.put("experimentDefinitionHash", experimentDefinitionHash); detail.put("ruleId", ruleId);
        detail.put("ruleVersion", ruleVersion); detail.put("runId", ruleRunId); detail.put("policyMode", "EXPERIMENT_ONLY");
        detail.put("confirmedBy", A3Constants.SYSTEM_AUTO_CONFIRM);
        detail.put("confirmedAt", after == null ? null : after.get("confirmedAt"));
        repo.saveAction(runId, "AUTO_CONFIRM", "AUTO_CONFIRM", decisionId, "SUCCESS", false, "DECISION", decisionId, attemptId, null, null, detail);
        Map<String,Object> auditDetail = new LinkedHashMap<>();
        auditDetail.put("dailyRunId", runId); auditDetail.put("decisionId", decisionId); auditDetail.put("experimentId", experimentId);
        auditDetail.put("policyMode", "EXPERIMENT_ONLY"); auditDetail.put("autoConfirmAllowed", true);
        auditDetail.put("ruleId", ruleId); auditDetail.put("ruleVersion", ruleVersion); auditDetail.put("runId", ruleRunId);
        repo.audit("A3_AUTO_CONFIRMED", A3Constants.SYSTEM_AUTO_CONFIRM, "DECISION", decisionId, auditDetail);
        return repo.findAction(runId, "AUTO_CONFIRM", "AUTO_CONFIRM", decisionId);
    }
}
