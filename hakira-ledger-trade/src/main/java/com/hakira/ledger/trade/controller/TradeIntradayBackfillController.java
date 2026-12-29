package com.hakira.ledger.trade.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.trade.security.TradePermission;
import com.hakira.ledger.trade.service.IntradayBackfillService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Tag(name = "内部回放成交（非正式前瞻）", description = "受控的内部/回补 API：把1分钟盘中退出评估的模拟成交按模拟时间/价格落地为正式trade_order+trade_fill，并通过outbox生成凭证。非正式前瞻，必须显式confirm+reason。")
@RestController
@RequestMapping("/trade/intraday-backfill")
@RequiredArgsConstructor
public class TradeIntradayBackfillController {
    private final IntradayBackfillService service;

    @Operation(summary = "按1分钟模拟结果回放成交（内部回补，非正式前瞻）", description = "body {runId, confirm:'EXECUTE_INTRADAY_BACKFILL', reason:'...'}；只处理 SIMULATED_FILLED_TAKE_PROFIT / SIMULATED_FILLED_STOP_LOSS / SIMULATED_TIME_EXIT / SIMULATED_PARTIAL_VOLUME_CAP；未成交不落单")
    @PostMapping("/execute")
    public Result<Map<String,Object>> execute(@RequestBody Map<String,Object> body,
            @RequestHeader(value="X-User-Name", required=false) String operator,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        TradePermission.require(roles, "TRADE_ORDER");
        return Result.returnSuccess(service.execute(body, operator == null ? "system" : operator));
    }

    @Operation(summary = "查询 1分钟回放成交落地记录")
    @GetMapping("/executions")
    public Result<List<Map<String,Object>>> executions(@RequestParam("runId") String runId) {
        return Result.returnSuccess(service.executions(runId));
    }
}
