package com.hakira.ledger.trade.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Opt-in transaction integration test against an isolated/dev MySQL (PHASE317_IT_DB_URL).
 * The test transaction is rolled back; the temporary account, decision, run, order, fill,
 * position, outbox event and audit row must not survive.
 */
@EnabledIfEnvironmentVariable(named = "PHASE317_IT_DB_URL", matches = ".+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"trade.events.enabled=false", "spring.kafka.listener.auto-startup=false"})
@Transactional
class DailyExitBackfillServiceIT {
    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> System.getenv("PHASE317_IT_DB_URL"));
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("PHASE317_IT_DB_USER", "root"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("PHASE317_IT_DB_PASSWORD", "root"));
    }

    @Autowired DailyExitBackfillService service;
    @Autowired JdbcTemplate jdbc;

    private static String s(Object o) { return o == null ? null : String.valueOf(o); }

    @Test
    void booksDailyTakeProfitIntoFormalOrderFillOutboxAndIsIdempotent() {
        String suffix = Long.toString(System.nanoTime());
        String account = "SIM-QTEST-01-IT-" + suffix;
        String parent = "QD-DIT-" + suffix;
        String runId = "DXR-IT-" + suffix;
        String exitId = "EXD-IT-" + suffix;
        String priorOrder = "ORD-BUY-IT-" + suffix;
        String code = "600285";
        String portfolio = "PF-DIT-" + suffix;
        jdbc.update("INSERT INTO trade_account(account_id,name,initial_cash,cash_total,cash_available,frozen_cash,version) VALUES(?,?,?,?,?,?,?)",
                account, "Daily Exit IT", 100000, 100000, 100000, 0, 0);
        jdbc.update("INSERT INTO trade_position(account_id,code,qty_total,qty_available,qty_frozen,cost_amount,cost_price) VALUES(?,?,?,?,?,?,?)",
                account, code, 100, 100, 0, 1000.00, 10.000000);
        jdbc.update("INSERT INTO quant_decision(decision_id,account_id,source,decision_date,data_cutoff,total_budget,max_items,status,confirmed_by,confirmed_at,backfill,backfill_reason,created_by) " +
                        "VALUES(?,?,?,?,?,?,?,?,?,NOW(),?,?,?)",
                parent, account, "RULE", "2026-01-05", "2026-01-05 15:00:00", 50000, 10, "CONFIRMED", "it", 1, "PHASE3-17 daily exit integration fixture", "it");
        jdbc.update("INSERT INTO quant_exit_decision(exit_decision_id,parent_decision_id,account_id,decision_date,data_cutoff,policy_json,status,confirmed_by,confirmed_at,created_by) " +
                        "VALUES(?,?,?,?,?,?,?,?,NOW(),?)",
                exitId, parent, account, "2026-01-06", "2026-01-06 09:30:00", "{\"takeProfitNetPct\":0.005,\"stopLossPct\":0.03,\"timeExit\":\"T+1_CLOSE\"}", "CONFIRMED", "it", "it");
        jdbc.update("INSERT INTO trade_order(order_id,account_id,code,side,qty,status,execution_policy,signal_date,portfolio_id,decision_id,trade_date,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                priorOrder, account, code, "BUY", 100, "FILLED", "NEXT_OPEN", "2026-01-05", portfolio, parent, "2026-01-05", "it");
        jdbc.update("INSERT INTO quant_daily_exit_run(run_id,exit_decision_id,parent_decision_id,account_id,trade_date,participation_rate,policy_json,status,created_by) VALUES(?,?,?,?,?,?,?,?,?)",
                runId, exitId, parent, account, "2026-01-06", 0.10, "{\"takeProfitNetPct\":0.005,\"stopLossPct\":0.03,\"timeExit\":\"T+1_CLOSE\"}", "DONE", "it");
        jdbc.update("INSERT INTO quant_daily_exit_item(run_id,code,name,held_qty,available_qty,cost_basis,avg_cost,take_profit_price,stop_loss_price,outcome,trigger_reason,trigger_high,trigger_low,sim_fill_time,sim_fill_price,sim_fill_qty,sim_remaining_qty,sim_net_return,fill_phase,fill_time_precision,detail_json) " +
                        "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                runId, code, "羚锐制药", 100, 100, 1000.00, 10.000000, 10.0601, 9.7100,
                "DAILY_TAKE_PROFIT", "INTRADAY_TAKE_PROFIT", 10.50, 9.90, "15:00:00", 10.50, 100, 0, 0.044,
                "INTRADAY", "DAY_APPROXIMATE", "{\"detail\":\"integration fixture\"}");

        Map<String,Object> body = new LinkedHashMap<>();
        body.put("runId", runId); body.put("confirm", "EXECUTE_DAILY_BACKFILL");
        body.put("reason", "PHASE3-17 daily exit integration fixture - reversible transaction");
        Map<String,Object> out = service.execute(body, "it");
        assertEquals("BOOKED", out.get("status"), s(out));
        assertEquals(1, ((Number)out.get("booked")).intValue());
        String orderId = jdbc.queryForObject("SELECT order_id FROM quant_daily_exit_execution WHERE run_id=?", String.class, runId);
        String fillId = jdbc.queryForObject("SELECT fill_id FROM quant_daily_exit_execution WHERE run_id=?", String.class, runId);
        assertEquals("DAILY_BF", jdbc.queryForObject("SELECT execution_policy FROM trade_order WHERE order_id=?", String.class, orderId));
        assertEquals("DAILY_EXIT", jdbc.queryForObject("SELECT strategy FROM trade_order WHERE order_id=?", String.class, orderId));
        assertEquals("LIMIT", jdbc.queryForObject("SELECT order_type FROM trade_order WHERE order_id=?", String.class, orderId));
        assertEquals(100, jdbc.queryForObject("SELECT qty FROM trade_fill WHERE fill_id=?", Integer.class, fillId));
        assertEquals(0, jdbc.queryForObject("SELECT qty_available FROM trade_position WHERE account_id=? AND code=?", Integer.class, account, code));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM trade_event_outbox WHERE event_type='ORDER_FILLED' AND JSON_UNQUOTE(JSON_EXTRACT(payload,'$.data.fillId'))=?", Integer.class, fillId));
        assertEquals("DAY_APPROXIMATE", jdbc.queryForObject("SELECT fill_time_precision FROM quant_daily_exit_execution WHERE run_id=?", String.class, runId));
        assertTrue(jdbc.queryForObject("SELECT warnings_json FROM quant_daily_exit_execution WHERE run_id=?", String.class, runId).contains("DAY_APPROXIMATE"));
        assertTrue(jdbc.queryForObject("SELECT cash_total FROM trade_account WHERE account_id=?", java.math.BigDecimal.class, account).doubleValue() > 100000.0);

        int ordersAfterFirst = jdbc.queryForObject("SELECT COUNT(*) FROM trade_order WHERE account_id=?", Integer.class, account);
        Map<String,Object> again = service.execute(body, "it");
        assertEquals("ALREADY_BOOKED", again.get("status"));
        assertEquals(0, ((Number)again.get("booked")).intValue());
        assertEquals(ordersAfterFirst, jdbc.queryForObject("SELECT COUNT(*) FROM trade_order WHERE account_id=?", Integer.class, account));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM trade_fill WHERE account_id=?", Integer.class, account));
    }
}
