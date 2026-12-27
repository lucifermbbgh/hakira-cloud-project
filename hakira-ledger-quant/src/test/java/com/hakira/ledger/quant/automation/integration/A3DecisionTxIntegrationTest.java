package com.hakira.ledger.quant.automation.integration;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.automation.mapper.AutomationMapper;
import com.hakira.ledger.quant.automation.service.DailyActionTxService;
import com.hakira.ledger.quant.automation.service.DailyStageExecutor;
import com.hakira.ledger.quant.automation.service.DailyTickService;
import com.hakira.ledger.quant.automation.service.StageOutcome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Real Spring transaction + MySQL verification (only when A3_IT_DB_URL points to an isolated DB with phase47 DDL).
 * Review blocking 2: inner @Transactional BizException must escape and be recorded SKIPPED by a new transaction, stage is SUCCESS.
 */
@EnabledIfEnvironmentVariable(named = "A3_IT_DB_URL", matches = ".+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {"alert.events.relay-enabled=false"})
class A3DecisionTxIntegrationTest {
    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> System.getenv("A3_IT_DB_URL"));
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("A3_IT_DB_USER", "root"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("A3_IT_DB_PASSWORD", "root"));
    }
    @Autowired JdbcTemplate jdbc;
    @Autowired AutomationMapper repo;
    @Autowired DailyActionTxService actionTx;
    @Autowired DailyStageExecutor stageExecutor;
    @Autowired DailyTickService tickService;

    String suffix, runId, ruleRunId, accountId, decId, laneKey = "itlane";
    LocalDate T;
    Map<String,Object> lane;
    Map<String,Object> run;

    @BeforeEach void setUp() {
        suffix = Long.toString(System.nanoTime()); runId = "QDR-IT-" + suffix; ruleRunId = "QRUN-IT-" + suffix; accountId = "A3IT-" + suffix; decId = "QD-IT-" + suffix;
        T = LocalDate.of(2024, 1, 2);
        while (count("SELECT COUNT(*) FROM market_calendar WHERE trade_date=?", T) > 0) T = T.minusDays(1);
        jdbc.update("INSERT INTO market_calendar(trade_date,is_open) VALUES(?,1)", T);
        jdbc.update("INSERT INTO trade_account(account_id,name,initial_cash,cash_total,cash_available,frozen_cash,version) VALUES(?,?,?,?,?,?,?)", accountId, "A3 IT", 100000, 100000, 100000, 0, 0);
        jdbc.update("INSERT INTO quant_rule_run(run_id,rule_id,rule_version,trade_date,industry_code,universe_size,hit_count,avg_score,top_n,status) VALUES(?,?,?,?,?,?,?,?,?,?)", ruleRunId, "QR-IT", 1, T, "SW21-MED", 0, 0, null, 10, "DONE");
        lane = new LinkedHashMap<>();
        lane.put("laneKey", laneKey); lane.put("ruleId", "QR-IT"); lane.put("accountId", accountId); lane.put("portfolioId", "PF-IT");
        lane.put("totalBudget", "100000.00"); lane.put("maxItems", 10); lane.put("experimentId", null); lane.put("enabled", true);
        Map<String,Object> def = new LinkedHashMap<>(); def.put("schemaVersion", "a3-daily-def-v1"); def.put("lanes", List.of(lane)); def.put("dataReadiness", Map.of("minBarRows", 1, "requireB0DailyClose", false, "requireB3Daily", false));
        run = new LinkedHashMap<>(); run.put("dailyRunId", runId); run.put("tradeDate", T); run.put("runMode", "BACKFILL"); run.put("backfillReason", "integration test"); run.put("definitionSnapshotJson", def);
    }
    @AfterEach void tearDown() {
        jdbc.update("DELETE FROM quant_daily_action WHERE daily_run_id=?", runId);
        jdbc.update("DELETE FROM quant_decision_item WHERE decision_id=?", decId);
        jdbc.update("DELETE FROM quant_decision WHERE run_id=?", ruleRunId);
        jdbc.update("DELETE FROM quant_rule_run WHERE run_id=?", ruleRunId);
        jdbc.update("DELETE FROM trade_account WHERE account_id=?", accountId);
        jdbc.update("DELETE FROM market_calendar WHERE trade_date=?", T);
    }
    private int count(String sql, Object... args) { Integer n = jdbc.queryForObject(sql, Integer.class, args); return n == null ? 0 : n; }
    private Map<String,Object> callCreate() { return actionTx.createDecision(runId, lane, laneKey, ruleRunId, "BACKFILL", "integration test", T, "A1", LocalDateTime.now()); }

    @Test void innerBizExceptionRollsBackOuterTxAndSkipIsPersistedInNewTx() {
        BizException e = assertThrows(BizException.class, this::callCreate);
        assertTrue(e.getMessage().contains("triggered=1") || e.getMessage().contains("没有 triggered"), e.getMessage());
        assertNull(repo.findAction(runId, "DECISION_CREATE", "DECISION_CREATE", laneKey), "inner BizException 必须回滚整个 createDecision 事务");
        Map<String,Object> skipped = actionTx.recordDecisionSkipped(runId, laneKey, "A1", e.getMessage());
        assertEquals("SKIPPED", skipped.get("status"));
        assertEquals("DECISION_CREATE_REJECTED", skipped.get("errorCode"));
        assertEquals(1, repo.listActions(runId, "DECISION_CREATE", "DECISION_CREATE").size());
        Object aid = skipped.get("actionId");
        Map<String,Object> again = callCreate(); // existing SKIPPED → 复用，不重复重试
        assertEquals("SKIPPED", again.get("status"));
        assertEquals(aid, again.get("actionId"));
        assertEquals(1, repo.listActions(runId, "DECISION_CREATE", "DECISION_CREATE").size());
    }

    @Test void stageCatchesBusinessRejectionOutsideTxWritesSkipAndReturnsSuccessWithoutRetry() {
        repo.saveAction(runId, "RULE_RUN", "RULE_RUN", laneKey, "SUCCESS", false, "RULE_RUN", ruleRunId, "A0", null, null, Map.of("ruleId", "QR-IT"));
        StageOutcome o = stageExecutor.execute(run, "DECISION_CREATE", "A1", 1, LocalDateTime.now());
        assertEquals("SUCCESS", o.status(), o.errorCode() + " " + o.errorMsg());
        Map<String,Object> a = repo.findAction(runId, "DECISION_CREATE", "DECISION_CREATE", laneKey);
        assertNotNull(a); assertEquals("SKIPPED", a.get("status")); assertEquals("DECISION_CREATE_REJECTED", a.get("errorCode"));
        Object aid = a.get("actionId");
        StageOutcome o2 = stageExecutor.execute(run, "DECISION_CREATE", "A2", 2, LocalDateTime.now());
        assertEquals("SUCCESS", o2.status());
        assertEquals(1, repo.listActions(runId, "DECISION_CREATE", "DECISION_CREATE").size());
        assertEquals(aid, repo.findAction(runId, "DECISION_CREATE", "DECISION_CREATE", laneKey).get("actionId"));
    }

    @Test void pendingZeroButActionableStillRequiresPositivePlannedQty() {
        jdbc.update("INSERT INTO quant_decision(decision_id,account_id,source,decision_date,data_cutoff,rule_id,rule_version,run_id,total_budget,max_items,status,confirmed_by,confirmed_at,backfill,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                decId, accountId, "RULE", T, T.atTime(17,0), "QR-IT", 1, ruleRunId, 100000.00, 10, "CONFIRMED", "it", LocalDateTime.now(), 0, "it");
        repo.saveAction(runId, "DECISION_CREATE", "DECISION_CREATE", laneKey, "SUCCESS", false, "DECISION", decId, "A1", null, null, Map.of("decisionId", decId));
        assertEquals(0, repo.countPendingDraft(runId));
        // 无条目或 planned_qty<=0 不构成 actionable（否则会建空 attempt）
        assertEquals(0, repo.countActionableNewConfirmation(runId));
        jdbc.update("INSERT INTO quant_decision_item(decision_id,code,triggered,planned_qty) VALUES(?,?,1,0)", decId, "600000");
        assertEquals(0, repo.countActionableNewConfirmation(runId));
        jdbc.update("UPDATE quant_decision_item SET planned_qty=100 WHERE decision_id=? AND code=?", decId, "600000");
        assertEquals(1, repo.countActionableNewConfirmation(runId));
    }

    @Test void crossDayWaitingRunIsClosedByTickAndPausedDefinitionCreatesNoNewRun() {
        String defId = "P3_A3_IT_CD_" + suffix; String crossId = "QDR-IT-" + suffix;
        LocalDate zoneToday = LocalDate.now(ZoneId.of("Asia/Shanghai")); LocalDate tradeDate = zoneToday.minusDays(1); LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Shanghai"));
        Map<String,Object> r = new LinkedHashMap<>();
        r.put("dailyRunId", crossId); r.put("pipelineDefinitionId", defId); r.put("pipelineDefVersion", 1); r.put("ledgerPipelineDefinitionId", defId);
        r.put("tradeDate", tradeDate); r.put("executionDate", zoneToday); r.put("runMode", "NORMAL"); r.put("runSeq", 0); r.put("status", "WAITING_CONFIRMATION");
        r.put("currentStage", "CHAIN_VERIFY"); r.put("dataCutoff", now.minusMinutes(5)); r.put("formalDeadlineAt", now.plusDays(1));
        r.put("definitionHash", "a".repeat(64)); r.put("definitionSnapshotJson", "{}"); r.put("autoConfirmPolicyJson", "{\"mode\":\"OFF\"}");
        r.put("triggeredBy", "it"); r.put("triggerSource", "MANUAL"); r.put("backfillReason", null); r.put("requestId", null); r.put("requestHash", null);
        r.put("startedAt", now.minusMinutes(5)); r.put("finishedAt", null); r.put("createdAt", now.minusMinutes(5)); r.put("updatedAt", now.minusMinutes(5));
        try {
            repo.insertPipeline(defId, "IT cross-day paused", "{}", "a".repeat(64), "it", now);
            jdbc.update("UPDATE quant_daily_pipeline_def SET status='PAUSED' WHERE pipeline_definition_id=?", defId);
            repo.insertRun(r);
            Map<String,Object> out = tickService.tick(defId, "it-op");
            assertEquals("SUCCESS", repo.findRun(crossId).get("status"), "T 的 WAITING run 应被跨日 tick 收口为 SUCCESS: " + out);
            assertEquals(0, count("SELECT COUNT(*) FROM quant_daily_run WHERE pipeline_definition_id=? AND trade_date=?", defId, zoneToday), "PAUSED 定义不得为今天新建 run");
            @SuppressWarnings("unchecked") List<Map<String,Object>> results = (List<Map<String,Object>>) out.get("results");
            assertTrue(results.stream().anyMatch(x -> crossId.equals(x.get("dailyRunId")) && "ADVANCED".equals(x.get("outcome"))));
        } finally {
            jdbc.update("DELETE FROM quant_daily_run WHERE daily_run_id=?", crossId);
            jdbc.update("DELETE FROM quant_daily_pipeline_def WHERE pipeline_definition_id=?", defId);
            jdbc.update("DELETE FROM audit_log WHERE entity_id=?", crossId);
        }
    }
}
