package com.hakira.ledger.quant.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.dto.QuantRuleRequest;
import com.hakira.ledger.quant.security.QuantPermission;
import com.hakira.ledger.quant.service.QuantMetricService;
import com.hakira.ledger.quant.service.QuantRuleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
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

/** PHASE2-18 量化研究域 API：申万2021行业/指标字典/指标快照/触发式与评分式规则/运行结果。 */
@Tag(name = "量化研究域", description = "PHASE2-18 独立领域模块：行业分类、指标、规则（TRIGGER/SCORE）配置、运行与评分结果")
@RestController
@RequestMapping("/quant")
@RequiredArgsConstructor
public class QuantController {

    private final QuantMetricService metricService;
    private final QuantRuleService ruleService;

    @Operation(summary = "申万2021 行业节点", description = "医药生物 L1（SW21-MED）+ 6 个二级（CHEM/TCM/BIO/DEVICE/SERVICE/COMMERCE），含成员数")
    @GetMapping("/industries")
    public Result<List<Map<String, Object>>> industries() { return Result.returnSuccess(metricService.industries()); }

    @Operation(summary = "行业成员（as-of 最新快照）", description = "不传 industryCode = 全部医药；传 SW21-MED = 全部二级；传某二级 code = 该二级")
    @GetMapping("/industry/members")
    public Result<List<Map<String, Object>>> members(
            @Parameter(description = "行业 code（L1 或 L2）", example = "SW21-MED")
            @RequestParam(value = "industryCode", required = false) String industryCode) {
        return Result.returnSuccess(metricService.members(industryCode));
    }

    @Operation(summary = "指标字典", description = "9 个 v0.1 指标 + 5 个 PHASE3-17 HFQ 指标（后复权指标集，独立指标码）")
    @GetMapping("/metrics")
    public Result<List<Map<String, Object>>> metrics() { return Result.returnSuccess(metricService.listMetrics()); }

    @Operation(summary = "计算指标快照", description = "对该行业当日全部成员计算 9 个指标并 upsert quant_metric_value；需 QUANT_MANAGE；幂等")
    @PostMapping("/metrics/compute")
    public Result<Map<String, Object>> compute(
            @RequestParam(value = "tradeDate", required = false) String tradeDate,
            @RequestParam(value = "industryCode", defaultValue = "SW21-MED") String industryCode,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(metricService.compute(tradeDate, industryCode));
    }

    @Operation(summary = "计算 HFQ 指标快照（PHASE3-17）", description = "仅写 5 个 *_HFQ 指标码（后复权四价 × factor）；不重算/修改旧指标；需 QUANT_MANAGE；幂等")
    @PostMapping("/metrics/compute-hfq")
    public Result<Map<String, Object>> computeHfq(
            @RequestParam(value = "tradeDate", required = false) String tradeDate,
            @RequestParam(value = "industryCode", defaultValue = "SW21-MED") String industryCode,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(metricService.computeHfq(tradeDate, industryCode));
    }

    @Operation(summary = "单只股票的指标快照", description = "GET /quant/metrics/values?tradeDate=&code=600276")
    @GetMapping("/metrics/values")
    public Result<List<Map<String, Object>>> values(
            @RequestParam(value = "tradeDate", required = false) String tradeDate,
            @RequestParam("code") String code) {
        return Result.returnSuccess(metricService.values(tradeDate, code));
    }

    @Operation(summary = "指标时间序列（累计可选）", description = "GET /quant/metrics/series?metricCode=RSI14&code=600566&from=2026-11-01&to=2026-11-30&cumulative=false；返回逐日值和可选累计和")
    @GetMapping("/metrics/series")
    public Result<List<Map<String, Object>>> metricSeries(
            @RequestParam("metricCode") String metricCode,
            @RequestParam("code") String code,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "cumulative", defaultValue = "false") boolean cumulative) {
        return Result.returnSuccess(metricService.series(metricCode, code, from, to, cumulative));
    }

    @Operation(summary = "量化规则列表（含 items）", description = "TRIGGER / SCORE 两种；示例规则 QR-MED-TRIGGER-V1、QR-MED-SCORE-V1")
    @GetMapping("/rules")
    public Result<List<Map<String, Object>>> rules() { return Result.returnSuccess(ruleService.list()); }

    @Operation(summary = "量化规则详情（含 items）")
    @GetMapping("/rules/{ruleId}")
    public Result<Map<String, Object>> rule(@PathVariable("ruleId") String ruleId) { return Result.returnSuccess(ruleService.detail(ruleId)); }

    @Operation(summary = "新建量化规则", description = "TRIGGER items 用 operator/threshold1/threshold2；SCORE items 用 weight + topN；需 QUANT_MANAGE")
    @PostMapping("/rules")
    public Result<Map<String, Object>> create(@RequestBody QuantRuleRequest request,
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(ruleService.create(request, operator));
    }

    @Operation(summary = "更新量化规则（version+1，保留旧 run）", description = "整体替换 items；需 QUANT_MANAGE")
    @PutMapping("/rules/{ruleId}")
    public Result<Map<String, Object>> update(@PathVariable("ruleId") String ruleId, @RequestBody QuantRuleRequest request,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(ruleService.update(ruleId, request));
    }

    @Operation(summary = "运行量化规则", description = "按 tradeDate（默认最新日线）对行业成员算指标并输出逐股结果；TRIGGER 给命中，SCORE 给 0-100 分/排名/TopN(triggered=1)；需 QUANT_MANAGE")
    @PostMapping("/rules/{ruleId}/run")
    public Result<Map<String, Object>> run(@PathVariable("ruleId") String ruleId,
            @RequestParam(value = "tradeDate", required = false) String tradeDate,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(ruleService.run(ruleId, tradeDate));
    }

    @Operation(summary = "规则运行历史", description = "按 created_at 倒序，limit 1-100 默认 20")
    @GetMapping("/rules/{ruleId}/runs")
    public Result<List<Map<String, Object>>> runs(@PathVariable("ruleId") String ruleId,
            @RequestParam(value = "limit", defaultValue = "20") Integer limit) {
        return Result.returnSuccess(ruleService.listRuns(ruleId, limit));
    }

    @Operation(summary = "运行结果详情（run + results）", description = "results 带 rankNo / score / triggered / detail（逐项指标值与 pass 或 percentile）")
    @GetMapping("/runs/{runId}")
    public Result<Map<String, Object>> runDetail(@PathVariable("runId") String runId) { return Result.returnSuccess(ruleService.getRun(runId)); }
}
