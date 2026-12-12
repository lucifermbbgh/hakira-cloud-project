package com.hakira.ledger.entry.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.api.dto.report.BalanceSheetResponse;
import com.hakira.ledger.api.dto.report.CashFlowResponse;
import com.hakira.ledger.api.dto.report.IncomeStatementResponse;
import com.hakira.ledger.api.dto.report.LedgerAccountItem;
import com.hakira.ledger.api.dto.report.LedgerEntryItem;
import com.hakira.ledger.api.report.IReportService;
import com.hakira.ledger.entry.service.ReportExportService;
import com.hakira.ledger.entry.service.ReportLayoutService;
import com.hakira.ledger.entry.service.ReportExportLogService;
import jakarta.servlet.http.HttpServletRequest;
import com.hakira.ledger.entry.service.ReportTemplateService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * 财务报表控制器
 *
 * @author hakiraKafka
 */
@RestController
@RequestMapping("/report")
@Slf4j
@RequiredArgsConstructor
public class ReportController {

    private final IReportService reportService;
    private final ReportTemplateService reportTemplateService;
    private final ReportExportService reportExportService;
    private final ReportLayoutService reportLayoutService;
    private final ReportExportLogService reportExportLogService;

    @GetMapping("/balance-sheet")
    public Result<BalanceSheetResponse> getBalanceSheet(@RequestParam("period") String period) {
        return Result.returnSuccess(reportService.getBalanceSheet(period));
    }

    @GetMapping("/income-statement")
    public Result<IncomeStatementResponse> getIncomeStatement(@RequestParam("period") String period) {
        return Result.returnSuccess(reportService.getIncomeStatement(period));
    }

    @GetMapping("/cash-flow")
    public Result<CashFlowResponse> getCashFlow(@RequestParam("period") String period) {
        return Result.returnSuccess(reportService.getCashFlow(period));
    }

    @GetMapping("/ledger")
    public Result<List<LedgerAccountItem>> getLedger(@RequestParam("period") String period) {
        return Result.returnSuccess(reportService.getLedger(period));
    }

    @GetMapping("/detail-ledger")
    public Result<List<LedgerEntryItem>> getDetailLedger(@RequestParam("subjectCode") String subjectCode,
                                                         @RequestParam("period") String period) {
        return Result.returnSuccess(reportService.getDetailLedger(subjectCode, period));
    }

    @GetMapping("/journal")
    public Result<List<LedgerEntryItem>> getJournal(@RequestParam("period") String period) {
        return Result.returnSuccess(reportService.getJournal(period));
    }

    /** 模板行次覆盖率：返回已映射/未映射行 */
    @GetMapping("/render/coverage")
    public Result<Map<String, Object>> renderCoverage(@RequestParam("reportType") String reportType,
                                                       @RequestParam("period") String period) {
        return Result.returnSuccess(reportLayoutService.coverage(reportType, period));
    }

    /** 渲染正式 quant-cas-v1 XLSX：balance-sheet / income-statement / cash-flow */
    @GetMapping("/render/{reportType}")
    public void render(@PathVariable("reportType") String reportType,
                       @RequestParam("period") String period,
                       HttpServletRequest request,
                       HttpServletResponse response) throws IOException {
        reportLayoutService.render(reportType, period, request, response);
    }

    /** 报表导出审计分页 */
    @GetMapping("/export/logs")
    public Result<Map<String, Object>> exportLogs(
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "20") int size) {
        return Result.returnSuccess(Map.of(
                "page", page,
                "size", size,
                "total", reportExportLogService.count(),
                "items", reportExportLogService.page(page, size)));
    }

    /** 导出报表 CSV：balance-sheet / income-statement / cash-flow */
    @GetMapping("/export/{reportType}")
    public void export(@PathVariable("reportType") String reportType,
                       @RequestParam("period") String period,
                       HttpServletResponse response) throws IOException {
        reportExportService.export(reportType, period, response);
    }

    /** 报表模板（默认利润表） */
    @GetMapping("/templates")
    public Result<List<Map<String, Object>>> templates(
            @RequestParam(value = "reportCode", defaultValue = "INCOME_STATEMENT") String reportCode) {
        return Result.returnSuccess(reportTemplateService.list(reportCode));
    }

    /** 覆盖式保存报表模板 */
    @PutMapping("/templates/{reportCode}")
    public Result<Integer> saveTemplates(@PathVariable("reportCode") String reportCode,
                                         @RequestBody List<Map<String, Object>> rows) {
        return Result.returnSuccess(reportTemplateService.save(reportCode, rows));
    }
}
