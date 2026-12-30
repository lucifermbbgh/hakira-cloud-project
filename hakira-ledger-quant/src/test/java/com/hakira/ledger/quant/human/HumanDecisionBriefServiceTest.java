package com.hakira.ledger.quant.human;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.feedback.FeedbackDecisionSnapshotService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.sql.Date;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HumanDecisionBriefServiceTest {
    private JdbcTemplate database(boolean withDetail, List<Map<String,Object>> outcome) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("FROM quant_decision WHERE")) return List.of(decision());
            if (sql.contains("FROM quant_exit_decision WHERE")) return List.of();
            if (sql.contains("FROM quant_decision_item")) return List.of(item("600285","羚锐制药",100,81.11,5), item("000538","云南白药",0,88.55,1));
            if (sql.contains("FROM quant_rule WHERE")) return List.of(Map.of("rule_name","医药趋势质量评分（评分式 v0.1）","description","desc","industry_code","SW21-MED"));
            if (sql.contains("FROM quant_rule_run WHERE")) return List.of(Map.of("run_id","QRUN-TEST","industry_code","SW21-MED","universe_size",79,"hit_count",10,"top_n",10,"status","DONE","trade_date",Date.valueOf("2026-12-28")));
            if (sql.contains("FROM quant_rule_result WHERE")) return withDetail ? List.of(Map.of("code","600285","detail_json", DETAIL)) : List.of();
            if (sql.contains("FROM quant_decision_review WHERE")) return outcome;
            if (sql.contains("quant_factor_validation")) return List.of(Map.of("validation_id","VL-TEST","metric_code","FB_WIN_RATE_20D","sample_status","INSUFFICIENT","status","SUCCESS","date_from",Date.valueOf("2026-12-07"),"date_to",Date.valueOf("2026-12-29")));
            if (sql.contains("quant_decision_feedback_snapshot")) return List.of();
            if (sql.contains("COUNT(*) AS n")) return List.of(Map.of("n",20,"first_date",Date.valueOf("2026-12-07"),"last_date",Date.valueOf("2026-12-28")));
            throw new AssertionError("unexpected sql: " + sql);
        });
        return jdbc;
    }

    private Map<String,Object> decision() {
        Map<String,Object> m = new HashMap<>();
        m.put("decision_id","QD-TEST"); m.put("account_id","SIM-QTEST-01"); m.put("source","RULE");
        m.put("decision_date", Date.valueOf("2026-12-28"));
        m.put("data_cutoff", java.sql.Timestamp.valueOf("2026-12-28 15:00:00"));
        m.put("rule_id","QR-MED-SCORE-V1"); m.put("rule_version",1); m.put("run_id","QRUN-TEST");
        m.put("total_budget",new BigDecimal("50000")); m.put("max_items",10); m.put("status","CONFIRMED");
        return m;
    }
    private Map<String,Object> item(String code,String name,int qty,double score,int rank) {
        Map<String,Object> m = new HashMap<>();
        m.put("code",code); m.put("name",name); m.put("planned_qty",qty); m.put("score",BigDecimal.valueOf(score));
        m.put("rank_no",rank); m.put("triggered",1); m.put("estimated_amount",BigDecimal.valueOf(qty==0?0:2609));
        m.put("reference_price",BigDecimal.valueOf(26.09)); return m;
    }

    private static final String DETAIL = "{\"items\":["
        + "{\"metricCode\":\"TREND_STRENGTH\",\"value\":0.120913,\"weight\":30.0,\"percentile\":0.981,\"direction\":\"HIGHER\"},"
        + "{\"metricCode\":\"ROC20\",\"value\":0.105977,\"weight\":25.0,\"percentile\":0.9684,\"direction\":\"HIGHER\"},"
        + "{\"metricCode\":\"RSI14\",\"value\":51.428571,\"weight\":10.0,\"percentile\":0.9714,\"direction\":\"NEUTRAL\"},"
        + "{\"metricCode\":\"AMT20\",\"value\":316025624.15,\"weight\":15.0,\"percentile\":0.7025,\"direction\":\"HIGHER\"},"
        + "{\"metricCode\":\"VOL20\",\"value\":0.286007,\"weight\":20.0,\"percentile\":0.3608,\"direction\":\"LOWER\"}]}";

    @Test
    void buildsReadableBriefFromRealFieldsWithAtMostThreeReasons() {
        HumanDecisionBriefService service = new HumanDecisionBriefService(database(true, List.of()), new ObjectMapper(), new FeedbackDecisionSnapshotService(database(true, List.of()), new ObjectMapper()));
        Map<String,Object> b = service.brief("QD-TEST");
        assertEquals("human-pre-brief-v1", b.get("schemaVersion"));
        assertEquals("2026-12-28", b.get("asOfDate"));
        assertEquals("2026-12-28 · 医药行业 · 买入决策", b.get("title"));
        assertTrue(String.valueOf(b.get("conclusionText")).contains("2 只候选"));
        assertTrue(String.valueOf(b.get("conclusionText")).contains("1 只形成买入计划"));
        List<Map<String,Object>> reasons = (List<Map<String,Object>>) b.get("reasons");
        assertEquals(3, reasons.size());
        assertTrue(reasons.stream().allMatch(r -> String.valueOf(r.get("text")).contains("羚锐制药")));
        assertFalse(reasons.stream().anyMatch(r -> String.valueOf(r.get("text")).contains("TREND_STRENGTH")));
        assertEquals("OBSERVED_ONLY", ((Map<?,?>) b.get("feedbackUse")).get("state"));
        assertEquals("证据不足", ((Map<?,?>) b.get("confidence")).get("label"));
        assertEquals(20, ((Map<?,?>) b.get("confidence")).get("sampleCount"));
        assertTrue(((Map<?,?>) b.get("technicalDetails")).containsKey("ruleResultDetails"));
        String all = String.valueOf(b) + b.get("conclusionText") + b.get("reasons") + b.get("risks");
        assertFalse(String.valueOf(b.get("title")).contains("EVAL_STD_V2"));
    }

    @Test
    void focusCodeSelectsNamedStockReasonsWithoutLeakingCode() {
        HumanDecisionBriefService service = new HumanDecisionBriefService(database(true, List.of()), new ObjectMapper(), new FeedbackDecisionSnapshotService(database(true, List.of()), new ObjectMapper()));
        Map<String,Object> b = service.brief("QD-TEST", "600285");
        assertEquals("羚锐制药", b.get("focusStockName"));
        assertTrue(String.valueOf(b.get("title")).contains("买入决策"));
        List<Map<String,Object>> rs = (List<Map<String,Object>>) b.get("reasons");
        assertTrue(rs.stream().allMatch(r -> String.valueOf(r.get("text")).contains("羚锐制药")));
    }

    @Test
    void missingDetailDoesNotFabricateReasons() {
        HumanDecisionBriefService service = new HumanDecisionBriefService(database(false, List.of()), new ObjectMapper(), new FeedbackDecisionSnapshotService(database(false, List.of()), new ObjectMapper()));
        Map<String,Object> b = service.brief("QD-TEST");
        assertTrue(((List<?>) b.get("reasons")).isEmpty());
        assertTrue(String.valueOf(b.get("risks")).contains("无法列出"));
    }

    @Test
    void nonBuyDecisionIsRejected() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("FROM quant_decision WHERE")) return List.of();
            if (sql.contains("FROM quant_exit_decision WHERE")) return List.of(Map.of("exit_decision_id","EXD-1"));
            return List.of();
        });
        HumanDecisionBriefService service = new HumanDecisionBriefService(jdbc, new ObjectMapper(), new FeedbackDecisionSnapshotService(jdbc, new ObjectMapper()));
        BizException ex = assertThrows(BizException.class, () -> service.brief("EXD-1"));
        assertTrue(ex.getMessage().contains("目前只提供买入决策"));
    }

    @Test
    void readsFeedbackUseFromSnapshot() {
        JdbcTemplate jdbc = database(true, List.of());
        FeedbackDecisionSnapshotService snap = mock(FeedbackDecisionSnapshotService.class);
        when(snap.view("QD-TEST")).thenReturn(Map.of(
                "state", "OBSERVED_ONLY",
                "stateText", "仅观察，未用于本次买入判断",
                "reason", "来自快照：反馈验证证据不足"));
        HumanDecisionBriefService service = new HumanDecisionBriefService(jdbc, new ObjectMapper(), snap);
        Map<String,Object> b = service.brief("QD-TEST");
        Map<?,?> fu = (Map<?,?>) b.get("feedbackUse");
        assertEquals("来自快照：反馈验证证据不足", fu.get("reason"));
        assertEquals("OBSERVED_ONLY", fu.get("state"));
    }

}
