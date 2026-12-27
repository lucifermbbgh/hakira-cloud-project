package com.hakira.ledger.quant.evaluation.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.evaluation.service.EvaluationReportService;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import com.hakira.ledger.quant.security.QuantPermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** PHASE3-09 R3 API：/quant/research/evaluations（读 QUANT_VIEW；写 QUANT_MANAGE + X-User-Name）。 */
@Tag(name = "PHASE3-09 评估标准与评估报告", description = "R3：评估报告生成/查询/样本/导出")
@RestController
@RequestMapping("/quant/research/evaluations")
@RequiredArgsConstructor
public class EvaluationController {
    private final EvaluationReportService service;

    private static void view(String roles) { QuantPermission.require(roles, "QUANT_VIEW"); }

    private static String manage(String roles, String operator) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return ResearchSupport.requireOperator(operator);
    }

    @Operation(summary = "生成（或复用）评估报告（同步，不可变快照）")
    @PostMapping
    public Result<Map<String, Object>> generate(@RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-Roles", required = false) String roles,
            @RequestHeader(value = "X-User-Name", required = false) String operator) {
        return Result.returnSuccess(service.generate(body, manage(roles, operator)));
    }

    @Operation(summary = "评估报告列表")
    @GetMapping
    public Result<Map<String, Object>> list(
            @RequestParam(value = "experimentId", required = false) String experimentId,
            @RequestParam(value = "conclusionLevel", required = false) String conclusionLevel,
            @RequestParam(value = "sampleStatus", required = false) String sampleStatus,
            @RequestParam(value = "verdict", required = false) String verdict,
            @RequestParam(value = "asOfFrom", required = false) String asOfFrom,
            @RequestParam(value = "asOfTo", required = false) String asOfTo,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles);
        return Result.returnSuccess(service.list(experimentId, conclusionLevel, sampleStatus, verdict,
                asOfFrom, asOfTo, limit, offset));
    }

    @Operation(summary = "评估报告详情")
    @GetMapping("/{reportId}")
    public Result<Map<String, Object>> detail(@PathVariable("reportId") String reportId,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles);
        return Result.returnSuccess(service.get(reportId));
    }

    @Operation(summary = "评估报告逐决策样本（真实分页）")
    @GetMapping("/{reportId}/samples")
    public Result<Map<String, Object>> samples(@PathVariable("reportId") String reportId,
            @RequestParam(value = "source", required = false) String source,
            @RequestParam(value = "disposition", required = false) String disposition,
            @RequestParam(value = "excluded", required = false) Boolean excluded,
            @RequestParam(value = "formalEligible", required = false) Boolean formalEligible,
            @RequestParam(value = "inFormalSample", required = false) Boolean inFormalSample,
            @RequestParam(value = "inMetric", required = false) Boolean inMetric,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        view(roles);
        return Result.returnSuccess(service.samples(reportId, source, disposition, excluded, formalEligible,
                inFormalSample, inMetric, limit, offset));
    }

    @Operation(summary = "导出评估报告（json 或 markdown 原文件）")
    @GetMapping("/{reportId}/export")
    public void export(@PathVariable("reportId") String reportId,
            @RequestParam(value = "format", required = false) String format,
            @RequestHeader(value = "X-User-Roles", required = false) String roles,
            HttpServletResponse response) throws IOException {
        view(roles);
        EvaluationReportService.ExportFile file = service.export(reportId, format);
        response.setContentType(file.contentType);
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=\"" + file.filename + "\"");
        byte[] bytes = file.content.getBytes(StandardCharsets.UTF_8);
        response.setContentLength(bytes.length);
        response.getOutputStream().write(bytes);
    }
}
