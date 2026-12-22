package com.hakira.ledger.trade.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.trade.service.TradeOpsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** PHASE2-14 交易可观测性接口：操作流水与运营概览（只读）。 */
@Tag(name = "交易可观测性", description = "PHASE2-14 交易操作流水（trade_ops_log）与运营概览（订单状态分布/成交/账户/策略运行/风控告警）")
@RestController
@RequestMapping("/trade/ops")
@RequiredArgsConstructor
public class TradeOpsController {

    private final TradeOpsService tradeOpsService;

    @Operation(summary = "交易操作流水", description = "按时间倒序：operator/action/entityType/entityId/detail（ORDER_CREATED/ORDER_CANCELLED/ORDER_AMENDED/ORDER_EXECUTED/ACCOUNT_OPENED/STRATEGY_PUBLISHED 等）；可按 action 过滤，limit 1-200。")
    @GetMapping("/logs")
    public Result<List<Map<String, Object>>> logs(
            @Parameter(description = "动作过滤", example = "ORDER_CREATED")
            @RequestParam(value = "action", required = false) String action,
            @Parameter(description = "最多返回条数（1-200，默认 50）", example = "50")
            @RequestParam(value = "limit", defaultValue = "50") Integer limit) {
        return Result.returnSuccess(tradeOpsService.logs(action, limit));
    }

    @Operation(summary = "交易运营概览", description = "ordersByStatus/orderTotal/fills/lastFillDate/accounts/strategyRuns/openRiskAlerts/generatedAt/recentOps（只读）。")
    @GetMapping("/overview")
    public Result<Map<String, Object>> overview() {
        return Result.returnSuccess(tradeOpsService.overview());
    }
}
