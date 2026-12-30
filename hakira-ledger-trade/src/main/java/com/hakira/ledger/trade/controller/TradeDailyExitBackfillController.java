package com.hakira.ledger.trade.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.trade.security.TradePermission;
import com.hakira.ledger.trade.service.DailyExitBackfillService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Tag(name = "PHASE3-17 日线退出回放成交（非正式前瞻）", description = "受控的内部/回补 API：把日线退出评估的模拟成交按日线价量落地为正式trade_order+trade_fill，并通过outbox生成凭证。必须显式confirm+reason。")
@RestController
@RequestMapping("/trade/daily-exit-backfill")
@RequiredArgsConstructor
public class TradeDailyExitBackfillController {
    private final DailyExitBackfillService service;

    @Operation(summary = "按PHASE3-17日线模拟结果回放成交（内部回补）",
            description = "body {runId, confirm:'EXECUTE_DAILY_BACKFILL', reason:'...'}；只处理可回放的DAILY_*成交/收盘退出；未成交/跌停/量不足不落单；日级别价格；非正式前瞻")
    @PostMapping("/execute")
    public Result<Map<String,Object>> execute(@RequestBody Map<String,Object> body,
            @RequestHeader(value="X-User-Name", required=false) String operator,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        TradePermission.require(roles, "TRADE_ORDER");
        return Result.returnSuccess(service.execute(body, operator == null ? "system" : operator));
    }

    @Operation(summary = "查询PHASE3-17日线回放成交落地记录")
    @GetMapping("/executions")
    public Result<List<Map<String,Object>>> executions(@RequestParam("runId") String runId) {
        return Result.returnSuccess(service.executions(runId));
    }
}
