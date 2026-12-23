package com.hakira.ledger.quant.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.dto.QuantDecisionCreateRequest;
import com.hakira.ledger.quant.dto.QuantDecisionReviewRequest;
import com.hakira.ledger.quant.security.QuantPermission;
import com.hakira.ledger.quant.service.QuantDecisionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** PHASE2-19 量化决策记录 → 交易关联 → T+1 复盘。 */
@Tag(name = "量化决策与复盘", description = "PHASE2-19：从 rule run 生成 decision（DRAFT→CONFIRMED→CLOSED/CANCELLED）、T+1 preview、按 trade_order.strategy=decisionId 的 review、累计 stats")
@RestController
@RequestMapping("/quant/decisions")
@RequiredArgsConstructor
public class QuantDecisionController {

    private final QuantDecisionService decisionService;

    @Operation(summary = "从 rule run 生成决策卡（DRAFT）", description = "取 triggered=1 的结果（SCORE 的 TopN 或 TRIGGER 命中）最多 maxItems；均分 95% 预算；自动算 plannedQty/参考价；需 QUANT_MANAGE")
    @PostMapping
    public Result<Map<String, Object>> create(@RequestBody QuantDecisionCreateRequest request,
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(decisionService.create(request, operator));
    }

    @Operation(summary = "决策列表", description = "可按 accountId / date(yyyy-MM-dd) / status 过滤；limit 1-100 默认 20")
    @GetMapping
    public Result<List<Map<String, Object>>> list(
            @RequestParam(value = "accountId", required = false) String accountId,
            @RequestParam(value = "date", required = false) String date,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "limit", defaultValue = "20") Integer limit) {
        return Result.returnSuccess(decisionService.list(accountId, date, status, limit));
    }

    @Operation(summary = "决策详情（买前卡 + items + review）", description = "返回 {decision, items, review(可空)}；review.detail 为逐股明细")
    @GetMapping("/{decisionId}")
    public Result<Map<String, Object>> detail(@PathVariable("decisionId") String decisionId) {
        return Result.returnSuccess(decisionService.detail(decisionId));
    }

    @Operation(summary = "确认决策（DRAFT→CONFIRMED，冻结 items）", description = "需 QUANT_MANAGE；仅 DRAFT 可 confirm")
    @PostMapping("/{decisionId}/confirm")
    public Result<Map<String, Object>> confirm(@PathVariable("decisionId") String decisionId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(decisionService.confirm(decisionId));
    }

    @Operation(summary = "取消决策（DRAFT→CANCELLED）", description = "需 QUANT_MANAGE；仅 DRAFT 可 cancel")
    @PostMapping("/{decisionId}/cancel")
    public Result<Map<String, Object>> cancel(@PathVariable("decisionId") String decisionId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(decisionService.cancel(decisionId));
    }

    @Operation(summary = "T+1 预览（不落库）", description = "对每个 item 算 openGapPct、按开盘/收盘/最高价的假设费后收益、openStop/intradayStop/takeProfit 命中；需已有当日日线")
    @GetMapping("/{decisionId}/preview")
    public Result<Map<String, Object>> preview(@PathVariable("decisionId") String decisionId,
            @RequestParam(value = "tradeDate", required = false) String tradeDate) {
        return Result.returnSuccess(decisionService.preview(decisionId, tradeDate));
    }

    @Operation(summary = "T+1 复盘（按 trade_order.strategy=decisionId 汇总成交）", description = "需 QUANT_MANAGE；要求已完整卖出（BUY/SELL 总股数相等）；写 quant_decision_review，decision→CLOSED；body：{reviewDate?,exitReason?,followUp?,followUpNote?}")
    @PostMapping("/{decisionId}/review")
    public Result<Map<String, Object>> review(@PathVariable("decisionId") String decisionId,
            @RequestBody(required = false) QuantDecisionReviewRequest request,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(decisionService.review(decisionId, request));
    }

    @Operation(summary = "累计指标", description = "decisions/reviewed/winRate/cumulativeNetPnl/cumulativeFees/avgNetReturn/avgExcessReturn/profitFactor/maxDrawdownPct；可按 accountId/from/to")
    @GetMapping("/stats")
    public Result<Map<String, Object>> stats(
            @Parameter(description = "账户过滤") @RequestParam(value = "accountId", required = false) String accountId,
            @Parameter(description = "开始 decision_date") @RequestParam(value = "from", required = false) String from,
            @Parameter(description = "结束 decision_date") @RequestParam(value = "to", required = false) String to) {
        return Result.returnSuccess(decisionService.stats(accountId, from, to));
    }
}
