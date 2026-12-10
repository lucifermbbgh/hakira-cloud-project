package com.hakira.ledger.entry.service;

import com.hakira.ledger.api.dto.report.BalanceSheetResponse;
import com.hakira.ledger.api.dto.report.CashFlowResponse;
import com.hakira.ledger.api.dto.report.IncomeStatementResponse;
import com.hakira.ledger.api.report.IReportService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 财务报表导出（CSV，UTF-8 BOM，Excel 可直接打开）。
 */
@Service
@RequiredArgsConstructor
public class ReportExportService {

    private final IReportService reportService;

    public void export(String reportType, String period, HttpServletResponse response) throws IOException {
        List<String[]> rows;
        String filename;
        switch (reportType) {
            case "balance-sheet" -> {
                rows = balanceSheet(period);
                filename = "balance-sheet-" + period + ".csv";
            }
            case "income-statement" -> {
                rows = incomeStatement(period);
                filename = "income-statement-" + period + ".csv";
            }
            case "cash-flow" -> {
                rows = cashFlow(period);
                filename = "cash-flow-" + period + ".csv";
            }
            default -> {
                response.sendError(HttpServletResponse.SC_BAD_REQUEST, "不支持的报表类型: " + reportType);
                return;
            }
        }
        response.setContentType("text/csv;charset=UTF-8");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=\"" + filename + "\"");
        try (Writer writer = new OutputStreamWriter(response.getOutputStream(), StandardCharsets.UTF_8)) {
            writer.write('\uFEFF');
            for (String[] row : rows) {
                writer.write(String.join(",", escape(row)));
                writer.write("\n");
            }
        }
    }

    private List<String[]> balanceSheet(String period) {
        BalanceSheetResponse r = reportService.getBalanceSheet(period);
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"项目", "金额"});
        rows.add(new String[]{"资产", ""});
        for (BalanceSheetResponse.Item item : r.getAssets()) {
            rows.add(new String[]{item.getSubjectName(), amount(item.getAmount())});
        }
        rows.add(new String[]{"资产合计", amount(r.getTotalAssets())});
        rows.add(new String[]{"负债", ""});
        for (BalanceSheetResponse.Item item : r.getLiabilities()) {
            rows.add(new String[]{item.getSubjectName(), amount(item.getAmount())});
        }
        rows.add(new String[]{"负债合计", amount(r.getTotalLiabilities())});
        rows.add(new String[]{"所有者权益", ""});
        for (BalanceSheetResponse.Item item : r.getEquity()) {
            rows.add(new String[]{item.getSubjectName(), amount(item.getAmount())});
        }
        rows.add(new String[]{"权益合计", amount(r.getTotalEquity())});
        rows.add(new String[]{"平衡", String.valueOf(r.isBalanced())});
        return rows;
    }

    private List<String[]> incomeStatement(String period) {
        IncomeStatementResponse r = reportService.getIncomeStatement(period);
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"项目", "金额"});
        rows.add(new String[]{"营业收入", amount(r.getOperatingRevenue())});
        rows.add(new String[]{"营业成本", amount(r.getOperatingCost())});
        rows.add(new String[]{"税金及附加", amount(r.getTaxSurcharge())});
        rows.add(new String[]{"销售费用", amount(r.getSellingExpense())});
        rows.add(new String[]{"管理费用", amount(r.getAdminExpense())});
        rows.add(new String[]{"财务费用", amount(r.getFinanceExpense())});
        rows.add(new String[]{"投资收益", amount(r.getInvestmentIncome())});
        rows.add(new String[]{"营业利润", amount(r.getOperatingProfit())});
        rows.add(new String[]{"营业外收入", amount(r.getNonOperatingIncome())});
        rows.add(new String[]{"营业外支出", amount(r.getNonOperatingExpense())});
        rows.add(new String[]{"利润总额", amount(r.getTotalProfit())});
        rows.add(new String[]{"所得税费用", amount(r.getIncomeTax())});
        rows.add(new String[]{"净利润", amount(r.getNetProfit())});
        return rows;
    }

    private List<String[]> cashFlow(String period) {
        CashFlowResponse r = reportService.getCashFlow(period);
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"项目", "金额"});
        rows.add(new String[]{"经营活动流入", amount(r.getOperatingInflow())});
        rows.add(new String[]{"经营活动流出", amount(r.getOperatingOutflow())});
        rows.add(new String[]{"经营活动净流量", amount(r.getOperatingNet())});
        rows.add(new String[]{"投资活动流入", amount(r.getInvestingInflow())});
        rows.add(new String[]{"投资活动流出", amount(r.getInvestingOutflow())});
        rows.add(new String[]{"投资活动净流量", amount(r.getInvestingNet())});
        rows.add(new String[]{"筹资活动流入", amount(r.getFinancingInflow())});
        rows.add(new String[]{"筹资活动流出", amount(r.getFinancingOutflow())});
        rows.add(new String[]{"筹资活动净流量", amount(r.getFinancingNet())});
        rows.add(new String[]{"现金净增加额", amount(r.getNetIncrease())});
        return rows;
    }

    private String[] escape(String[] row) {
        String[] result = new String[row.length];
        for (int i = 0; i < row.length; i++) {
            String value = row[i] == null ? "" : row[i];
            if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
                value = "\"" + value.replace("\"", "\"\"") + "\"";
            }
            result[i] = value;
        }
        return result;
    }

    private String amount(BigDecimal value) {
        return value == null ? "0.00" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
