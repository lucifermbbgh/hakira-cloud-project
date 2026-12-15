package com.hakira.ledger.trade.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.trade.dto.portfolio.RiskAlertView;
import com.hakira.ledger.trade.dto.portfolio.RiskCheckRequest;
import com.hakira.ledger.trade.dto.portfolio.RiskCheckResponse;
import com.hakira.ledger.trade.dto.portfolio.RiskEvaluation;
import com.hakira.ledger.trade.dto.portfolio.RiskScanResult;
import com.hakira.ledger.trade.service.PortfolioRiskService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * PHASE2-06 风控接口
 */
@Tag(name = "风控", description = "PHASE2-06 风控：组合限额/止损/止盈评估、委托前试算、告警扫描与确认")
@RestController
@RequestMapping("/trade")
@RequiredArgsConstructor
public class PortfolioRiskController {

    private final PortfolioRiskService portfolioRiskService;

    @Operation(summary = "组合风控评估",
            description = "按最新行情评估组合：单标的权重、总仓位与各持仓止损/止盈（口径同组合详情）；返回违规项与 OK/WARN 结论。只读，不落库（要落告警用 /trade/risk/scan）。")
    @GetMapping("/portfolio/{portfolioId}/risk")
    public Result<RiskEvaluation> risk(
            @Parameter(description = "组合 ID", example = "PF-001")
            @PathVariable("portfolioId") String portfolioId) {
        return Result.returnSuccess(portfolioRiskService.risk(portfolioId));
    }

    @Operation(summary = "委托前风控试算",
            description = "提交一笔拟委托（code/side/qty/price；price 省略取最新收盘价）试算：单笔金额上限、买入后单标的权重/总仓位、可用现金、"
                    + "卖出 T+1 可卖数量、最小交易单位。不落库。allowed=false 时 violations 给出原因（规则类型见 Violation）。")
    @PostMapping("/portfolio/{portfolioId}/risk/check")
    public Result<RiskCheckResponse> check(
            @Parameter(description = "组合 ID", example = "PF-001")
            @PathVariable("portfolioId") String portfolioId,
            @RequestBody(description = "拟委托：code、side（BUY/SELL）、qty、price（可空）")
            @org.springframework.web.bind.annotation.RequestBody RiskCheckRequest request) {
        return Result.returnSuccess(portfolioRiskService.check(portfolioId, request));
    }

    @Operation(summary = "风控扫描并生成告警",
            description = "扫描指定组合（不传 portfolioId 则全部组合）：评估限额/止损/止盈并写入 risk_alert；"
                    + "同一组合+标的+规则已有 OPEN 告警时不重复创建；返回 scanned/created 与新创建的告警。")
    @PostMapping("/risk/scan")
    public Result<RiskScanResult> scan(
            @Parameter(description = "组合 ID；省略则扫描全部组合", example = "PF-001")
            @RequestParam(value = "portfolioId", required = false) String portfolioId) {
        return Result.returnSuccess(portfolioRiskService.scan(portfolioId));
    }

    @Operation(summary = "告警列表",
            description = "按组合/状态/规则类型过滤，按创建时间倒序，最多 200 条（默认 50）。规则类型：STOP_LOSS / TAKE_PROFIT / MAX_SINGLE_WEIGHT / MAX_TOTAL_POSITION。")
    @GetMapping("/risk/alerts")
    public Result<List<RiskAlertView>> alerts(
            @Parameter(description = "组合 ID（省略查全部）", example = "PF-001")
            @RequestParam(value = "portfolioId", required = false) String portfolioId,
            @Parameter(description = "状态：OPEN=待处置 / ACKED=已确认；省略查全部", example = "OPEN")
            @RequestParam(value = "status", required = false) String status,
            @Parameter(description = "规则类型，如 STOP_LOSS", example = "STOP_LOSS")
            @RequestParam(value = "ruleType", required = false) String ruleType,
            @Parameter(description = "最多返回条数（1-200）", example = "50")
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return Result.returnSuccess(portfolioRiskService.alerts(portfolioId, status, ruleType, limit));
    }

    @Operation(summary = "确认告警",
            description = "把 OPEN 告警置为 ACKED，记录确认时间与操作人（请求头 X-User-Name，缺省 system）。告警不存在或已处理返回 1000。")
    @PostMapping("/risk/alerts/{alertId}/ack")
    public Result<RiskAlertView> ack(
            @Parameter(description = "告警 ID", example = "RA-20261216000123456789")
            @PathVariable("alertId") String alertId,
            @Parameter(description = "操作人（由网关注入 X-User-Name，直连可省略）")
            @RequestHeader(value = "X-User-Name", required = false) String operator) {
        return Result.returnSuccess(portfolioRiskService.ack(alertId, operator));
    }
}
