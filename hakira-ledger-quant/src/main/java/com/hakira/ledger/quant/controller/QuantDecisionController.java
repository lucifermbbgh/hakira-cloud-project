package com.hakira.ledger.quant.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.decision.DecisionSupport;
import com.hakira.ledger.quant.dto.DecisionCancelRequest;
import com.hakira.ledger.quant.dto.DecisionMemoRequest;
import com.hakira.ledger.quant.dto.DecisionReviewAuditRequest;
import com.hakira.ledger.quant.dto.QuantDecisionCreateRequest;
import com.hakira.ledger.quant.dto.QuantDecisionManualCreateRequest;
import com.hakira.ledger.quant.dto.QuantDecisionReviewRequest;
import com.hakira.ledger.quant.security.QuantPermission;
import com.hakira.ledger.quant.service.QuantDecisionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** PHASE2-19 → PHASE3-06 A2 量化决策：RULE/MANUAL、说明书、precheck、review、复盘审核、360、attention。 */
@Tag(name = "量化决策与复盘", description = "PHASE3-06 A2：决策闭环 2.0（显式 decisionId 绑定、memo/快照、precheck、review、review-audits、360、attention）")
@RestController
@RequestMapping("/quant/decisions")
@RequiredArgsConstructor
public class QuantDecisionController {

    private final QuantDecisionService decisionService;

    @Operation(summary = "从 rule run 生成决策卡（DRAFT，RULE）", description = "需 QUANT_MANAGE + X-User-Name；非回溯要求 run.tradeDate==today，历史 run 必须 backfill=true+backfillReason；同事务写 snapshot")
    @PostMapping
    public Result<Map<String, Object>> create(@RequestBody QuantDecisionCreateRequest request,
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(decisionService.create(request, DecisionSupport.requireOperator(operator)));
    }

    @Operation(summary = "手工决策创建（DRAFT，MANUAL）", description = "需 QUANT_MANAGE + X-User-Name；non-backfill 的 decisionDate 必须 today；可带 memo/sourceRefs；生成 snapshot")
    @PostMapping("/manual")
    public Result<Map<String, Object>> manualCreate(@RequestBody QuantDecisionManualCreateRequest request,
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(decisionService.manualCreate(request, DecisionSupport.requireOperator(operator)));
    }

