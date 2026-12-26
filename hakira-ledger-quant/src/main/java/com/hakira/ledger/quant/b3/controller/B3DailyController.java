package com.hakira.ledger.quant.b3.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.b3.service.B3DailyQueryService;
import com.hakira.ledger.quant.security.QuantPermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** PHASE3-05 B3-lite 只读 API（QUANT_VIEW；无任何写/触发）。 */
@Tag(name = "B3 日终规模化底座（只读）", description = "PHASE3-05：B3 账本摘要、全量审计发现、行情日终快照、流批对账 summary/diffs；需 QUANT_VIEW")
@RestController
@RequestMapping("/quant/bigdata/b3")
@RequiredArgsConstructor
public class B3DailyController {
    private final B3DailyQueryService service;

    private static void requireView(String roles) { QuantPermission.require(roles, "QUANT_VIEW"); }

    @Operation(summary = "B3 三阶段账本/摘要概览", description = "tradeDate 必填；返回 stages/audit/marketDaily/reconcile；QUANT_VIEW")
    @GetMapping("/overview")
    public Result<Map<String, Object>> overview(
            @RequestParam(value = "tradeDate", required = false) String tradeDate,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(service.overview(tradeDate));
    }

    @Operation(summary = "全量审计 findings", description = "tradeDate 必填；默认最新 AUDIT_FULL attempt；ruleCode/deliveryClass 可选；limit 1-100 默认 20；裸 subjectId")
    @GetMapping("/audit/findings")
    public Result<Map<String, Object>> findings(
            @RequestParam(value = "tradeDate", required = false) String tradeDate,
            @RequestParam(value = "attemptId", required = false) String attemptId,
            @RequestParam(value = "ruleCode", required = false) String ruleCode,
            @RequestParam(value = "deliveryClass", required = false) String deliveryClass,
            @RequestParam(value = "limit", required = false) String limit,
            @RequestParam(value = "offset", required = false) String offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(service.findings(tradeDate, attemptId, ruleCode, deliveryClass, limit, offset));
    }

    @Operation(summary = "MARKET_QUOTE_DAILY 快照详情", description = "仅 MARKET_QUOTE_DAILY；items 含 quoteMissing；limit 1-500 默认 100")
    @GetMapping("/market-daily/{snapshotId}")
    public Result<Map<String, Object>> marketDaily(
            @PathVariable("snapshotId") String snapshotId,
            @RequestParam(value = "limit", required = false) String limit,
            @RequestParam(value = "offset", required = false) String offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(service.marketDaily(snapshotId, limit, offset));
    }

    @Operation(summary = "流批对账 summary", description = "tradeDate 必填；默认最新 RECONCILE_STREAM_BATCH attempt；无 attempt 200 NOT_RUN")
    @GetMapping("/reconcile/summary")
    public Result<Map<String, Object>> reconcileSummary(
            @RequestParam(value = "tradeDate", required = false) String tradeDate,
            @RequestParam(value = "attemptId", required = false) String attemptId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(service.reconcileSummary(tradeDate, attemptId));
    }

    @Operation(summary = "流批对账 diff 列表", description = "tradeDate 必填；ruleCode/explained 可选；limit 1-100 默认 20")
    @GetMapping("/reconcile/diffs")
    public Result<Map<String, Object>> reconcileDiffs(
            @RequestParam(value = "tradeDate", required = false) String tradeDate,
            @RequestParam(value = "attemptId", required = false) String attemptId,
            @RequestParam(value = "ruleCode", required = false) String ruleCode,
            @RequestParam(value = "explained", required = false) String explained,
            @RequestParam(value = "limit", required = false) String limit,
            @RequestParam(value = "offset", required = false) String offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(service.reconcileDiffs(tradeDate, attemptId, ruleCode, explained, limit, offset));
    }
}
