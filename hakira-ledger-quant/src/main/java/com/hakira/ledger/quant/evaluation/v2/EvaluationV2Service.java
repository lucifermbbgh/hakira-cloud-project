package com.hakira.ledger.quant.evaluation.v2;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-12 Evaluation V2：从成交/日线重建日终权益，输出 TWR 与组合风险调整指标。只读，不改 EVAL_STD_V1。 */
@Service
@RequiredArgsConstructor
public class EvaluationV2Service {
    public static final String STANDARD = "EVAL_STD_V2";
    public static final String SCHEMA_VERSION = "r3-eval-v2-portfolio-v1";
    private static final MathContext MC = MathContext.DECIMAL128;
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private final EvaluationV2Repository repo;

    private static BigDecimal dec(Object v) { return v == null ? ZERO : new BigDecimal(String.valueOf(v)); }
    private static String str(Object v) { return v == null ? null : String.valueOf(v); }
    private static LocalDate ld(Object v) { return v == null ? null : (v instanceof LocalDate l ? l : ((Date) v).toLocalDate()); }
    private static BigDecimal q(BigDecimal v) { return v == null ? null : v.setScale(10, RoundingMode.HALF_UP); }
    private static BigDecimal ratio(BigDecimal a, BigDecimal b) { return a.divide(b, MC).subtract(BigDecimal.ONE); }
    private static BizException bad(String code, String detail) {
        String d = detail == null ? "" : detail.trim();
        String message = switch (code) {
            case "EVAL_V2_ACCOUNT_ID_REQUIRED" -> "需要提供交易账户编号。";
            case "EVAL_V2_ACCOUNT_NOT_FOUND" -> "找不到交易账户：" + d;
            case "EVAL_V2_NO_FILLS" -> "账户没有成交记录，无法计算组合评价：" + d;
            case "EVAL_V2_FROM_BEFORE_FIRST_FILL" -> "评价开始日不能早于首笔成交日。";
            case "EVAL_V2_TO_BEFORE_FROM" -> "评价结束日不能早于评价开始日：" + d;
            case "EVAL_V2_NO_PREVIOUS_TRADING_DATE" -> "评价开始日 " + d + " 没有上一个交易日，无法建立期初权益。";
            case "EVAL_V2_CALENDAR_GAP" -> "评价日期范围无效：开始日、结束日与期初日都必须是交易日。";
            case "EVAL_V2_BENCHMARK_NOT_FOUND" -> "找不到基准指数：" + d;
            case "EVAL_V2_IN_PERIOD_CAPITAL_FLOW_UNSUPPORTED" -> "评价期内存在暂不支持的追加或转出资金记录：" + d;
            case "EVAL_V2_BAD_DATE" -> "日期格式不正确：" + d + "；请使用 yyyy-MM-dd。";
            default -> "组合评价参数无效，请检查账户与日期范围。" + (d.isBlank() ? "" : "（" + d + "）");
        };
        return new BizException(BizErrorCode.BIZ_ERROR, message);
    }

    private static String fromClampNote(LocalDate requested, LocalDate effective) {
        return "评价开始日 " + requested + " 早于首笔成交日 " + effective + "，已自动从 " + effective + " 开始评价。";
    }

