package com.hakira.ledger.spark.dataset;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** PHASE3-07 DatasetVersion 的 7 条质量规则（详设 v1.2 §4.4）。 */
public final class ResearchDatasetQualityRules {
    private ResearchDatasetQualityRules() {}

    public static final String HIGH = "HIGH";
    public static final String MEDIUM = "MEDIUM";
    public static final String PASS = "PASS";
    public static final String WARN = "WARN";
    public static final String FAIL = "FAIL";

    public static final String RULE_AS_OF_VALID = "RESEARCH_AS_OF_VALID";
    public static final String RULE_CALENDAR_PRESENT = "RESEARCH_CALENDAR_PRESENT";
    public static final String RULE_BAR_DATE_IN_CALENDAR = "RESEARCH_BAR_DATE_IN_CALENDAR";
    public static final String RULE_DAILY_HAS_BARS = "RESEARCH_DAILY_HAS_BARS";
    public static final String RULE_FIELD_VALID = "RESEARCH_FIELD_VALID";
    public static final String RULE_BAR_COVERAGE_DROP = "RESEARCH_BAR_COVERAGE_DROP";
    public static final String RULE_COMPONENT_COUNT_MATCH = "RESEARCH_COMPONENT_COUNT_MATCH";

    private static final BigDecimal TOLERANCE = new BigDecimal("0.0001");

    public record RuleResult(String ruleCode, String severity, String status, long checkedCount,
                             long failedCount, String detail) {}

    /** 质量规则所需的事实；由 builder 从同一份流式读取结果汇总。 */
    public record Facts(LocalDate asOf, LocalDate dateFrom, LocalDate dateTo, LocalDate buildDay,
                        Integer asOfIsOpen, long calendarRowCount, int openDayCount,
                        long stockBarRowCount, long barDatesNotOpenCount, long invalidFieldRowCount,
                        int daysWithoutStockBar, int coverageDropDays, int componentMismatchCount) {}

    public static List<RuleResult> evaluate(Facts f) {
        List<RuleResult> out = new ArrayList<>();
        boolean asOfOk = f.asOfIsOpen() != null && f.asOfIsOpen() == 1
                && !f.asOf().isAfter(f.buildDay()) && !f.dateFrom().isAfter(f.asOf());
        out.add(rule(RULE_AS_OF_VALID, HIGH, 1, asOfOk ? 0 : 1,
                "asOf=" + f.asOf() + ";isOpen=" + f.asOfIsOpen() + ";buildDay=" + f.buildDay()
                        + ";dateFrom=" + f.dateFrom()));
        out.add(rule(RULE_CALENDAR_PRESENT, HIGH, 1, f.calendarRowCount() == 0 ? 1 : 0,
                "calendarRowsInRange=" + f.calendarRowCount()));
        out.add(rule(RULE_BAR_DATE_IN_CALENDAR, HIGH, f.stockBarRowCount(), f.barDatesNotOpenCount(),
                "stockBarRows=" + f.stockBarRowCount() + ";notInOpenCalendar=" + f.barDatesNotOpenCount()));
        // 区间无任何 STOCK bar 时必须 FAIL（详设 §4.1 守卫⑤），即使区间没有开市日。
        long dailyChecked = Math.max(1, f.openDayCount());
        long dailyFailed = f.daysWithoutStockBar();
        if (f.stockBarRowCount() == 0 && dailyFailed == 0) dailyFailed = 1;
        out.add(rule(RULE_DAILY_HAS_BARS, HIGH, dailyChecked, dailyFailed,
                "openDays=" + f.openDayCount() + ";daysWithoutStockBar=" + dailyFailed
                        + ";stockBarRows=" + f.stockBarRowCount()));
        out.add(rule(RULE_FIELD_VALID, HIGH, f.stockBarRowCount(), f.invalidFieldRowCount(),
                "stockBarRows=" + f.stockBarRowCount() + ";invalidRows=" + f.invalidFieldRowCount()));
        out.add(rule(RULE_BAR_COVERAGE_DROP, MEDIUM, f.openDayCount(), f.coverageDropDays(),
                "openDays=" + f.openDayCount() + ";daysBelow80PctPrev=" + f.coverageDropDays()));
        out.add(rule(RULE_COMPONENT_COUNT_MATCH, HIGH, 3, f.componentMismatchCount(),
                "components=3;mismatches=" + f.componentMismatchCount()));
        return out;
    }

    public static RuleResult rule(String code, String severity, long checkedCount, long failedCount, String detail) {
        return new RuleResult(code, severity, statusFor(severity, failedCount), checkedCount, failedCount,
                detail == null || detail.length() <= 1000 ? detail : detail.substring(0, 1000));
    }

    public static String statusFor(String severity, long failedCount) {
        if (failedCount <= 0) return PASS;
        return HIGH.equals(severity) ? FAIL : WARN;
    }

    /** 任一 FAIL → FAIL；否则任一 WARN → WARN；否则 PASS。 */
    public static String overall(List<RuleResult> results) {
        boolean warn = false;
        for (RuleResult r : results) {
            if (FAIL.equals(r.status())) return FAIL;
            if (WARN.equals(r.status())) warn = true;
        }
        return warn ? WARN : PASS;
    }

    /** 组件级状态：只聚合与该组件相关的规则（daily 全量；calendar 基础；index 仅 manifest 一致）。 */
    public static String componentQuality(String componentType, List<RuleResult> results) {
        List<RuleResult> relevant = new ArrayList<>();
        boolean daily = ResearchDatasetConstants.TYPE_DAILY_BAR.equals(componentType);
        boolean calendar = ResearchDatasetConstants.TYPE_CALENDAR.equals(componentType);
        boolean index = ResearchDatasetConstants.TYPE_INDEX_BAR.equals(componentType);
        for (RuleResult r : results) {
            String c = r.ruleCode();
            if (RULE_COMPONENT_COUNT_MATCH.equals(c) && (daily || calendar || index)) {
                relevant.add(r);
            } else if (daily) {
                relevant.add(r);
            } else if (calendar && (RULE_AS_OF_VALID.equals(c) || RULE_CALENDAR_PRESENT.equals(c))) {
                relevant.add(r);
            }
        }
        return overall(relevant);
    }

    /** RESEARCH_FIELD_VALID 的非法行谓词（空 pre_close/close 不算非法）。 */
    public static boolean isValidField(ResearchDatasetRows.DailyBarRow r) {
        if (r == null) return false;
        if (r.code() == null || r.tradeDate() == null) return false;
        if (r.high() != null && r.low() != null && r.high().compareTo(r.low()) < 0) return false;
        if (r.close() != null && r.close().signum() <= 0) return false;
        if (r.preClose() != null && r.preClose().signum() <= 0) return false;
        if (r.volume() != null && r.volume() < 0) return false;
        if (r.amount() != null && r.amount().signum() < 0) return false;
        if (r.close() != null && r.high() != null && r.low() != null) {
            BigDecimal lower = r.low().subtract(TOLERANCE);
            BigDecimal upper = r.high().add(TOLERANCE);
            if (r.close().compareTo(lower) < 0 || r.close().compareTo(upper) > 0) return false;
        }
        return true;
    }
}
