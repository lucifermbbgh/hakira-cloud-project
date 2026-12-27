package com.hakira.ledger.quant.research.r2.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.research.r2.service.BacktestService;
import com.hakira.ledger.quant.research.r2.service.ExperimentService;
import com.hakira.ledger.quant.research.r2.service.FactorCorrelationService;
import com.hakira.ledger.quant.research.r2.service.FactorPanelService;
import com.hakira.ledger.quant.research.r2.service.FactorValidationService;
import com.hakira.ledger.quant.research.r2.service.ResearchReportService;
import com.hakira.ledger.quant.research.r2.service.StrategyService;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import com.hakira.ledger.quant.security.QuantPermission;
import io.swagger.v3.oas.annotations.Operation;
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

import java.util.Map;

/** PHASE3-08 R2 API：factor-panels / validations / correlations / strategies / backtests / experiments / reports。 */
@Tag(name = "PHASE3-08 因子验证、回测与实验预登记", description = "R2/B3-scale：读 QUANT_VIEW，写 QUANT_MANAGE + X-User-Name")
@RestController
@RequestMapping("/quant/research")
@RequiredArgsConstructor
public class R2Controller {
    private final FactorPanelService panelService;
    private final FactorValidationService validationService;
    private final FactorCorrelationService correlationService;
    private final StrategyService strategyService;
    private final BacktestService backtestService;
    private final ExperimentService experimentService;
    private final ResearchReportService reportService;

