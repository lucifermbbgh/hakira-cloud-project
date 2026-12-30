package com.hakira.ledger.quant.human;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-13 HUMAN_VIEW_BOOK_V1: codes stay technical; users see Chinese business labels. */
public final class HumanGlossary {
    public static final String VERSION = "HUMAN_VIEW_BOOK_V1";

    public record Term(String code, String label, String description, String unit) {}

    private static final Map<String, Term> METRICS = new LinkedHashMap<>();
    private static final Map<String, Term> RULES = new LinkedHashMap<>();
    private static final Map<String, Term> STATUSES = new LinkedHashMap<>();
    private static final Map<String, Term> EXIT_REASONS = new LinkedHashMap<>();
    private static final Map<String, Term> VALIDATION_STATUSES = new LinkedHashMap<>();
    private static final Map<String, Term> EXECUTION_TERMS = new LinkedHashMap<>();

    static {
        METRICS.put("TREND_STRENGTH", new Term("TREND_STRENGTH", "趋势强度", "近期走势相对同行业的强弱", "相对强度"));
        METRICS.put("ROC20", new Term("ROC20", "20日动量", "近20个交易日的涨幅表现", "百分比"));
        METRICS.put("VOL20", new Term("VOL20", "20日波动", "近20日价格波动大小", "百分比"));
        METRICS.put("AMT20", new Term("AMT20", "20日成交额", "近20日日均成交活跃度", "元"));
        METRICS.put("RSI14", new Term("RSI14", "14日相对强弱", "用来观察涨跌是否过热或过冷", "指数"));
        METRICS.put("FB_WIN_RATE_20D", new Term("FB_WIN_RATE_20D", "近20日复盘胜率", "已闭合决策中净盈利的占比", "比例"));
        METRICS.put("FB_NET_PNL_20D", new Term("FB_NET_PNL_20D", "近20日累计净盈亏", "近20日已复盘决策扣除费用后的净盈亏合计", "元"));
        METRICS.put("FB_LOSS_STREAK", new Term("FB_LOSS_STREAK", "连续亏损次数", "最近连续净亏的已复盘决策次数", "次"));
        RULES.put("QR-MED-SCORE-V1", new Term("QR-MED-SCORE-V1", "医药趋势质量评分", "在医药行业内按趋势质量指标打分并选出前列股票", "规则"));
        RULES.put("QR-BANK-SCORE-V1", new Term("QR-BANK-SCORE-V1", "银行趋势质量评分", "在银行行业内按趋势质量指标打分并选出前列股票", "规则"));
        STATUSES.put("DRAFT", new Term("DRAFT", "草稿", "决策还未确认，不会生成委托", "状态"));
        STATUSES.put("CONFIRMED", new Term("CONFIRMED", "已确认", "决策已确认，可按既定执行规则处理", "状态"));
        STATUSES.put("REVIEWED", new Term("REVIEWED", "已复盘", "已完整卖出并完成复盘", "状态"));
        STATUSES.put("CLOSED", new Term("CLOSED", "已闭合", "决策对应的交易已结束", "状态"));
        STATUSES.put("CANCELLED", new Term("CANCELLED", "已取消", "决策已取消", "状态"));
        EXIT_REASONS.put("TAKE_PROFIT_NET", new Term("TAKE_PROFIT_NET", "达到净止盈条件", "扣除费用后达到目标止盈水平", "退出原因"));
        EXIT_REASONS.put("STOP_LOSS", new Term("STOP_LOSS", "触发止损", "达到止损阈值", "退出原因"));
        EXIT_REASONS.put("TIME_EXIT", new Term("TIME_EXIT", "到时间退出", "持有到约定时点后退出的安排", "退出原因"));
        EXIT_REASONS.put("MANUAL", new Term("MANUAL", "人工或混合退出", "人工处置或多种退出原因合并", "退出原因"));
        EXIT_REASONS.put("NO_TRIGGER_AT_OPEN", new Term("NO_TRIGGER_AT_OPEN", "开盘未触发止盈止损", "开盘检查时没有达到退出条件", "退出原因"));
        VALIDATION_STATUSES.put("INSUFFICIENT", new Term("INSUFFICIENT", "证据不足", "样本量或观察期不够，不能当作有效因子", "验证状态"));
        VALIDATION_STATUSES.put("ADEQUATE", new Term("ADEQUATE", "样本达标", "本次统计的样本量达到预设门槛", "验证状态"));
        VALIDATION_STATUSES.put("SUCCESS", new Term("SUCCESS", "计算完成", "计算任务完成，不代表因子有效", "验证状态"));
        EXECUTION_TERMS.put("NEXT_OPEN", new Term("NEXT_OPEN", "下一交易日开盘执行", "在次一交易日开盘按规则执行", "执行方式"));
        EXECUTION_TERMS.put("INTRADAY_BF", new Term("INTRADAY_BF", "历史盘中回补成交", "历史回放中按1分钟观察价回补的成交", "执行方式"));
        EXECUTION_TERMS.put("NO_FORWARD_WINDOW", new Term("NO_FORWARD_WINDOW", "观察时间还不够", "还没有足够的后续行情来验证", "验证说明"));
        EXECUTION_TERMS.put("EVAL_STD_V2", new Term("EVAL_STD_V2", "组合风险评价", "内部评价版本，默认界面不展示版本号", "内部标准"));
    }

    private HumanGlossary() {}

    public static Term metric(String code) { return METRICS.get(code); }
    public static Term rule(String code) { return RULES.get(code); }
    public static Term status(String code) { return STATUSES.get(code); }
    public static Term exitReason(String code) { return EXIT_REASONS.get(code); }
    public static Term validationStatus(String code) { return VALIDATION_STATUSES.get(code); }
    public static Term execution(String code) { return EXECUTION_TERMS.get(code); }

    public static String statusLabel(String code) {
        Term t = status(code);
        return t == null ? "未识别状态" : t.label();
    }

    public static String industryLabel(String industryCode) {
        if ("SW21-MED".equals(industryCode)) return "医药行业";
        if ("SW21-BANK".equals(industryCode)) return "银行行业";
        return "未识别行业";
    }

    public static Term requireMetric(String code) {
        Term t = METRICS.get(code);
        if (t == null) throw new IllegalArgumentException("未翻译的指标术语: " + code);
        return t;
    }

    public static Map<String, Object> catalog() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", VERSION);
        out.put("metrics", new ArrayList<>(METRICS.values()));
        out.put("rules", new ArrayList<>(RULES.values()));
        out.put("statuses", new ArrayList<>(STATUSES.values()));
        out.put("exitReasons", new ArrayList<>(EXIT_REASONS.values()));
        out.put("validationStatuses", new ArrayList<>(VALIDATION_STATUSES.values()));
        out.put("executionTerms", new ArrayList<>(EXECUTION_TERMS.values()));
        return out;
    }

    public static List<Term> metricTerms() { return new ArrayList<>(METRICS.values()); }
}
