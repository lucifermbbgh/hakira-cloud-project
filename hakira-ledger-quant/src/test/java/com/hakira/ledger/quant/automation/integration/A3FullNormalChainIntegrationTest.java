package com.hakira.ledger.quant.automation.integration;

import com.hakira.ledger.quant.automation.client.EntryClient;
import com.hakira.ledger.quant.automation.client.TradeClient;
import com.hakira.ledger.quant.automation.mapper.AutomationMapper;
import com.hakira.ledger.quant.automation.service.DailyPipelineDefService;
import com.hakira.ledger.quant.automation.service.DailyQueryService;
import com.hakira.ledger.quant.automation.service.DailyRunService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * PHASE3-11 预审补证：NORMAL 11-stage 全链集成测试（固定 Clock=today=2026-12-25 周五 17:50 Asia/Shanghai）。
 * 仅在 A3_IT_DB_URL 指向已应用 dev DDL + phase47 的隔离 schema 时运行；只从 A3_IT_SEED_DB（默认 hakira_ledger_dev）读种子。
 * TradeClient / EntryClient 用 Spring @MockBean 局部 fake；其余 quant 服务、3-09 EVALUATION、A3 replay 全部走真实 Spring + MySQL。
 */
@EnabledIfEnvironmentVariable(named = "A3_IT_DB_URL", matches = ".+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {"alert.events.relay-enabled=false"})
@Import(A3FullNormalChainIntegrationTest.FixedClockConfig.class)
class A3FullNormalChainIntegrationTest {
    static final String SEED_DB = env("A3_IT_SEED_DB", "hakira_ledger_dev");
    static final String EXP_ID = "EXP-20261227-ac066181";
    static final String SV_ID = "SV-20261227-14c92968";
    static final String RULE_ID = "QR-MED-SCORE-V1";
    static final LocalDate T = LocalDate.of(2026, 12, 25);

    @TestConfiguration
    static class FixedClockConfig {
        @Bean @Primary Clock a3FixedClock() { return Clock.fixed(Instant.parse("2026-12-25T09:50:00Z"), ZoneId.of("Asia/Shanghai")); }
    }
    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> System.getenv("A3_IT_DB_URL"));
        r.add("spring.datasource.username", () -> env("A3_IT_DB_USER", "root"));
        r.add("spring.datasource.password", () -> env("A3_IT_DB_PASSWORD", "root"));
    }
    private static String env(String k, String d) { String v = System.getenv(k); return v == null || v.isBlank() ? d : v; }

    @Autowired JdbcTemplate jdbc;
    @Autowired AutomationMapper repo;
    @Autowired DailyPipelineDefService pipelineService;
    @Autowired DailyRunService runService;
    @Autowired DailyQueryService queryService;
    @MockBean TradeClient tradeClient;
    @MockBean EntryClient entryClient;

    @Test void normalElevenStagesDefaultOffWithFakeTradeEntryAndReplay() {
        seed();
        // A3TradeClient：首日无单也返回正常执行摘要；reconcile 三项差 0；不调用 createOrder。
        Map<String,Object> exec = new LinkedHashMap<>(); exec.put("filled", List.of()); exec.put("rejected", List.of()); exec.put("skipped", List.of()); exec.put("expired", List.of());
        exec.put("filledCount", 0); exec.put("rejectedCount", 0); exec.put("skippedCount", 0); exec.put("expiredCount", 0);
        when(tradeClient.executeOrders(eq(T))).thenReturn(exec);
        when(tradeClient.reconcile(anyString())).thenReturn(Map.of("diffCash", "0", "diffCost", "0.00", "diffPnl", 0));
        // A3EntryClient：链已完整、无待锚定，不再发 anchor；对账成功；verifyAfter 用同一个 verifyChain stub。
        Map<String,Object> chainVerify = new LinkedHashMap<>(); chainVerify.put("valid", true); chainVerify.put("chainValid", true);
        chainVerify.put("unanchoredVouchers", 0); chainVerify.put("unanchoredAuditEvents", 0);
        chainVerify.put("mismatchedVouchers", 0); chainVerify.put("mismatchedAudit", 0); chainVerify.put("mismatchedPeriods", 0); chainVerify.put("issues", List.of());
        when(entryClient.verifyChain()).thenReturn(chainVerify);
        when(entryClient.reconcileChain()).thenReturn(Map.of("valid", true, "matched", 0, "mismatched", 0, "unanchored", 0));

        String suffix = Long.toString(System.nanoTime()); String defId = "P3_A3_IT_FC_" + suffix;
        Map<String,Object> lane = new LinkedHashMap<>();
        lane.put("laneKey", "med"); lane.put("ruleId", RULE_ID); lane.put("accountId", "SIM-001"); lane.put("portfolioId", "PF-PAPER");
        lane.put("totalBudget", "100000.00"); lane.put("maxItems", 10); lane.put("exitPolicy", null); lane.put("experimentId", null); lane.put("note", null); lane.put("enabled", true);
        Map<String,Object> def = new LinkedHashMap<>(); def.put("schemaVersion", "a3-daily-def-v1"); def.put("lanes", List.of(lane));
        def.put("dataReadiness", Map.of("minBarRows", 1, "requireB0DailyClose", false, "requireB3Daily", false));
        Map<String,Object> pbody = new LinkedHashMap<>(); pbody.put("pipelineDefinitionId", defId); pbody.put("pipelineName", "A3 IT 11-stage"); pbody.put("definition", def);
        pipelineService.create(pbody, "it-op");

        Map<String,Object> body = new LinkedHashMap<>(); body.put("pipelineDefinitionId", defId); body.put("tradeDate", T.toString()); body.put("runMode", "NORMAL");
        Map<String,Object> detail = runService.ensureAndAdvance(body, "it-op", "MANUAL");
        Map<String,Object> dr = repo.map(detail.get("dailyRun"));
        String runId = String.valueOf(dr.get("dailyRunId"));
        assertNotNull(runId);
        // 11 stages 全部按固定顺序 SUCCESS；默认 OFF → 有 DRAFT 决策 → 等待人工确认。
        assertEquals("WAITING_CONFIRMATION", dr.get("status"), "expected WAITING_CONFIRMATION: " + detail);
        assertEquals("PENDING_HUMAN_CONFIRMATION", dr.get("waitingReason"));
        List<Map<String,Object>> stages = repo.listOfMaps(detail.get("stages"));
        List<String> stageOrder = new ArrayList<>(); for (Map<String,Object> s : stages) stageOrder.add(String.valueOf(s.get("stage")));
        assertEquals(List.of("GUARD","EXECUTE_ORDERS","REVIEW","METRIC","RULE_RUN","DECISION_CREATE","AUTO_CONFIRM","ORDER_CREATE","EVALUATION","ANCHOR","CHAIN_VERIFY"), stageOrder, "11 stage order");
        for (Map<String,Object> s : stages) { assertEquals("SUCCESS", s.get("status"), "stage " + s.get("stage") + " " + s.get("errorCode") + " " + s.get("errorMsg")); assertEquals(1, ((Number) s.get("attempt")).intValue()); }
        assertEquals("OFF", repo.map(detail.get("autoConfirmPolicy")).get("mode"));
        // Action ledger：RULE_RUN / DECISION_CREATE / EVALUATION 各 1；AUTO_CONFIRM 与 ORDER_CREATE 因默认 OFF 无 action。
        List<Map<String,Object>> actions = repo.listActions(runId);
        Map<String,Integer> actionCount = new LinkedHashMap<>(); for (Map<String,Object> a : actions) actionCount.merge(String.valueOf(a.get("actionType")) + ":" + a.get("status"), 1, Integer::sum);
        assertEquals(1, actionCount.getOrDefault("RULE_RUN:SUCCESS", 0), actionCount.toString());
        assertEquals(1, actionCount.getOrDefault("DECISION_CREATE:SUCCESS", 0), actionCount.toString());
        assertEquals(1, actionCount.getOrDefault("EVALUATION:SUCCESS", 0), actionCount.toString());
        assertFalse(actionCount.containsKey("AUTO_CONFIRM:SUCCESS") || actionCount.containsKey("AUTO_CONFIRM:SKIPPED"), actionCount.toString());
        assertFalse(actionCount.containsKey("ORDER_CREATE:SUCCESS") || actionCount.containsKey("ORDER_CREATE:RUNNING"), actionCount.toString());
        verify(tradeClient, never()).createOrder(any());
        // 决策保持 DRAFT，pending>0；ORDER_CREATE/EVALUATION/ANCHOR 指标与 replays。
        int pending = repo.countPendingDraft(runId); assertTrue(pending > 0, "default OFF must leave DRAFT decisions, pending=" + pending);
        Map<String,Object> counts = repo.map(detail.get("counts"));
        assertEquals(pending, ((Number) counts.get("pendingConfirmation")).intValue());
        assertNotNull(detail.get("latestReplay"), "latestReplay must exist");
        Map<String,Object> replayRef = repo.map(detail.get("latestReplay")); assertTrue(boolVal(replayRef.get("valid"))); assertEquals(0, ((Number) replayRef.get("issueCount")).intValue());
        String replayId = String.valueOf(replayRef.get("replayId")); assertTrue(replayId.matches("QCR-20261225-[0-9a-f]{8}"), replayId);
        List<Map<String,Object>> reports = repo.listOfMaps(detail.get("reports"));
        assertEquals(1, reports.size(), "seeded REGISTERED experiment should yield one 3-09 report: " + reports);
        assertNotNull(reports.get(0).get("reportId"));
        // attempts/ledger：NORMAL 11 stage，latestAttempts 11 行均 SUCCESS attempt 1；旧 ledger 表结构未改。
        List<Map<String,Object>> atts = repo.latestAttempts(defId, T);
        assertEquals(11, atts.size()); for (Map<String,Object> a : atts) { assertEquals("SUCCESS", a.get("status")); assertEquals(1, ((Number) a.get("attempt")).intValue()); assertNotNull(a.get("attemptId")); }
        // replay manifest/replay 表 + verify 同 hash 复用。
        Map<String,Object> replay = queryService.replay(replayId);
        Map<String,Object> manifest = repo.map(replay.get("manifestJson"));
        assertEquals("a3-chain-replay-v1", manifest.get("schemaVersion"));
        assertEquals(10, repo.listOfMaps(manifest.get("stages")).size(), "manifest excludes CHAIN_VERIFY self");
        assertEquals(1, repo.listOfMaps(manifest.get("reports")).size());
        assertEquals(pending, repo.listOfMaps(manifest.get("decisions")).size());
        List<Map<String,Object>> checks = repo.listOfMaps(manifest.get("checks"));
        for (Map<String,Object> c : checks) assertTrue(boolVal(c.get("ok")), "manifest check failed: " + c);
        assertEquals("WAITING_CONFIRMATION", manifest.get("dailyRunStatus"));
        assertTrue(repo.listOfMaps(manifest.get("issues")).isEmpty());
        assertTrue(repo.listOfMaps(manifest.get("warnings")).isEmpty());
        Map<String,Object> again = runService.verify(runId, "it-op");
        assertEquals(replayId, again.get("replayId")); assertTrue(boolVal(again.get("reused"))); assertTrue(boolVal(again.get("valid")));
        // 输出关键计数供日志/报告。
        System.out.println("[A3-IT-FULLCHAIN] run=" + runId + " stages=" + stages.size() + " pending=" + pending + " reports=" + reports.size() + " replay=" + replayId + " checks=" + checks.size());
    }

    private void seed() {
        if (!SEED_DB.matches("[A-Za-z0-9_]+")) throw new IllegalArgumentException("bad A3_IT_SEED_DB: " + SEED_DB);
        copy("quant_metric", "1=1");
        copy("quant_industry_member", "1=1");
        copy("market_calendar", "1=1");
        copy("quant_rule", "rule_id='" + RULE_ID + "'");
        copy("quant_rule_item", "rule_id='" + RULE_ID + "'");
        copy("trade_account", "account_id='SIM-001'");
        copy("portfolio", "portfolio_id='PF-PAPER'");
        copy("quant_benchmark", "1=1");
        copy("quant_strategy_version", "strategy_version_id='" + SV_ID + "'");
        // 只复制该行业（SW21-MED）成员、2026-01-01..T 的日线（满足 60 日指标回看）；不含任何 dev 决策/订单。
        jdbc.update("INSERT IGNORE INTO market_daily_bar SELECT b.* FROM " + SEED_DB + ".market_daily_bar b WHERE b.trade_date BETWEEN '2026-01-01' AND '2026-12-25' AND b.code IN (SELECT m.code FROM " + SEED_DB + ".quant_industry_member m WHERE m.standard_code='SW2021' AND m.as_of_date=(SELECT MAX(x.as_of_date) FROM " + SEED_DB + ".quant_industry_member x WHERE x.standard_code='SW2021') AND (m.industry_code='SW21-MED' OR m.industry_code LIKE 'SW21-MED-%'))");
        // 3-09 EVALUATION 的真实报告：复制 dev 已登记实验并只调整到本测试时点（隔离 schema；不写 dev）。
        jdbc.update("DELETE FROM quant_experiment WHERE experiment_id=?", EXP_ID);
        jdbc.update("INSERT INTO quant_experiment SELECT * FROM " + SEED_DB + ".quant_experiment WHERE experiment_id=?", EXP_ID);
        jdbc.update("UPDATE quant_experiment SET registered_at='2026-11-28 00:00:00.000', window_start_date='2026-12-01', window_end_date='2026-12-25' WHERE experiment_id=?", EXP_ID);
    }
    private void copy(String table, String where) { jdbc.update("INSERT IGNORE INTO " + table + " SELECT * FROM " + SEED_DB + "." + table + " WHERE " + where); }
    private static boolean boolVal(Object v) { if (v == null) return false; if (v instanceof Boolean b) return b; return "true".equalsIgnoreCase(String.valueOf(v)) || "1".equals(String.valueOf(v)); }
}