    private static void view(String roles) { QuantPermission.require(roles, "QUANT_VIEW"); }
    private static String manage(String roles, String operator) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return ResearchSupport.requireOperator(operator);
    }

    // ================= FactorPanel =================
    @Operation(summary = "请求因子面板（每 metric 一个面板；同输入复用）")
    @PostMapping("/factor-panels")
    public Result<Map<String, Object>> createPanels(@RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-Roles", required = false) String roles,
            @RequestHeader(value = "X-User-Name", required = false) String operator) {
        return Result.returnSuccess(panelService.create(body, manage(roles, operator)));
    }

    @Operation(summary = "因子面板列表")
    @GetMapping("/factor-panels")
    public Result<Map<String, Object>> listPanels(
            @RequestParam(value = "metricCode", required = false) String metricCode,
            @RequestParam(value = "datasetVersionId", required = false) String datasetVersionId,
            @RequestParam(value = "universeSnapshotId", required = false) String universeSnapshotId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "dateFrom", required = false) String dateFrom,
            @RequestParam(value = "dateTo", required = false) String dateTo,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles);
        return Result.returnSuccess(panelService.list(metricCode, datasetVersionId, universeSnapshotId, status, dateFrom, dateTo, limit, offset));
    }

    @Operation(summary = "因子面板详情")
    @GetMapping("/factor-panels/{panelId}")
    public Result<Map<String, Object>> getPanel(@PathVariable("panelId") String panelId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles); return Result.returnSuccess(panelService.get(panelId));
    }

    @Operation(summary = "因子面板值（真实分页）")
    @GetMapping("/factor-panels/{panelId}/values")
    public Result<Map<String, Object>> panelValues(@PathVariable("panelId") String panelId,
            @RequestParam(value = "tradeDate", required = false) String tradeDate,
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "anomalyOnly", required = false) Boolean anomalyOnly,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles);
        return Result.returnSuccess(panelService.values(panelId, tradeDate, code, status, anomalyOnly, limit, offset));
    }

    // ================= FactorValidation =================
    @Operation(summary = "请求因子验证（IC/RankIC/分层/衰减）")
    @PostMapping("/factor-validations")
    public Result<Map<String, Object>> createValidation(@RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-Roles", required = false) String roles,
            @RequestHeader(value = "X-User-Name", required = false) String operator) {
        return Result.returnSuccess(validationService.create(body, manage(roles, operator)));
    }

    @Operation(summary = "因子验证列表")
    @GetMapping("/factor-validations")
    public Result<Map<String, Object>> listValidations(
            @RequestParam(value = "panelId", required = false) String panelId,
            @RequestParam(value = "metricCode", required = false) String metricCode,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "sampleStatus", required = false) String sampleStatus,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles); return Result.returnSuccess(validationService.list(panelId, metricCode, status, sampleStatus, limit, offset));
    }

    @Operation(summary = "因子验证详情")
    @GetMapping("/factor-validations/{validationId}")
    public Result<Map<String, Object>> getValidation(@PathVariable("validationId") String validationId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles); return Result.returnSuccess(validationService.get(validationId));
    }

    @Operation(summary = "因子验证逐日 IC/RankIC")
    @GetMapping("/factor-validations/{validationId}/daily")
    public Result<Map<String, Object>> validationDaily(@PathVariable("validationId") String validationId,
            @RequestParam(value = "horizonDays", required = false) Integer horizonDays,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles); return Result.returnSuccess(validationService.daily(validationId, horizonDays, from, to, limit, offset));
    }

    // ================= FactorCorrelation =================
    @Operation(summary = "请求因子相关性（同日跨股票 Spearman）")
    @PostMapping("/factor-correlations")
    public Result<Map<String, Object>> createCorrelation(@RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-Roles", required = false) String roles,
            @RequestHeader(value = "X-User-Name", required = false) String operator) {
        return Result.returnSuccess(correlationService.create(body, manage(roles, operator)));
    }

    @Operation(summary = "因子相关性列表")
    @GetMapping("/factor-correlations")
    public Result<Map<String, Object>> listCorrelations(
            @RequestParam(value = "panelAId", required = false) String panelAId,
            @RequestParam(value = "panelBId", required = false) String panelBId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles); return Result.returnSuccess(correlationService.list(panelAId, panelBId, status, limit, offset));
    }

    @Operation(summary = "因子相关性详情")
    @GetMapping("/factor-correlations/{correlationId}")
    public Result<Map<String, Object>> getCorrelation(@PathVariable("correlationId") String correlationId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles); return Result.returnSuccess(correlationService.get(correlationId));
    }

    // ================= StrategyVersion =================
    @Operation(summary = "创建不可变策略版本（同 definitionHash 复用）")
    @PostMapping("/strategies")
    public Result<Map<String, Object>> createStrategy(@RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-Roles", required = false) String roles,
            @RequestHeader(value = "X-User-Name", required = false) String operator) {
        return Result.returnSuccess(strategyService.create(body, manage(roles, operator)));
    }

    @Operation(summary = "策略版本列表")
    @GetMapping("/strategies")
    public Result<Map<String, Object>> listStrategies(
            @RequestParam(value = "ruleType", required = false) String ruleType,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles); return Result.returnSuccess(strategyService.list(ruleType, status, limit, offset));
    }

    @Operation(summary = "策略版本详情")
    @GetMapping("/strategies/{strategyVersionId}")
    public Result<Map<String, Object>> getStrategy(@PathVariable("strategyVersionId") String strategyVersionId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles); return Result.returnSuccess(strategyService.get(strategyVersionId));
    }

    // ================= Backtest =================
    @Operation(summary = "创建回测请求（REQUESTED；等待 ops 执行）")
    @PostMapping("/backtests")
    public Result<Map<String, Object>> createBacktest(@RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-Roles", required = false) String roles,
            @RequestHeader(value = "X-User-Name", required = false) String operator) {
        return Result.returnSuccess(backtestService.create(body, manage(roles, operator)));
    }

    @Operation(summary = "回测列表")
    @GetMapping("/backtests")
    public Result<Map<String, Object>> listBacktests(
            @RequestParam(value = "strategyVersionId", required = false) String strategyVersionId,
            @RequestParam(value = "datasetVersionId", required = false) String datasetVersionId,
            @RequestParam(value = "universeSnapshotId", required = false) String universeSnapshotId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "inputChecksum", required = false) String inputChecksum,
            @RequestParam(value = "reproduceOf", required = false) String reproduceOf,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles);
        return Result.returnSuccess(backtestService.list(strategyVersionId, datasetVersionId, universeSnapshotId, status,
                inputChecksum, reproduceOf, limit, offset));
    }

    @Operation(summary = "回测详情（参数/metrics/resultHash）")
    @GetMapping("/backtests/{backtestId}")
    public Result<Map<String, Object>> getBacktest(@PathVariable("backtestId") String backtestId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles); return Result.returnSuccess(backtestService.get(backtestId));
    }

    @Operation(summary = "回测日权益/基准序列")
    @GetMapping("/backtests/{backtestId}/equity")
    public Result<Map<String, Object>> backtestEquity(@PathVariable("backtestId") String backtestId,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles); return Result.returnSuccess(backtestService.equity(backtestId, from, to));
    }

    @Operation(summary = "回测成交/跳过明细")
    @GetMapping("/backtests/{backtestId}/trades")
    public Result<Map<String, Object>> backtestTrades(@PathVariable("backtestId") String backtestId,
            @RequestParam(value = "signalDate", required = false) String signalDate,
            @RequestParam(value = "executionDate", required = false) String executionDate,
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "side", required = false) String side,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles);
        return Result.returnSuccess(backtestService.trades(backtestId, signalDate, executionDate, code, status, side, limit, offset));
    }

    @Operation(summary = "回测逐日持仓")
    @GetMapping("/backtests/{backtestId}/positions")
    public Result<Map<String, Object>> backtestPositions(@PathVariable("backtestId") String backtestId,
            @RequestParam(value = "tradeDate", required = false) String tradeDate,
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles); return Result.returnSuccess(backtestService.positions(backtestId, tradeDate, code, limit, offset));
    }

    // ================= Experiment =================
    @Operation(summary = "实验预登记（直接 REGISTERED，不可变）")
    @PostMapping("/experiments")
    public Result<Map<String, Object>> createExperiment(@RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-Roles", required = false) String roles,
            @RequestHeader(value = "X-User-Name", required = false) String operator) {
        return Result.returnSuccess(experimentService.create(body, manage(roles, operator)));
    }

    @Operation(summary = "实验列表")
    @GetMapping("/experiments")
    public Result<Map<String, Object>> listExperiments(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "strategyVersionId", required = false) String strategyVersionId,
            @RequestParam(value = "datasetVersionId", required = false) String datasetVersionId,
            @RequestParam(value = "primaryMetric", required = false) String primaryMetric,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles);
        return Result.returnSuccess(experimentService.list(status, strategyVersionId, datasetVersionId, primaryMetric, limit, offset));
    }

    @Operation(summary = "实验详情")
    @GetMapping("/experiments/{experimentId}")
    public Result<Map<String, Object>> getExperiment(@PathVariable("experimentId") String experimentId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles); return Result.returnSuccess(experimentService.get(experimentId));
    }

    @Operation(summary = "实验关联决策（只读）")
    @GetMapping("/experiments/{experimentId}/decisions")
    public Result<Map<String, Object>> experimentDecisions(@PathVariable("experimentId") String experimentId,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles); return Result.returnSuccess(experimentService.decisions(experimentId, limit, offset));
    }

    @Operation(summary = "以旧实验创建新版本（同 group，versionNo=MAX+1）")
    @PostMapping("/experiments/{experimentId}/new-version")
    public Result<Map<String, Object>> newExperimentVersion(@PathVariable("experimentId") String experimentId,
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-Roles", required = false) String roles,
            @RequestHeader(value = "X-User-Name", required = false) String operator) {
        return Result.returnSuccess(experimentService.newVersion(experimentId, body, manage(roles, operator)));
    }

    // ================= ResearchReport =================
    @Operation(summary = "生成不可变 Research Report 快照")
    @PostMapping("/reports")
    public Result<Map<String, Object>> createReport(@RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-Roles", required = false) String roles,
            @RequestHeader(value = "X-User-Name", required = false) String operator) {
        return Result.returnSuccess(reportService.create(body, manage(roles, operator)));
    }

    @Operation(summary = "Research Report 列表")
    @GetMapping("/reports")
    public Result<Map<String, Object>> listReports(
            @RequestParam(value = "reportType", required = false) String reportType,
            @RequestParam(value = "refId", required = false) String refId,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles); return Result.returnSuccess(reportService.list(reportType, refId, limit, offset));
    }

    @Operation(summary = "Research Report 详情")
    @GetMapping("/reports/{reportId}")
    public Result<Map<String, Object>> getReport(@PathVariable("reportId") String reportId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles); return Result.returnSuccess(reportService.get(reportId));
    }
}
