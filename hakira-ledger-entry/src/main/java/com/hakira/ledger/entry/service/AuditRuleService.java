package com.hakira.ledger.entry.service;

import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.entry.mapper.AuditRuleMapper;
import com.hakira.ledger.entry.rule.AuditRule;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 审计规则引擎：批处理执行 8 条只读 SQL 规则，命中写 audit_finding（幂等）。
 *
 * @author hakiraKafka
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AuditRuleService {

    private final AuditRuleMapper auditRuleMapper;

    /** 全量执行一次；返回本轮统计 */
    public synchronized Map<String, Object> runAll(String operator) {
        String runId = IdGeneratorUtil.getId();
        auditRuleMapper.startRun(runId);
        List<String> enabled = auditRuleMapper.selectEnabledCodes();
        int executed = 0;
        int hits = 0;
        int before = auditRuleMapper.countFindings();
        String error = null;

        for (AuditRule rule : AuditRule.ALL) {
            if (!enabled.contains(rule.code())) {
                continue;
            }
            executed++;
            try {
                List<Map<String, Object>> rows = auditRuleMapper.runRule(rule.sql());
                for (Map<String, Object> row : rows) {
                    String entityId = String.valueOf(row.get("entity_id"));
                    String detail = String.valueOf(row.get("detail"));
                    auditRuleMapper.upsertFinding(IdGeneratorUtil.getId(),
                            rule.code(), rule.name(), rule.severity(), rule.entityType(), entityId, detail);
                    hits++;
                }
            } catch (Exception e) {
                log.error("审计规则执行失败: {}", rule.code(), e);
                error = (error == null ? rule.code() : error + "," + rule.code());
            }
        }

        int newFindings = auditRuleMapper.countFindings() - before;
        auditRuleMapper.finishRun(runId, executed, hits, newFindings,
                error == null ? "DONE" : "PARTIAL", error);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("runId", runId);
        result.put("ruleCount", executed);
        result.put("hitCount", hits);
        result.put("newCount", newFindings);
        result.put("openCount", auditRuleMapper.countOpen());
        result.put("status", error == null ? "DONE" : "PARTIAL");
        result.put("operator", operator);
        log.info("审计跑批完成: runId={}, 规则={}, 命中={}, 新增={}", runId, executed, hits, newFindings);
        return result;
    }

    public List<Map<String, Object>> findings(String status, int limit) {
        return auditRuleMapper.listFindings(status, limit);
    }

    public int ack(String findingId, String status, String operator, String note) {
        return auditRuleMapper.ackFinding(findingId, status, operator, note);
    }

    public List<Map<String, Object>> rules() {
        return auditRuleMapper.listRules();
    }

    /** 最近跑批历史 */
    public List<Map<String, Object>> runs(int limit) {
        return auditRuleMapper.listRuns(Math.min(Math.max(limit, 1), 200));
    }

    /** 审计统计（看板用） */
    public Map<String, Object> stats() {
        List<Map<String, Object>> statusRows = auditRuleMapper.countByStatus();
        int total = 0;
        int open = 0;
        Map<String, Object> statusCounts = new LinkedHashMap<>();
        for (Map<String, Object> row : statusRows) {
            String status = String.valueOf(row.get("status"));
            int cnt = ((Number) row.get("cnt")).intValue();
            statusCounts.put(status, cnt);
            total += cnt;
            if ("OPEN".equals(status)) {
                open = cnt;
            }
        }
        List<Map<String, Object>> trend = auditRuleMapper.findingTrend();
        java.util.Collections.reverse(trend);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("totalFindings", total);
        result.put("openFindings", open);
        result.put("statusCounts", statusCounts);
        result.put("openBySeverity", auditRuleMapper.countOpenBySeverity());
        result.put("openByRule", auditRuleMapper.countOpenByRule());
        result.put("trend", trend);
        result.put("lastRun", auditRuleMapper.lastRun());
        result.put("recentRuns", auditRuleMapper.listRuns(5));
        return result;
    }
}