    @Operation(summary = "决策列表", description = "accountId/date/status/source 过滤；limit 1-100 默认 20；返回 decision 新字段（source/backfill 等）")
    @GetMapping
    public Result<Object> list(
            @RequestParam(value = "accountId", required = false) String accountId,
            @RequestParam(value = "date", required = false) String date,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "source", required = false) String source,
            @RequestParam(value = "limit", defaultValue = "20") Integer limit,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "size", required = false) Integer size) {
        if (page != null) return Result.returnSuccess(decisionService.page(accountId, date, status, source, page, size));
        return Result.returnSuccess(decisionService.list(accountId, date, status, source, limit));
    }

    @Operation(summary = "决策服务端分页", description = "page>=1,size 1..100；返回 {items,page,size,total,totalPages}")
    @GetMapping("/page")
    public Result<Map<String, Object>> page(
            @RequestParam(value = "accountId", required = false) String accountId,
            @RequestParam(value = "date", required = false) String date,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "source", required = false) String source,
            @RequestParam(value = "page", defaultValue = "1") Integer page,
            @RequestParam(value = "size", defaultValue = "20") Integer size) {
        return Result.returnSuccess(decisionService.page(accountId, date, status, source, page, size));
    }

    @Operation(summary = "决策详情（含 memo / reviewPrecheck / legacy）", description = "返回 {decision, items, review, memo, reviewPrecheck, legacy}")
    @GetMapping("/{decisionId}")
    public Result<Map<String, Object>> detail(@PathVariable("decisionId") String decisionId) {
        return Result.returnSuccess(decisionService.detail(decisionId));
    }

    @Operation(summary = "复盘 precheck（只读；无关联不再 1000）", description = "state/blockers/nextStep/action/canReview/canCancel/formalEligible/counts/warnings/executionWindow")
    @GetMapping("/{decisionId}/review-precheck")
    public Result<Map<String, Object>> precheck(@PathVariable("decisionId") String decisionId) {
        return Result.returnSuccess(decisionService.precheck(decisionId));
    }

    @Operation(summary = "Decision 360（只读聚合）", description = "decisionDoc/memo/snapshot/provenance + execution orders/fills/vouchers/ops/audit + review/reviewAudits/timeline；legacy 只读提示")
    @GetMapping("/{decisionId}/360")
    public Result<Map<String, Object>> decision360(@PathVariable("decisionId") String decisionId) {
        return Result.returnSuccess(decisionService.decision360(decisionId));
    }

    @Operation(summary = "FE-6 今日决策台卡片读模型", description = "四类卡片：待确认/待执行/执行与闭环异常/待复盘；limit 1-100 默认 50")
    @GetMapping("/attention")
    public Result<Map<String, Object>> attention(
            @RequestParam(value = "accountId", required = false) String accountId,
            @RequestParam(value = "limit", defaultValue = "50") Integer limit) {
        return Result.returnSuccess(decisionService.attention(accountId, limit));
    }

    @Operation(summary = "确认决策（DRAFT→CONFIRMED，冻结 memo/snapshot）", description = "需 QUANT_MANAGE + X-User-Name；MANUAL 必须具备最小 memo；确认后资料不可改")
    @PostMapping("/{decisionId}/confirm")
    public Result<Map<String, Object>> confirm(@PathVariable("decisionId") String decisionId,
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(decisionService.confirm(decisionId, DecisionSupport.requireOperator(operator)));
    }

    @Operation(summary = "取消决策", description = "DRAFT 可取消（reason 可空）；CONFIRMED 仅在零关联委托、无 review 且 reason 必填时可取消")
    @PostMapping("/{decisionId}/cancel")
    public Result<Map<String, Object>> cancel(@PathVariable("decisionId") String decisionId,
            @RequestBody(required = false) DecisionCancelRequest request,
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(decisionService.cancel(decisionId, request, DecisionSupport.requireOperator(operator)));
    }

    @Operation(summary = "保存决策说明书（仅 DRAFT，版本追加）", description = "需 QUANT_MANAGE + X-User-Name；事务内锁 decision 行后分配 memo_version；确认后不可写")
    @PutMapping("/{decisionId}/memo")
    public Result<Map<String, Object>> saveMemo(@PathVariable("decisionId") String decisionId,
            @RequestBody DecisionMemoRequest request,
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(decisionService.saveMemo(decisionId, request, DecisionSupport.requireOperator(operator)));
    }

    @Operation(summary = "T+1 预览（不落库）", description = "只读日线，不落库；沿用 PHASE2-19 预览口径")
    @GetMapping("/{decisionId}/preview")
    public Result<Map<String, Object>> preview(@PathVariable("decisionId") String decisionId,
            @RequestParam(value = "tradeDate", required = false) String tradeDate) {
        return Result.returnSuccess(decisionService.preview(decisionId, tradeDate));
    }

    @Operation(summary = "T+1 复盘（按显式 decision_id 取成交，只写一次）", description = "READY 才写；NOT_READY/ALREADY_REVIEWED 返回 resultCode=0 的结构化 outcome（不再 1000）；参数格式错误仍 1000")
    @PostMapping("/{decisionId}/review")
    public Result<Map<String, Object>> review(@PathVariable("decisionId") String decisionId,
            @RequestBody(required = false) QuantDecisionReviewRequest request,
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(decisionService.review(decisionId, request, DecisionSupport.requireOperator(operator)));
    }

    @Operation(summary = "追加复盘审核（append-only）", description = "需 QUANT_MANAGE + X-User-Name；requestId 用不含 auditNo 的 request_hash 幂等；先查 requestId 再分配 auditNo")
    @PostMapping("/{decisionId}/review-audits")
    public Result<Map<String, Object>> reviewAudit(@PathVariable("decisionId") String decisionId,
            @RequestBody DecisionReviewAuditRequest request,
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(decisionService.reviewAudit(decisionId, request, DecisionSupport.requireOperator(operator)));
    }

    @Operation(summary = "累计指标", description = "沿用原字段；decisions/reviewed/winRate/cumulativeNetPnl/...；可按 accountId/from/to")
    @GetMapping("/stats")
    public Result<Map<String, Object>> stats(
            @RequestParam(value = "accountId", required = false) String accountId,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        return Result.returnSuccess(decisionService.stats(accountId, from, to));
    }
}
