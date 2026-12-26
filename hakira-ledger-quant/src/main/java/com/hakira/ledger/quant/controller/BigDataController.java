package com.hakira.ledger.quant.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.security.QuantPermission;
import com.hakira.ledger.quant.service.BigDataQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** PHASE3-02 B0 只读 API：账本/事件/DLQ/质量/快照/pipeline（QUANT_VIEW）。 */
@Tag(name = "大数据平台 B0（只读）", description = "PHASE3-02 stream_job_run / 事件证据 / DLQ / 质量 / 快照 / quant_pipeline_run 只读查询；需 QUANT_VIEW")
@RestController
@RequestMapping("/quant/bigdata")
@RequiredArgsConstructor
public class BigDataController {

    private final BigDataQueryService service;

    private static void requireView(String roles) {
        QuantPermission.require(roles, "QUANT_VIEW");
    }

    @Operation(summary = "流作业最新 attempt", description = "每个 job_code 的最新 attempt + stale（RUNNING 且心跳超过 120s）")
    @GetMapping("/stream/jobs")
    public Result<List<Map<String, Object>>> streamJobs(
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(service.streamJobs());
    }

    @Operation(summary = "流作业 attempt 列表", description = "jobCode/status 可选；limit 1-100 默认 20；返回 items/limit/total")
    @GetMapping("/stream/runs")
    public Result<Map<String, Object>> streamRuns(
            @RequestParam(value = "jobCode", required = false) String jobCode,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(service.streamRuns(jobCode, status, limit));
    }

    @Operation(summary = "流作业 attempt 详情", description = "含 input/committed offsets、checkpoint、stale、metrics")
    @GetMapping("/stream/runs/{runId}")
    public Result<Map<String, Object>> streamRunDetail(@PathVariable("runId") String runId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(service.streamRunDetail(runId));
    }

    @Operation(summary = "canonical 事件证据查询", description = "stream_event_record 按 eventId + lineage（data JSON 对象）")
    @GetMapping("/stream/events/{eventId}")
    public Result<Map<String, Object>> streamEventDetail(@PathVariable("eventId") String eventId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(service.streamEventDetail(eventId));
    }

    @Operation(summary = "DLQ 列表", description = "status 默认 OPEN；可传 RESOLVED / ALL；含 resolvedAt/resolvedBy/resolveReason")
    @GetMapping("/stream/dlq")
    public Result<Map<String, Object>> streamDlq(
            @RequestParam(value = "status", required = false, defaultValue = "OPEN") String status,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(service.dlqList(status, limit));
    }

    @Operation(summary = "数据快照列表", description = "type/tradeDate 可选；limit 1-100 默认 20")
    @GetMapping("/snapshots")
    public Result<Map<String, Object>> snapshots(
            @RequestParam(value = "type", required = false) String type,
            @RequestParam(value = "tradeDate", required = false) String tradeDate,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(service.snapshots(type, tradeDate, limit));
    }

    @Operation(summary = "快照详情", description = "含 asOf、rowCount、checksum、qualityStatus、status、sourceRefs、lineage")
    @GetMapping("/snapshots/{snapshotId}")
    public Result<Map<String, Object>> snapshotDetail(@PathVariable("snapshotId") String snapshotId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(service.snapshotDetail(snapshotId));
    }

    @Operation(summary = "日终质量结果", description = "dataset/targetDate 可选")
    @GetMapping("/quality")
    public Result<Map<String, Object>> quality(
            @RequestParam(value = "dataset", required = false) String dataset,
            @RequestParam(value = "targetDate", required = false) String targetDate,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(service.quality(dataset, targetDate, limit));
    }

    @Operation(summary = "日终 pipeline 账本列表", description = "pipelineDefinitionId/tradeDate 可选")
    @GetMapping("/pipeline-runs")
    public Result<Map<String, Object>> pipelineRuns(
            @RequestParam(value = "pipelineDefinitionId", required = false) String pipelineDefinitionId,
            @RequestParam(value = "tradeDate", required = false) String tradeDate,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(service.pipelineRuns(pipelineDefinitionId, tradeDate, limit));
    }

    @Operation(summary = "pipeline 账本详情", description = "逻辑 run + attempts（含 metrics、errorCode、outputSnapshotId）")
    @GetMapping("/pipeline-runs/{runId}")
    public Result<Map<String, Object>> pipelineRunDetail(@PathVariable("runId") String runId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        requireView(roles);
        return Result.returnSuccess(service.pipelineRunDetail(runId));
    }
}
