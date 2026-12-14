package com.hakira.ledger.entry.service;

import com.hakira.ledger.api.dto.report.BalanceSheetResponse;
import com.hakira.ledger.api.dto.report.CashFlowResponse;
import com.hakira.ledger.api.dto.report.IncomeStatementResponse;
import com.hakira.common.context.UserContext;
import com.hakira.ledger.api.report.IReportService;
import com.hakira.ledger.entry.mapper.ReportMapper;
import com.hakira.ledger.entry.pojo.ReportLayoutLine;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * quant-cas-v1 正式报表渲染：加载源 xlsx，按行次单元格填数，保留版式。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ReportLayoutService {

    private static final DateTimeFormatter PERIOD_FORMATTER = DateTimeFormatter.ofPattern("yyyyMM");
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private final IReportService reportService;
    private final ReportLayoutCatalog reportLayoutCatalog;
    private final ReportMapper reportMapper;
    private final ReportExportLogService reportExportLogService;

    @Value("${report.template.source:examples/report-enhancement/量化交易公司三大报表模板.xlsx}")
    private String templateSource;

    public void render(String reportType, String period, HttpServletRequest request,
                       HttpServletResponse response) throws IOException {
        String operator = UserContext.getOrDefault("system");
        String ip = request.getRemoteAddr();
        try {
            doRender(reportType, period, response);
            reportExportLogService.record(reportType, period, "quant-cas-v1", "xlsx",
                    operator, ip, "SUCCESS", null);
        } catch (Exception e) {
            reportExportLogService.record(reportType, period, "quant-cas-v1", "xlsx",
                    operator, ip, "FAILED", e.getMessage());
            if (e instanceof IOException ioException) {
                throw ioException;
            }
            throw new IllegalStateException("报表模板渲染失败: " + e.getMessage(), e);
        }
    }

    private void doRender(String reportType, String period, HttpServletResponse response) throws IOException {
        String sheetName = sheetName(reportType);
        List<ReportLayoutLine> lines = reportLayoutCatalog.bySheet(sheetName);
        if (lines.isEmpty()) {
            throw new IllegalStateException("模板行次为空: " + sheetName);
        }

        Map<String, BigDecimal> current = safeValues(reportType, period);
        Map<String, BigDecimal> base = safeValues(reportType, basePeriod(reportType, period));
        Path source = Paths.get(templateSource);

        try (InputStream in = Files.newInputStream(source);
             XSSFWorkbook workbook = new XSSFWorkbook(in)) {
            Sheet sheet = workbook.getSheet(sheetName);
            if (sheet == null) {
                throw new IllegalStateException("模板缺少 Sheet: " + sheetName);
            }
            int filled = 0;
            for (ReportLayoutLine line : lines) {
                String name = line.getLineName() == null ? "" : line.getLineName().trim();
                BigDecimal currentValue = current.get(name);
                BigDecimal baseValue = base.get(name);
                if (currentValue != null) {
                    setCell(sheet, line.getCurrentCell(), currentValue);
                    filled++;
                } else if (shouldZero(line, reportType)) {
                    setCell(sheet, line.getCurrentCell(), ZERO);
                }
                if (baseValue != null) {
                    setCell(sheet, line.getBaseCell(), baseValue);
                } else if (shouldZero(line, reportType)) {
                    setCell(sheet, line.getBaseCell(), ZERO);
                }
            }
            response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            response.setHeader("Content-Disposition",
                    "attachment; filename=\"" + reportType + "-" + period + ".xlsx\"");
            try (OutputStream out = response.getOutputStream()) {
                workbook.write(out);
            }
            log.info("报表模板渲染完成: type={}, period={}, sheet={}, filled={}",
                    reportType, period, sheetName, filled);
        }
    }

    private String sheetName(String reportType) {
        return switch (reportType) {
            case "balance-sheet" -> "资产负债表";
            case "income-statement" -> "利润表";
            case "cash-flow" -> "现金流量表";
            default -> throw new IllegalArgumentException("不支持的报表类型: " + reportType);
        };
    }

    private String basePeriod(String reportType, String period) {
        if ("balance-sheet".equals(reportType)) {
            int year = Integer.parseInt(period.substring(0, 4));
            return (year - 1) + "12";
        }
        return YearMonth.parse(period, PERIOD_FORMATTER).minusMonths(1).format(PERIOD_FORMATTER);
    }

    private Map<String, BigDecimal> safeValues(String reportType, String period) {
        try {
            return values(reportType, period);
        } catch (Exception e) {
            log.info("报表模板基准期无数据: type={}, period={}", reportType, period);
            return Map.of();
        }
    }

    private Map<String, BigDecimal> values(String reportType, String period) {
        return switch (reportType) {
            case "income-statement" -> incomeValues(period);
            case "cash-flow" -> cashFlowValues(period);
            case "balance-sheet" -> balanceSheetValues(period);
            default -> Map.of();
        };
    }

    private Map<String, BigDecimal> incomeValues(String period) {
        IncomeStatementResponse r = reportService.getIncomeStatement(period);
        Map<String, BigDecimal> values = new HashMap<>();
        for (ReportLayoutLine line : reportLayoutCatalog.bySheet("利润表")) {
            String name = line.getLineName() == null ? "" : line.getLineName().trim();
            BigDecimal value = resolveIncome(name, r);
            if (value != null) {
                values.put(name, value);
            }
        }
        return values;
    }

    private BigDecimal resolveIncome(String name, IncomeStatementResponse r) {
        if (name.contains("其中")) {
            return null;
        }
        if (name.contains("一、营业收入")) {
            return nz(r.getOperatingRevenue());
        }
        if (name.contains("减：营业成本")) {
            return nz(r.getOperatingCost());
        }
        if (name.contains("税金及附加")) {
            return nz(r.getTaxSurcharge());
        }
        if (name.contains("销售费用")) {
            return nz(r.getSellingExpense());
        }
        if (name.contains("管理费用")) {
            return nz(r.getAdminExpense());
        }
        if (name.contains("研发费用")) {
            return ZERO;
        }
        if (name.contains("财务费用")) {
            return nz(r.getFinanceExpense());
        }
        if (name.contains("其他收益")) {
            return ZERO;
        }
        if (name.contains("投资收益") && !name.contains("其中")) {
            return nz(r.getInvestmentIncome());
        }
        if (name.contains("公允价值变动收益")) {
            return ZERO;
        }
        if (name.contains("信用减值损失") || name.contains("资产减值损失") || name.contains("资产处置收益")) {
            return ZERO;
        }
        if (name.contains("二、营业利润")) {
            return nz(r.getOperatingProfit());
        }
        if (name.contains("加：营业外收入")) {
            return nz(r.getNonOperatingIncome());
        }
        if (name.contains("减：营业外支出")) {
            return nz(r.getNonOperatingExpense());
        }
        if (name.contains("三、利润总额")) {
            return nz(r.getTotalProfit());
        }
        if (name.contains("减：所得税费用")) {
            return nz(r.getIncomeTax());
        }
        if (name.contains("四、净利润")) {
            return nz(r.getNetProfit());
        }
        if (name.contains("（一）持续经营净利润")) {
            return nz(r.getNetProfit());
        }
        if (name.contains("（二）终止经营净利润")) {
            return ZERO;
        }
        if (name.contains("五、其他综合收益的税后净额")) {
            return ZERO;
        }
        if (name.contains("六、综合收益总额")) {
            return nz(r.getNetProfit());
        }
        return null;
    }

    private Map<String, BigDecimal> cashFlowValues(String period) {
        CashFlowResponse r = reportService.getCashFlow(period);
        BigDecimal netProfit = BigDecimal.ZERO;
        try {
            netProfit = nz(reportService.getIncomeStatement(period).getNetProfit());
        } catch (Exception ignored) {
        }
        Map<String, BigDecimal> values = new HashMap<>();
        BigDecimal opening = cashOpening(period);
        BigDecimal ending = opening.add(nz(r.getNetIncrease()));
        for (ReportLayoutLine line : reportLayoutCatalog.bySheet("现金流量表")) {
            String name = line.getLineName() == null ? "" : line.getLineName().trim();
            BigDecimal value = resolveCashFlow(name, r, netProfit);
            if (value == null) {
                if (name.contains("期初现金及现金等价物余额")) {
                    value = opening;
                } else if (name.contains("期末现金及现金等价物余额")) {
                    value = ending;
                } else if (name.equals("现金的期末余额")) {
                    value = ending;
                } else if (name.equals("减：现金的期初余额")) {
                    value = opening;
                } else if (name.equals("加：现金等价物的期末余额")
                        || name.equals("减：现金等价物的期初余额")) {
                    value = ZERO;
                }
            }
            if (value != null) {
                values.put(name, value);
            }
        }
        return values;
    }

    private BigDecimal resolveCashFlow(String name, CashFlowResponse r, BigDecimal netProfit) {
        if (name.contains("其中")) {
            return null;
        }
        if (name.contains("经营活动现金流入小计")) {
            return nz(r.getOperatingInflow());
        }
        if (name.contains("经营活动现金流出小计")) {
            return nz(r.getOperatingOutflow());
        }
        if (name.contains("经营活动产生的现金流量净额")) {
            return nz(r.getOperatingNet());
        }
        if (name.contains("投资活动现金流入小计")) {
            return nz(r.getInvestingInflow());
        }
        if (name.contains("投资活动现金流出小计")) {
            return nz(r.getInvestingOutflow());
        }
        if (name.contains("投资活动产生的现金流量净额")) {
            return nz(r.getInvestingNet());
        }
        if (name.contains("筹资活动现金流入小计")) {
            return nz(r.getFinancingInflow());
        }
        if (name.contains("筹资活动现金流出小计")) {
            return nz(r.getFinancingOutflow());
        }
        if (name.contains("筹资活动产生的现金流量净额")) {
            return nz(r.getFinancingNet());
        }
        if (name.contains("现金及现金等价物净增加额")) {
            return nz(r.getNetIncrease());
        }
        if (name.equals("净利润")) {
            return netProfit;
        }
        return null;
    }

    private BigDecimal cashOpening(String period) {
        try {
            LocalDate start = YearMonth.parse(period, PERIOD_FORMATTER).atDay(1);
            BigDecimal value = reportMapper.selectCashBalanceBefore(start);
            return value == null ? ZERO : value;
        } catch (Exception e) {
            log.warn("现金期初余额计算失败: period={}", period, e);
            return ZERO;
        }
    }

    public Map<String, Object> coverage(String reportType, String period) {
        String sheet = sheetName(reportType);
        List<ReportLayoutLine> lines = reportLayoutCatalog.bySheet(sheet);
        Map<String, BigDecimal> values = safeValues(reportType, period);
        java.util.List<Map<String, Object>> details = new java.util.ArrayList<>();
        int mapped = 0;
        for (ReportLayoutLine line : lines) {
            String name = line.getLineName() == null ? "" : line.getLineName().trim();
            BigDecimal value = values.get(name);
            Map<String, Object> item = new java.util.LinkedHashMap<>();
            item.put("lineCode", line.getLineCode());
            item.put("lineName", name);
            boolean zeroFilled = value == null && shouldZero(line, reportType);
            item.put("mapped", value != null);
            item.put("zeroFilled", zeroFilled);
            item.put("value", value);
            details.add(item);
            if (value != null) {
                mapped++;
            }
        }
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("templateId", "quant-cas-v1");
        result.put("reportType", reportType);
        result.put("period", period);
        result.put("sheet", sheet);
        result.put("totalLines", lines.size());
        long zeroFilled = details.stream().filter(x -> Boolean.TRUE.equals(x.get("zeroFilled"))).count();
        result.put("mappedLines", mapped);
        result.put("zeroFilledLines", zeroFilled);
        result.put("renderedLines", mapped + zeroFilled);
        result.put("unmappedLines", lines.size() - mapped - zeroFilled);
        result.put("lines", details);
        return result;
    }

    private Map<String, BigDecimal> balanceSheetValues(String period) {
        BalanceSheetResponse r = reportService.getBalanceSheet(period);
        Map<String, BigDecimal> values = new HashMap<>();
        values.put("资产总计", nz(r.getTotalAssets()));
        values.put("负债合计", nz(r.getTotalLiabilities()));
        values.put("所有者权益（或股东权益）合计", nz(r.getTotalEquity()));
        values.put("负债和所有者权益总计", nz(r.getTotalLiabilities()).add(nz(r.getTotalEquity())));

        BigDecimal cash = sumByCodes(r.getAssets(), "1001", "1002", "1012");
        values.put("货币资金", cash);
        values.put("交易性金融资产", sumByCodes(r.getAssets(), "1101"));
        BigDecimal currentAssets = r.getAssets().stream()
                .filter(item -> isCurrentAsset(item.getSubjectCode()))
                .map(item -> nz(item.getAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
        values.put("流动资产合计", currentAssets);
        values.put("非流动资产合计", nz(r.getTotalAssets()).subtract(currentAssets));
        BigDecimal currentLiabilities = r.getLiabilities().stream()
                .filter(item -> isCurrentLiability(item.getSubjectCode()))
                .map(item -> nz(item.getAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
        values.put("流动负债合计", currentLiabilities);
        values.put("非流动负债合计", nz(r.getTotalLiabilities()).subtract(currentLiabilities));

        for (BalanceSheetResponse.Item item : r.getAssets()) {
            values.put(item.getSubjectName(), nz(item.getAmount()));
        }
        for (BalanceSheetResponse.Item item : r.getLiabilities()) {
            values.put(item.getSubjectName(), nz(item.getAmount()));
        }
        for (BalanceSheetResponse.Item item : r.getEquity()) {
            if ("__PNL__".equals(item.getSubjectCode())) {
                values.put("未分配利润", nz(item.getAmount()));
            } else {
                values.put(item.getSubjectName(), nz(item.getAmount()));
            }
        }
        if (!values.containsKey("实收资本（股本）")) {
            values.put("实收资本（股本）", sumByCodes(r.getEquity(), "4001"));
        }
        return values;
    }

    private BigDecimal sumByCodes(List<BalanceSheetResponse.Item> items, String... prefixes) {
        BigDecimal total = BigDecimal.ZERO;
        for (BalanceSheetResponse.Item item : items) {
            for (String prefix : prefixes) {
                if (item.getSubjectCode() != null && item.getSubjectCode().startsWith(prefix)) {
                    total = total.add(nz(item.getAmount()));
                    break;
                }
            }
        }
        return total;
    }

    private boolean isCurrentAsset(String code) {
        if (code == null || !code.startsWith("1")) {
            return false;
        }
        for (String prefix : new String[]{"1501", "1503", "1511", "1601", "1602", "1604",
                "1701", "1702", "1703", "1711", "1801", "1811", "1901", "1910"}) {
            if (code.startsWith(prefix)) {
                return false;
            }
        }
        return true;
    }

    private boolean isCurrentLiability(String code) {
        if (code == null || !code.startsWith("2")) {
            return false;
        }
        for (String prefix : new String[]{"2501", "2502", "2701", "2702"}) {
            if (code.startsWith(prefix)) {
                return false;
            }
        }
        return true;
    }

    private boolean shouldZero(ReportLayoutLine line, String reportType) {
        if (line.getLineNo() == null || line.getLineNo().isBlank()) {
            return false;
        }
        if ("true".equalsIgnoreCase(line.getIsSection()) || "true".equalsIgnoreCase(line.getIsDetail())) {
            return false;
        }
        if ("cash-flow".equals(reportType)
                && ("33".equals(line.getLineNo()) || "34".equals(line.getLineNo()))) {
            return false;
        }
        return true;
    }

    private void setCell(Sheet sheet, String cellRef, BigDecimal value) {
        if (cellRef == null || cellRef.isBlank() || value == null) {
            return;
        }
        CellReference ref = new CellReference(cellRef);
        Row row = sheet.getRow(ref.getRow());
        if (row == null) {
            row = sheet.createRow(ref.getRow());
        }
        Cell cell = row.getCell(ref.getCol());
        if (cell == null) {
            cell = row.createCell(ref.getCol());
        }
        cell.setCellValue(value.doubleValue());
    }

    private BigDecimal nz(BigDecimal value) {
        return value == null ? ZERO : value;
    }
}
