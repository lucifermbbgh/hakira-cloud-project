package com.hakira.ledger.quant.human.inflight;

import com.fasterxml.jackson.databind.ObjectMapper;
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

class HumanInflightServiceTest {
    private static Map<String,Object> row(Object... kv) {
        Map<String,Object> m = new HashMap<>();
        for (int i=0;i<kv.length;i+=2) m.put(String.valueOf(kv[i]), kv[i+1]);
        return m;
    }

    private JdbcTemplate jdbc() {
        JdbcTemplate j = mock(JdbcTemplate.class);
        when(j.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("FROM quant_exit_decision WHERE parent_decision_id")) {
                return List.of(row("exit_decision_id","EXD-TEST","parent_decision_id","QD-TEST","account_id","SIM-QTEST-01",
                        "decision_date", Date.valueOf("2026-12-18"), "status","CONFIRMED","created_at", "2026-12-29 20:00:00"));
            }
            if (sql.contains("FROM quant_decision WHERE decision_id")) {
                return List.of(row("decision_id","QD-TEST","account_id","SIM-QTEST-01","decision_date",Date.valueOf("2026-12-16"),
                        "rule_id","QR-BANK-SCORE-V1","rule_version",1,"status","CONFIRMED"));
            }
            if (sql.contains("FROM quant_rule WHERE rule_id")) {
                return List.of(row("rule_name","银行趋势质量评分（评分式 v0.1）","industry_code","SW21-BANK"));
            }
            if (sql.contains("FROM quant_exit_decision_item")) {
                return List.of(
                        row("code","000001","name","平安银行","held_qty",300,"available_qty",250,"avg_cost",new BigDecimal("12.0768"),
                                "action","HOLD","exit_reason","NO_TRIGGER_AT_OPEN",
                                "detail_json","{\"openPrice\":12.10,\"netReturn\":-0.02}"),
                        row("code","600015","name","华夏银行","held_qty",100,"available_qty",100,"avg_cost",new BigDecimal("6.8"),
                                "action","SELL","exit_reason","TAKE_PROFIT_NET",
                                "detail_json","{\"openPrice\":6.9,\"netReturn\":0.02}"));
            }
            if (sql.contains("FROM quant_intraday_exit_run WHERE exit_decision_id")) return List.of(row("run_id","IXR-TEST"));
            if (sql.contains("FROM quant_intraday_exit_item WHERE run_id")) {
                return List.of(row("code","000001","outcome","SIMULATED_FILLED_STOP_LOSS","sim_fill_qty",300,
                        "sim_fill_price",new BigDecimal("11.77"),"sim_fill_time","13:54:00","sim_remaining_qty",0,
                        "sim_net_return",new BigDecimal("-0.0297"),"trigger_reason","STOP_LOSS","trigger_bar_time","13:53:00",
                        "trigger_low",new BigDecimal("11.76"),"trigger_high",new BigDecimal("11.80"),
                        "take_profit_price",new BigDecimal("12.16"),"stop_loss_price",new BigDecimal("11.74")));
            }
            if (sql.contains("FROM trade_order WHERE account_id")) {
                return List.of(row("order_id","ORD-1","code","600015","status","FILLED","qty",100,"filled_qty",100,
                        "filled_amount",new BigDecimal("690"),"avg_fill_price",new BigDecimal("6.9")));
            }
            if (sql.contains("FROM trade_fill f JOIN trade_order o")) {
                return List.of(row("code","600015","filled_qty",100,"filled_amount",new BigDecimal("690"),
                        "first_fill_time","2026-12-18T09:30:00","last_fill_time","2026-12-18T09:30:00"));
            }
            if (sql.contains("FROM quant_decision_review WHERE decision_id")) return List.of();
            throw new AssertionError("unexpected sql: " + sql);
        });
        return j;
    }

    @Test
    void buildsHumanInFlightViewWithChineseOutcomesAndNoRawCodesInDefaultText() {
        HumanInflightService s = new HumanInflightService(jdbc(), new ObjectMapper());
        Map<String,Object> d = s.detail("QD-TEST", null, "2026-12-18");
        assertEquals("human-inflight-v1", d.get("schemaVersion"));
        assertEquals("in", d.get("stage"));
        assertEquals("2026-12-18", d.get("asOfDate"));
        assertTrue(String.valueOf(d.get("title")).contains("银行行业"));
        Map<String,Object> sm = (Map<String,Object>) d.get("summary");
        assertEquals(2, sm.get("itemCount")); assertEquals(400L, sm.get("heldQty"));
        assertEquals(1, sm.get("sellItemCount")); assertEquals(0, sm.get("needActionCount")); assertEquals(2, sm.get("doneCount"));
        List<Map<String,Object>> items = (List<Map<String,Object>>) d.get("items");
        assertEquals(2, items.size());
        StringBuilder allBuilder = new StringBuilder(String.valueOf(d.get("conclusionText")));
        for (Map<String,Object> it : items) {
            allBuilder.append(it.get("name")).append(it.get("holdingText")).append(it.get("actionText"))
                    .append(it.get("statusText")).append(it.get("reasonText")).append(it.get("resultText")).append(it.get("reviewText"));
        }
        String all = allBuilder.toString();
        assertFalse(all.contains("SIMULATED_FILLED_STOP_LOSS"));
        assertFalse(all.contains("TAKE_PROFIT_NET"));
        assertFalse(all.contains("HOLD"));
        String joined = String.join(" ", items.stream().map(x -> String.valueOf(x)).toList());
        assertTrue(joined.contains("触发止损"));
        assertTrue(joined.contains("达到净止盈条件"));
        assertTrue(joined.contains("13:54"));
        assertTrue(joined.contains("50 股当日不可卖（T+1）"));
    }
}
