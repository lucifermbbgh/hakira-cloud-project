package com.hakira.ledger.quant.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.decision.DecisionSupport;
import com.hakira.ledger.quant.security.QuantPermission;
import com.hakira.ledger.quant.service.QuantDailyExitService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Tag(name = "PHASE3-17 日线退出评估", description = "在09:30 exit decision 基础上，对HOLD项用 RAW 未复权日线 OHLC 评估；信号指标仍为HFQ；纯模拟，不写真实成交；不使用1分钟数据")
@RestController
@RequestMapping("/quant/daily-exit")
@RequiredArgsConstructor
public class QuantDailyExitController {
    private final QuantDailyExitService service;

    @Operation(summary = "评估一个已确认 exit decision 的 HOLD 项（PHASE3-17日线口径）",
            description = "body {exitDecisionId, participationRate?}；要求 exit decision 已 CONFIRMED；仅 SIM-QTEST-01 校正账户；对 action=HOLD 项用 market_daily_bar 的 raw open/high/low/close（HFQ仅用于信号指标）；结果全部为模拟")
    @PostMapping("/evaluate")
    public Result<Map<String,Object>> evaluate(@RequestBody Map<String,Object> body,
            @RequestHeader(value="X-User-Name", required=false) String operator,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(service.evaluate(body, DecisionSupport.requireOperator(operator)));
    }

    @Operation(summary = "日线退出评估列表（PHASE3-17）")
    @GetMapping
    public Result<List<Map<String,Object>>> list(@RequestParam(value="accountId", required=false) String accountId,
            @RequestParam(value="tradeDate", required=false) String tradeDate,
            @RequestParam(value="limit", defaultValue="20") Integer limit) {
        return Result.returnSuccess(service.list(accountId, tradeDate, limit));
    }

    @Operation(summary = "日线退出评估详情（PHASE3-17）")
    @GetMapping("/{runId}")
    public Result<Map<String,Object>> detail(@PathVariable("runId") String runId) {
        return Result.returnSuccess(service.detail(runId));
    }
}