    public Map<String, Object> evaluate(String accountId, String fromDateStr, String toDateStr, String benchmarkCode, BigDecimal riskFreeRate) {
        if (accountId == null || accountId.isBlank()) throw bad("EVAL_V2_ACCOUNT_ID_REQUIRED", null);
        String acc = accountId.trim();
        Map<String, Object> account = repo.findAccount(acc);
        if (account == null) throw bad("EVAL_V2_ACCOUNT_NOT_FOUND", acc);
        LocalDate firstFill = repo.firstFillDate(acc);
        LocalDate lastFill = repo.lastFillDate(acc);
        if (firstFill == null || lastFill == null) throw bad("EVAL_V2_NO_FILLS", acc);
        LocalDate requestedFrom = fromDateStr == null || fromDateStr.isBlank() ? firstFill : parse(fromDateStr, "开始日");
        LocalDate to = toDateStr == null || toDateStr.isBlank() ? lastFill : parse(toDateStr, "结束日");
        boolean fromClamped = requestedFrom.isBefore(firstFill);
        LocalDate from = fromClamped ? firstFill : requestedFrom;
        if (to.isBefore(from)) throw bad("EVAL_V2_TO_BEFORE_FROM", from + ".." + to);
        LocalDate opening = repo.previousTradingDate(from);
        if (opening == null) throw bad("EVAL_V2_NO_PREVIOUS_TRADING_DATE", from.toString());
        List<LocalDate> dates = repo.tradingDates(firstFill.isBefore(opening) ? firstFill : opening, to);
        if (!dates.contains(opening) || !dates.contains(from) || dates.get(dates.size() - 1).isBefore(to)) {
            throw bad("EVAL_V2_CALENDAR_GAP", "opening/from/to must be open trading days");
        }
        String benchCode = benchmarkCode == null || benchmarkCode.isBlank() ? "IDX-000300" : benchmarkCode.trim();
        Map<String, Object> bench = repo.findBenchmark(benchCode);
        if (bench == null) throw bad("EVAL_V2_BENCHMARK_NOT_FOUND", benchCode);
        String indexCode = str(bench.get("index_code"));

        List<Map<String, Object>> fills = repo.listFills(acc, to);
        Set<String> codes = new LinkedHashSet<>();
        for (Map<String, Object> f : fills) codes.add(str(f.get("code")));
        Map<String, BigDecimal> closes = repo.dailyCloses(codes, dates.get(0), to);
        // A held stock may be suspended (no daily bar). Carry its last close known on/before the
        // valuation date as a suspension mark; never use a later close (no future data).
        Map<String, BigDecimal> lastKnownClose = new LinkedHashMap<>(repo.latestClosesOnOrBefore(codes, dates.get(0)));

        Map<LocalDate, List<Map<String, Object>>> fillsByDate = new LinkedHashMap<>();
        for (Map<String, Object> f : fills) fillsByDate.computeIfAbsent(ld(f.get("trade_date")), k -> new ArrayList<>()).add(f);
        BigDecimal cash = dec(account.get("initial_cash"));
        Map<String, Long> positions = new LinkedHashMap<>();
        Map<LocalDate, BigDecimal> equityByDate = new LinkedHashMap<>();
        Map<LocalDate, BigDecimal> cashByDate = new LinkedHashMap<>();
        Map<LocalDate, BigDecimal> valueByDate = new LinkedHashMap<>();
        List<String> missingClose = new ArrayList<>();
        List<String> carriedForward = new ArrayList<>();
        Integer negativeQtyCount = null;
        for (LocalDate date : dates) {
            for (Map<String, Object> f : fillsByDate.getOrDefault(date, List.of())) {
                String code = str(f.get("code"));
                long qty = Long.parseLong(str(f.get("qty")));
                BigDecimal amt = dec(f.get("amount"));
                BigDecimal fee = dec(f.get("commission")).add(dec(f.get("stamp_duty"))).add(dec(f.get("transfer_fee")));
                if ("BUY".equals(str(f.get("side")))) {
                    cash = cash.subtract(amt).subtract(fee);
                    positions.merge(code, qty, Long::sum);
                } else if ("SELL".equals(str(f.get("side")))) {
                    cash = cash.add(amt).subtract(fee);
                    positions.merge(code, -qty, Long::sum);
                }
            }
            BigDecimal mv = ZERO;
            for (Map.Entry<String, Long> e : positions.entrySet()) {
                if (e.getValue() == 0L) continue;
                if (e.getValue() < 0) negativeQtyCount = (negativeQtyCount == null ? 0 : negativeQtyCount) + 1;
                BigDecimal c = closes.get(e.getKey() + "|" + date);
                if (c != null) {
                    lastKnownClose.put(e.getKey(), c);
                } else {
                    c = lastKnownClose.get(e.getKey());
                    if (c != null) carriedForward.add(date + ":" + e.getKey());
                }
                if (c == null) { missingClose.add(date + ":" + e.getKey()); continue; }
                mv = mv.add(c.multiply(BigDecimal.valueOf(e.getValue())));
            }
            equityByDate.put(date, cash.add(mv));
            cashByDate.put(date, cash);
            valueByDate.put(date, mv);
        }
        boolean missingPrices = !missingClose.isEmpty();
        if (missingPrices || (negativeQtyCount != null)) {
            List<String> warnings = new ArrayList<>();
            if (fromClamped) warnings.add("FROM_DATE_CLAMPED_TO_FIRST_FILL");
            if (missingPrices) warnings.add("MISSING_CLOSE_FOR_HELD_POSITION");
            if (negativeQtyCount != null) warnings.add("NEGATIVE_POSITION_SEEN");
            Map<String, Object> out = base(acc, from, to, opening, dates, benchCode, bench, account, cash, equityByDate, cashByDate, valueByDate, fills, missingClose, warnings);
            addRequestedFrom(out, requestedFrom, from, fromClamped);
            return out;
        }

        Map<LocalDate, BigDecimal> index = repo.indexCloses(indexCode, opening, to);
        List<BigDecimal> rets = new ArrayList<>();
        List<BigDecimal> bRets = new ArrayList<>();
        List<Map<String, Object>> daily = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        if (fromClamped) warnings.add(0, "FROM_DATE_CLAMPED_TO_FIRST_FILL");
        if (!carriedForward.isEmpty()) warnings.add("SUSPENDED_CLOSE_CARRIED_FORWARD");
        int fromIdx = dates.indexOf(from);
        int benchMissing = 0;
        for (int i = fromIdx; i < dates.size(); i++) {
            LocalDate date = dates.get(i);
            LocalDate prev = dates.get(i - 1);
            BigDecimal r = ratio(equityByDate.get(date), equityByDate.get(prev));
            BigDecimal bc = index.get(date), bPrev = index.get(prev);
            BigDecimal br = null;
            if (bc == null || bPrev == null || bPrev.signum() <= 0) benchMissing++;
            else br = ratio(bc, bPrev);
            rets.add(r);
            if (br != null) bRets.add(br);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("date", date.toString());
            row.put("equity", q(equityByDate.get(date)));
            row.put("cash", q(cashByDate.get(date)));
            row.put("positionValue", q(valueByDate.get(date)));
            row.put("dailyReturn", q(r));
            row.put("benchmarkClose", bc);
            row.put("benchmarkDailyReturn", q(br));
            row.put("excessReturn", br == null ? null : q(r.subtract(br)));
            daily.add(row);
        }
        if (benchMissing > 0) warnings.add("BENCHMARK_DAYS_MISSING_" + benchMissing);
        List<Map<String, Object>> caps = capitalFlowView(acc, from, to, dec(account.get("initial_cash")));
        for (Map<String, Object> cf : caps) if ("IN_PERIOD_CAPITAL_FLOW_UNSUPPORTED".equals(cf.get("treatment"))) {
            throw bad("EVAL_V2_IN_PERIOD_CAPITAL_FLOW_UNSUPPORTED", str(cf.get("entryDate")) + " " + str(cf.get("voucherNo")));
        }
        EvaluationV2Calculator.Result cr = EvaluationV2Calculator.calculate(rets, bRets, riskFreeRate);
        warnings.addAll(cr.warnings());
        BigDecimal endEquity = equityByDate.get(to);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("standard", STANDARD);
        out.put("schemaVersion", SCHEMA_VERSION);
        out.put("reportType", "PORTFOLIO_RISK_RETURN_V2");
        out.put("status", "OK");
        out.put("accountId", acc);
        out.put("asOfDate", to.toString());
        out.put("fromDate", from.toString());
        out.put("toDate", to.toString());
        addRequestedFrom(out, requestedFrom, from, fromClamped);
        out.put("openingDate", opening.toString());
        out.put("sampleDays", rets.size());
        out.put("benchmark", benchmarkView(benchCode, bench, indexCode));
        out.put("assumptions", assumptions(riskFreeRate));
        out.put("opening", openingView(equityByDate.get(opening), opening));
        Map<String, Object> closing = new LinkedHashMap<>();
        closing.put("equity", q(endEquity));
        closing.put("cash", q(cashByDate.get(to)));
        closing.put("positionValue", q(valueByDate.get(to)));
        out.put("closing", closing);
        out.put("metrics", cr.metrics());
        out.put("dataQuality", dataQuality(account, acc, to, lastFill, fills, dates, missingClose, carriedForward, benchMissing, rets.size(), cashByDate.get(to)));
        out.put("capitalFlows", caps);
        out.put("warnings", warnings);
        out.put("daily", daily);
        return out;
    }

