package com.hakira.ledger.entry.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.api.audit.IAuditService;
import com.hakira.ledger.api.dto.audit.AuditLogResponse;
import com.hakira.ledger.api.dto.audit.AuditTraceResponse;
import com.hakira.ledger.entry.service.AuditRuleService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 审计控制器：操作留痕 + 追溯 + 规则引擎（PHASE-19）
 *
 * @author hakiraKafka
 */
@RestController
@RequestMapping("/audit")
@Slf4j
@RequiredArgsConstructor
public class AuditController {

    private final IAuditService auditService;
    private final AuditRuleService auditRuleService;

    @GetMapping("/logs/page")
    public Result<com.hakira.common.pojo.common.PageResult<AuditLogResponse>> logsPage(
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "20") int size) {
        return Result.returnSuccess(auditService.page(page, size));
    }

    @GetMapping("/logs")
    public Result<List<AuditLogResponse>> logs(@RequestParam(value = "limit", defaultValue = "50") int limit) {
        return Result.returnSuccess(auditService.listLogs(limit));
    }

    @GetMapping("/trace/{entryId}")
    public Result<AuditTraceResponse> trace(@PathVariable("entryId") String entryId) {
        return Result.returnSuccess(auditService.trace(entryId));
    }

    // ==================== PHASE-19：审计规则引擎 ====================

    /** 手动触发一次全量规则 */
    @PostMapping("/run")
    public Result<Map<String, Object>> run(@RequestHeader(value = "X-User-Name", required = false) String operator) {
        return Result.returnSuccess(auditRuleService.runAll(operator == null ? "system" : operator));
    }

    /** 规则命中结果 */
    @GetMapping("/findings")
    public Result<List<Map<String, Object>>> findings(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "limit", defaultValue = "100") int limit) {
        return Result.returnSuccess(auditRuleService.findings(status, limit));
    }

    /** 处置命中结果：OPEN → ACK / FALSE_POSITIVE / RESOLVED */
    @PostMapping("/findings/{findingId}/ack")
    public Result<Integer> ack(@PathVariable("findingId") String findingId,
                               @RequestParam(value = "status", defaultValue = "RESOLVED") String status,
                               @RequestParam(value = "note", required = false) String note,
                               @RequestHeader(value = "X-User-Name", required = false) String operator) {
        return Result.returnSuccess(auditRuleService.ack(findingId, status,
                operator == null ? "system" : operator, note));
    }

    /** 审计统计（看板） */
    @GetMapping("/stats")
    public Result<Map<String, Object>> stats() {
        return Result.returnSuccess(auditRuleService.stats());
    }

    /** 跑批历史 */
    @GetMapping("/runs")
    public Result<List<Map<String, Object>>> runs(
            @RequestParam(value = "limit", defaultValue = "20") int limit) {
        return Result.returnSuccess(auditRuleService.runs(limit));
    }

    /** 规则目录 */
    @GetMapping("/rules")
    public Result<List<Map<String, Object>>> rules() {
        return Result.returnSuccess(auditRuleService.rules());
    }
}
