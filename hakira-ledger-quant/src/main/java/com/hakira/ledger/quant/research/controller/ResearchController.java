package com.hakira.ledger.quant.research.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.research.dto.FactorBatchRequest;
import com.hakira.ledger.quant.research.dto.UniverseCreateRequest;
import com.hakira.ledger.quant.research.service.BenchmarkService;
import com.hakira.ledger.quant.research.service.DatasetQueryService;
import com.hakira.ledger.quant.research.service.FactorBatchService;
import com.hakira.ledger.quant.research.service.FactorCatalogService;
import com.hakira.ledger.quant.research.service.IndustryService;
import com.hakira.ledger.quant.research.service.ResearchOverviewService;
import com.hakira.ledger.quant.research.service.UniverseService;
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

/** PHASE3-07 研究数据底座 API：时点行业/多根树、DatasetVersion 读、Universe 冻结、因子目录/批、基准、概览。 */
@Tag(name = "PHASE3-07 研究数据底座", description = "时点行业快照/多根树、DatasetVersion 读、UniverseSnapshot、FactorBatch、基准序列；读 QUANT_VIEW，写 QUANT_MANAGE + X-User-Name")
@RestController
@RequestMapping("/quant/research")
@RequiredArgsConstructor
public class ResearchController {
    private final IndustryService industryService;
    private final DatasetQueryService datasetQueryService;
    private final UniverseService universeService;
    private final FactorCatalogService factorCatalogService;
    private final FactorBatchService factorBatchService;
    private final BenchmarkService benchmarkService;
    private final ResearchOverviewService overviewService;

    private static void requireView(String roles) { QuantPermission.require(roles, "QUANT_VIEW"); }