    private static void addRequestedFrom(Map<String, Object> out, LocalDate requestedFrom, LocalDate effectiveFrom, boolean fromClamped) {
        out.put("requestedFromDate", requestedFrom.toString());
        out.put("fromDateClamped", fromClamped);
        out.put("fromDateClampNote", fromClamped ? fromClampNote(requestedFrom, effectiveFrom) : null);
    }

    private static LocalDate parse(String s, String field) {
        try { return LocalDate.parse(s.trim()); } catch (Exception e) { throw bad("EVAL_V2_BAD_DATE", field + "=" + s); }
    }

    private Map<String, Object> base(String acc, LocalDate from, LocalDate to, LocalDate opening, List<LocalDate> dates, String benchCode, Map<String, Object> bench, Map<String, Object> account, BigDecimal computedCash, Map<LocalDate, BigDecimal> eq, Map<LocalDate, BigDecimal> cashByDate, Map<LocalDate, BigDecimal> valueByDate, List<Map<String, Object>> fills, List<String> missingClose, List<String> warnings) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("standard", STANDARD); out.put("schemaVersion", SCHEMA_VERSION); out.put("reportType", "PORTFOLIO_RISK_RETURN_V2");
        out.put("status", "INSUFFICIENT_DATA"); out.put("accountId", acc); out.put("asOfDate", to.toString()); out.put("fromDate", from.toString()); out.put("toDate", to.toString());
        out.put("openingDate", opening.toString()); out.put("sampleDays", 0); out.put("metrics", null);
        out.put("benchmark", benchmarkView(benchCode, bench, str(bench.get("index_code"))));
        out.put("warnings", warnings);
        Map<String, Object> dq = new LinkedHashMap<>(); dq.put("fillCount", fills.size()); dq.put("missingCloseCount", missingClose.size()); dq.put("missingCloseExamples", missingClose.subList(0, Math.min(20, missingClose.size()))); dq.put("computedCash", q(computedCash)); out.put("dataQuality", dq);
        return out;
    }

    private Map<String, Object> benchmarkView(String code, Map<String, Object> bench, String indexCode) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("benchmarkCode", code); b.put("indexCode", indexCode); b.put("benchmarkType", str(bench.get("benchmark_type"))); b.put("methodVersion", str(bench.get("method_version")));
        return b;
    }
    private Map<String, Object> assumptions(BigDecimal rf) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("returnBasis", "DAILY_TWR_END_OF_DAY_CLOSE");
        a.put("annualizationDays", 252);
        a.put("riskFreeRateAnnual", rf == null ? BigDecimal.ZERO : rf);
        a.put("drawdownSign", "POSITIVE_MAGNITUDE");
        a.put("downsideThreshold", "ZERO_DAILY_RETURN");
        a.put("maxDrawdownDurationUnit", "TRADING_DAYS_FROM_PEAK_TO_RECOVERY_OR_END");
        a.put("capitalInjectionTreatment", "PRE_PERIOD_INJECTION_IN_OPENING_EQUITY_NOT_RETURN");
        a.put("suspensionPriceTreatment", "CARRY_LAST_AVAILABLE_CLOSE_NO_FUTURE_DATA");
        return a;
    }
    private Map<String, Object> openingView(BigDecimal eq, LocalDate opening) {
        Map<String, Object> o = new LinkedHashMap<>(); o.put("date", opening.toString()); o.put("equity", q(eq)); return o;
    }
    private Map<String, Object> dataQuality(Map<String, Object> account, String acc, LocalDate to, LocalDate lastFill, List<Map<String, Object>> fills, List<LocalDate> dates, List<String> missingClose, List<String> carriedForward, int benchMissing, int sampleDays, BigDecimal computedCash) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("fillCount", fills.size());
        d.put("sampleDays", sampleDays);
        d.put("priceMissingCount", missingClose.size());
        d.put("missingCloseCount", missingClose.size());
        d.put("carriedForwardCloseCount", carriedForward.size());
        d.put("carriedForwardCloseExamples", carriedForward.subList(0, Math.min(20, carriedForward.size())));
        d.put("benchmarkMissingCount", benchMissing);
        d.put("computedCash", q(computedCash));
        d.put("accountCash", dec(account.get("cash_total")));
        if (to.equals(lastFill)) d.put("cashReconciles", q(computedCash).compareTo(dec(account.get("cash_total"))) == 0);
        else d.put("cashReconciles", null);
        d.put("cashReconcileNote", to.equals(lastFill) ? "computed ending cash vs trade_account.cash_total" : "toDate is not the latest fill date; not compared");
        return d;
    }
    private List<Map<String, Object>> capitalFlowView(String acc, LocalDate from, LocalDate to, BigDecimal initialCash) {
        List<Map<String, Object>> raw = repo.capitalFlows(acc, to);
        // Existing accounts may already have their full paid-in capital recorded as contributions (e.g. a prior-period
        // injection re-dated inside this research window). If all recorded contributions sum to trade_account.initial_cash,
        // they are the opening capital basis already used by cash=initial_cash and must not be treated as a new flow.
        BigDecimal allContributions = ZERO;
        for (Map<String, Object> rr : repo.capitalFlows(acc, LocalDate.of(9999, 12, 31))) allContributions = allContributions.add(dec(rr.get("amount")));
        boolean capitalInInitialCash = allContributions.signum() > 0 && allContributions.compareTo(initialCash) == 0;
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> f : raw) {
            LocalDate day = ld(f.get("entry_date"));
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("entryDate", day.toString()); x.put("voucherNo", str(f.get("voucher_no"))); x.put("entryId", str(f.get("entry_id")));
            x.put("subjectCode", str(f.get("subject_code"))); x.put("amount", dec(f.get("amount")));
            x.put("description", str(f.get("description")));
            String desc = str(f.get("description"));
            String treatment;
            if (desc != null && desc.contains("期初资金")) treatment = "OPENING_CAPITAL_NOT_NEW_FLOW";
            else if (day.isBefore(from)) treatment = "PRE_PERIOD_OPENING_CAPITAL_NOT_RETURN";
            else if (capitalInInitialCash) treatment = "CAPITAL_ALREADY_IN_INITIAL_CASH_NOT_NEW_FLOW";
            else treatment = "IN_PERIOD_CAPITAL_FLOW_UNSUPPORTED";
            x.put("treatment", treatment);
            out.add(x);
        }
        return out;
    }
}
