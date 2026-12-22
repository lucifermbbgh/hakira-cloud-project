package com.hakira.ledger.trade.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.trade.dto.strategy.StrategyRunPublishRequest;
import com.hakira.ledger.trade.service.StrategyRunService;
import com.hakira.ledger.trade.security.TradePermission;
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

/** PHASE2-13 策略运行结果查询接口（只读为主；run 由 publish_strategy.py 导入）。 */
@Tag(name = "策略运行结果", description = "PHASE2-13 策略运行结果：发布（回测/模拟盘）→ 列表 / 详情 / 净值 / 成交 / 决策")
@RestController
@RequestMapping("/trade/strategy")
@RequiredArgsConstructor
public class StrategyRunController {

    private final StrategyRunService strategyRunService;

    @Operation(summary = "发布策略运行结果（PHASE2-13）", description = "upsert 一条策略运行（runId 相同则覆盖）：summary 汇总 + equity/fills/decisions/latestSignal；由 publish_strategy.py 调用。")
    @PostMapping("/runs")
    public Result<Map<String, Object>> publish(@RequestBody StrategyRunPublishRequest request,
            @Parameter(description = "权限码（网关 JWT 注入 X-User-Roles，PHASE2-14）")
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        TradePermission.require(roles, "TRADE_STRATEGY");
        return Result.returnSuccess(strategyRunService.publish(request));
    }

    @Operation(summary = "策略运行列表", description = "按窗口结束日期倒序；可按 strategy / mode（BACKTEST/PAPER）过滤；最多 100 条，默认 20。")
    @GetMapping("/runs")
    public Result<List<Map<String, Object>>> list(
            @Parameter(description = "策略名过滤", example = "etf_momentum")
            @RequestParam(value = "strategy", required = false) String strategy,
            @Parameter(description = "模式过滤：BACKTEST / PAPER", example = "BACKTEST")
            @RequestParam(value = "mode", required = false) String mode,
            @Parameter(description = "最多返回条数（1-100）", example = "20")
            @RequestParam(value = "limit", defaultValue = "20") Integer limit) {
        return Result.returnSuccess(strategyRunService.list(strategy, mode, limit));
    }

    @Operation(summary = "策略运行详情", description = "返回发布体全量：summary / params / equity / fills / decisions / latestSignal + createdAt。")
    @GetMapping("/runs/{runId}")
    public Result<Map<String, Object>> detail(@PathVariable("runId") String runId) {
        return Result.returnSuccess(strategyRunService.detail(runId));
    }

    @Operation(summary = "策略运行净值序列", description = "equity 数组（date/equity/cash/strategyNav/benchmarkNav/benchmarkClose/exposure）")
    @GetMapping("/runs/{runId}/equity")
    public Result<List<Map<String, Object>>> equity(@PathVariable("runId") String runId) {
        return Result.returnSuccess(strategyRunService.part(runId, "equity"));
    }

    @Operation(summary = "策略运行成交明细", description = "fills 数组（fillId/tradeDate/code/side/price/qty/amount/totalFee 等）")
    @GetMapping("/runs/{runId}/fills")
    public Result<List<Map<String, Object>>> fills(@PathVariable("runId") String runId) {
        return Result.returnSuccess(strategyRunService.part(runId, "fills"));
    }

    @Operation(summary = "策略运行决策明细", description = "decisions 数组（date/event/detail，含 rebalance_signal/buy/sell 等）")
    @GetMapping("/runs/{runId}/decisions")
    public Result<List<Map<String, Object>>> decisions(@PathVariable("runId") String runId) {
        return Result.returnSuccess(strategyRunService.part(runId, "decisions"));
    }
}