    @Operation(summary = "研究底座只读概览" )
    @GetMapping("/overview")
    public Result<Map<String, Object>> overview(@RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles); return Result.returnSuccess(overviewService.overview());
    }

    @Operation(summary = "行业快照列表")
    @GetMapping("/industries/snapshots")
    public Result<Map<String, Object>> snapshots(
            @RequestParam(value = "standardCode", required = false) String standardCode,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles); return Result.returnSuccess(industryService.listSnapshots(standardCode, status, limit, offset));
    }

    @Operation(summary = "多标准/多根递归行业树" )
    @GetMapping("/industries/tree")
    public Result<Map<String, Object>> tree(
            @RequestParam(value = "standardCode", required = false) String standardCode,
            @RequestParam(value = "asOf", required = false) String asOf,
            @RequestParam(value = "snapshotId", required = false) String snapshotId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles); return Result.returnSuccess(industryService.tree(standardCode, asOf, snapshotId));
    }

    @Operation(summary = "时点行业成员（asOf 或显式快照）" )
    @GetMapping("/industries/members")
    public Result<Map<String, Object>> members(
            @RequestParam(value = "industryCode", required = false) String industryCode,
            @RequestParam(value = "standardCode", required = false) String standardCode,
            @RequestParam(value = "asOf", required = false) String asOf,
            @RequestParam(value = "snapshotId", required = false) String snapshotId,
            @RequestParam(value = "includeDescendants", required = false) Boolean includeDescendants,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(industryService.members(industryCode, standardCode, asOf, snapshotId, includeDescendants));
    }

    @Operation(summary = "DatasetVersion 列表" )
    @GetMapping("/dataset-versions")
    public Result<Map<String, Object>> datasetVersions(
            @RequestParam(value = "datasetCode", required = false) String datasetCode,
            @RequestParam(value = "asOfDate", required = false) String asOfDate,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(datasetQueryService.list(datasetCode, asOfDate, status, limit, offset));
    }

    @Operation(summary = "DatasetVersion 详情" )
    @GetMapping("/dataset-versions/{id}")
    public Result<Map<String, Object>> datasetVersion(@PathVariable("id") String id,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles); return Result.returnSuccess(datasetQueryService.detail(id));
    }

    @Operation(summary = "DatasetVersion 覆盖" )
    @GetMapping("/dataset-versions/{id}/coverage")
    public Result<Map<String, Object>> datasetCoverage(@PathVariable("id") String id,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles); return Result.returnSuccess(datasetQueryService.coverage(id, from, to));
    }

    @Operation(summary = "Universe 快照列表" )
    @GetMapping("/universe-snapshots")
    public Result<Map<String, Object>> universes(
            @RequestParam(value = "datasetVersionId", required = false) String datasetVersionId,
            @RequestParam(value = "asOfDate", required = false) String asOfDate,
            @RequestParam(value = "industryCode", required = false) String industryCode,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles); return Result.returnSuccess(universeService.list(datasetVersionId, asOfDate, industryCode, limit, offset));
    }

    @Operation(summary = "Universe 快照详情" )
    @GetMapping("/universe-snapshots/{id}")
    public Result<Map<String, Object>> universe(@PathVariable("id") String id,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles); return Result.returnSuccess(universeService.detail(id));
    }

    @Operation(summary = "Universe 代码表" )
    @GetMapping("/universe-snapshots/{id}/items")
    public Result<Map<String, Object>> universeItems(@PathVariable("id") String id,
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "industryCode", required = false) String industryCode,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles); return Result.returnSuccess(universeService.items(id, code, industryCode, limit, offset));
    }

    @Operation(summary = "冻结 UniverseSnapshot（幂等）" )
    @PostMapping("/universe-snapshots")
    public Result<Map<String, Object>> createUniverse(@RequestBody UniverseCreateRequest request,
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(universeService.create(request, ResearchSupport.requireOperator(operator)));
    }

    @Operation(summary = "因子目录" )
    @GetMapping("/factors")
    public Result<Map<String, Object>> factors(@RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles); return Result.returnSuccess(factorCatalogService.listFactors());
    }

    @Operation(summary = "因子定义版本历史" )
    @GetMapping("/factors/{metricCode}/versions")
    public Result<Map<String, Object>> factorVersions(@PathVariable("metricCode") String metricCode,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles); return Result.returnSuccess(factorCatalogService.versions(metricCode));
    }

    @Operation(summary = "创建 FactorBatch（按冻结 universe 计算；幂等复用）" )
    @PostMapping("/factor-batches")
    public Result<Map<String, Object>> createFactorBatches(@RequestBody FactorBatchRequest request,
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(factorBatchService.createBatches(request, ResearchSupport.requireOperator(operator)));
    }

    @Operation(summary = "FactorBatch 列表" )
    @GetMapping("/factor-batches")
    public Result<Map<String, Object>> factorBatches(
            @RequestParam(value = "metricCode", required = false) String metricCode,
            @RequestParam(value = "tradeDate", required = false) String tradeDate,
            @RequestParam(value = "universeSnapshotId", required = false) String universeSnapshotId,
            @RequestParam(value = "datasetVersionId", required = false) String datasetVersionId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(factorBatchService.list(metricCode, tradeDate, universeSnapshotId, datasetVersionId, status, limit, offset));
    }

    @Operation(summary = "FactorBatch 详情" )
    @GetMapping("/factor-batches/{batchId}")
    public Result<Map<String, Object>> factorBatch(@PathVariable("batchId") String batchId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles); return Result.returnSuccess(factorBatchService.detail(batchId));
    }

    @Operation(summary = "FactorBatch 值（完整网格/缺失/异常）" )
    @GetMapping("/factor-batches/{batchId}/values")
    public Result<Map<String, Object>> factorValues(@PathVariable("batchId") String batchId,
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "anomalyOnly", required = false) Boolean anomalyOnly,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles); return Result.returnSuccess(factorBatchService.values(batchId, code, status, anomalyOnly, limit, offset));
    }

    @Operation(summary = "基准目录" )
    @GetMapping("/benchmarks")
    public Result<Map<String, Object>> benchmarks(@RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles); return Result.returnSuccess(benchmarkService.benchmarks());
    }

    @Operation(summary = "指数基准序列" )
    @GetMapping("/benchmarks/series")
    public Result<Map<String, Object>> benchmarkSeries(
            @RequestParam(value = "benchmarkCode", required = false) String benchmarkCode,
            @RequestParam(value = "datasetVersionId", required = false) String datasetVersionId,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles); return Result.returnSuccess(benchmarkService.series(benchmarkCode, datasetVersionId, from, to));
    }

    @Operation(summary = "行业等权基准序列" )
    @GetMapping("/benchmarks/industry-equal-weight")
    public Result<Map<String, Object>> industryEqualWeight(
            @RequestParam(value = "industryCode", required = false) String industryCode,
            @RequestParam(value = "standardCode", required = false) String standardCode,
            @RequestParam(value = "datasetVersionId", required = false) String datasetVersionId,
            @RequestParam(value = "industrySnapshotId", required = false) String industrySnapshotId,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(benchmarkService.industryEqualWeight(industryCode, standardCode, datasetVersionId, industrySnapshotId, from, to));
    }
}