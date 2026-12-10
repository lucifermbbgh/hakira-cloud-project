package com.hakira.ledger.task.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PHASE-03 批处理对账：真实 SQL 规则 + 结果落库。
 */
@Service
@Slf4j
public class ReconciliationService {

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter RUN_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final JdbcTemplate businessJdbcTemplate;

    public ReconciliationService(@Qualifier("businessJdbcTemplate") JdbcTemplate businessJdbcTemplate) {
        this.businessJdbcTemplate = businessJdbcTemplate;
    }

    private static class Rule {
        final String code;
        final String name;
        final String sql;

        Rule(String code, String name, String sql) {
            this.code = code;
            this.name = name;
            this.sql = sql;
        }
    }

    private List<Rule> rules() {
        List<Rule> rules = new ArrayList<>();
        rules.add(new Rule("R01", "凭证借贷不平",
                "SELECT entry_id, voucher_no, total_debit, total_credit FROM journal_entry " +
                "WHERE ABS(total_debit - total_credit) > 0.005"));
        rules.add(new Rule("R02", "凭证头行金额不一致",
                "SELECT e.entry_id, e.voucher_no, e.total_debit, e.total_credit, " +
                "COALESCE(SUM(l.debit_amount), 0) AS line_debit, " +
                "COALESCE(SUM(l.credit_amount), 0) AS line_credit " +
                "FROM journal_entry e LEFT JOIN journal_entry_line l " +
                "ON l.entry_id = e.entry_id AND l.entry_date = e.entry_date " +
                "GROUP BY e.entry_id, e.voucher_no, e.total_debit, e.total_credit " +
                "HAVING ABS(e.total_debit - line_debit) > 0.005 OR ABS(e.total_credit - line_credit) > 0.005"));
        rules.add(new Rule("R03", "已结账期余额勾稽",
                "SELECT period, subject_code, opening_debit, opening_credit, period_debit, " +
                "period_credit, closing_debit, closing_credit FROM account_balance " +
                "WHERE ABS((opening_debit - opening_credit + period_debit - period_credit) " +
                "- (closing_debit - closing_credit)) > 0.005"));
        rules.add(new Rule("R04", "库存流水关联凭证缺失",
                "SELECT movement_id, item_code, related_voucher_no FROM stock_movement " +
                "WHERE related_voucher_no IS NOT NULL AND related_voucher_no <> '' " +
                "AND related_voucher_no NOT IN (SELECT voucher_no FROM journal_entry)"));
        return rules;
    }

    public Map<String, Object> run() {
        String runId = "RECON-" + LocalDateTime.now().format(RUN_FORMATTER);
        LocalDateTime start = LocalDateTime.now();
        businessJdbcTemplate.update(
                "INSERT INTO reconciliation_run(run_id, start_time, rule_count, hit_count, status) " +
                "VALUES(?, ?, 0, 0, 'RUNNING')", runId, start);

        List<Rule> rules = rules();
        int hitCount = 0;
        for (Rule rule : rules) {
            List<Map<String, Object>> rows;
            String status;
            String detail;
            try {
                rows = businessJdbcTemplate.queryForList(rule.sql);
                status = rows.isEmpty() ? "PASS" : "FAIL";
                detail = rows.isEmpty() ? "无异常" : truncate(rows.toString(), 900);
            } catch (Exception e) {
                rows = List.of();
                status = "FAIL";
                detail = "执行异常: " + e.getMessage();
            }
            int hits = rows.size();
            hitCount += hits;
            businessJdbcTemplate.update(
                    "INSERT INTO reconciliation_result(run_id, rule_code, rule_name, status, hit_count, detail) " +
                    "VALUES(?, ?, ?, ?, ?, ?)",
                    runId, rule.code, rule.name, status, hits, detail);
        }

        businessJdbcTemplate.update(
                "UPDATE reconciliation_run SET end_time = ?, rule_count = ?, hit_count = ?, status = 'DONE' " +
                "WHERE run_id = ?", LocalDateTime.now(), rules.size(), hitCount, runId);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("runId", runId);
        result.put("ruleCount", rules.size());
        result.put("hitCount", hitCount);
        result.put("status", "DONE");
        result.put("startTime", start.format(TIME_FORMATTER));
        log.info("对账完成: runId={}, 规则={}, 命中={}", runId, rules.size(), hitCount);
        return result;
    }

    public List<Map<String, Object>> results(String runId) {
        String target = runId;
        if (target == null || target.isBlank()) {
            List<Map<String, Object>> latest = businessJdbcTemplate.queryForList(
                    "SELECT run_id AS runId FROM reconciliation_run ORDER BY start_time DESC LIMIT 1");
            target = latest.isEmpty() ? null : String.valueOf(latest.get(0).get("runId"));
        }
        if (target == null) {
            return List.of();
        }
        return businessJdbcTemplate.queryForList(
                "SELECT rule_code AS ruleCode, rule_name AS ruleName, status, hit_count AS hitCount, " +
                "detail, created_at AS createdAt FROM reconciliation_result " +
                "WHERE run_id = ? ORDER BY id", target);
    }

    public List<Map<String, Object>> runs() {
        return businessJdbcTemplate.queryForList(
                "SELECT run_id AS runId, start_time AS startTime, end_time AS endTime, " +
                "rule_count AS ruleCount, hit_count AS hitCount, status " +
                "FROM reconciliation_run ORDER BY start_time DESC LIMIT 20");
    }

    private String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
