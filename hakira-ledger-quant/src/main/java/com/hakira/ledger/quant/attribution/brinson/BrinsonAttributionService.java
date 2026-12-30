package com.hakira.ledger.quant.attribution.brinson;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PHASE3-12 Brinson attribution (read-only diagnostic).
 * Portfolio weights = actual positions at previous close + cash; benchmark = INTERNAL 50/50 industry equal-weight policy benchmark.
 * Industry membership is the static quant_industry_member research pool (as_of 2026-12-23) and is explicitly repeated as a warning.
 */
@Service
@RequiredArgsConstructor
public class BrinsonAttributionService {
    public static final String STANDARD = "BRINSON_ATTRIBUTION_V1";
    public static final String SCHEMA = "r3-brinson-attr-v1";
    public static final String MED = "SW21-MED";
    public static final String BANK = "SW21-BANK";
    public static final String SEMI = "SW21-SEMI";
    public static final String IT_SERV = "SW21-IT-SERV";
    public static final String BENCHMARK_INTERNAL_EW_50_50 = "INTERNAL_EW_50_50";
    public static final String BENCHMARK_INTERNAL_EW_MED_SEMI_50_50 = "INTERNAL_EW_MED_SEMI_50_50";
    public static final String BENCHMARK_INTERNAL_EW_IT_SERV_100 = "INTERNAL_EW_IT_SERV_100";
    public static final String CASH = "CASH";
    public static final String UNCLASSIFIED = "UNCLASSIFIED";
    private static final MathContext MC = MathContext.DECIMAL128;
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final BigDecimal ONE = BigDecimal.ONE;
    private static final BigDecimal HALF = new BigDecimal("0.5");
    private static final List<String> BENCHMARK_INDUSTRIES_MED_BANK = List.of(MED, BANK);
    private static final List<String> BENCHMARK_INDUSTRIES_MED_SEMI = List.of(MED, SEMI);
    private static final List<String> BENCHMARK_INDUSTRIES_IT_SERV = List.of(IT_SERV);
    private final BrinsonAttributionRepository repo;

    private record Bar(BigDecimal close, BigDecimal preClose, String tradeStatus) {}
    private record Fill(String code, String side, long qty, BigDecimal amount, BigDecimal fee) {}
    private static final class Acc {
        BigDecimal allocation = ZERO, selection = ZERO, interaction = ZERO, total = ZERO, sumWp = ZERO, sumWb = ZERO;
        int days;
    }

    private static BigDecimal dec(Object v) { return v == null ? null : new BigDecimal(String.valueOf(v)); }
    private static String str(Object v) { return v == null ? null : String.valueOf(v); }
    private static LocalDate ld(Object v) { return v == null ? null : (v instanceof LocalDate l ? l : ((Date) v).toLocalDate()); }
    private static BigDecimal rd(BigDecimal v) { return v == null ? null : v.setScale(10, RoundingMode.HALF_UP); }
    private static BigDecimal add(BigDecimal a, BigDecimal b) { return a.add(b, MC); }
    private static BigDecimal sub(BigDecimal a, BigDecimal b) { return a.subtract(b, MC); }
    private static BigDecimal mul(BigDecimal a, BigDecimal b) { return a.multiply(b, MC); }
    private static BigDecimal div(BigDecimal a, BigDecimal b) { return a.divide(b, MC); }

    private static String industryName(String code) {
        return switch (code) { case MED -> "医药"; case BANK -> "银行"; case IT_SERV -> "IT服务"; case CASH -> "现金"; case UNCLASSIFIED -> "未分类"; default -> code; };
    }

    private static BizException bad(String code, String detail) {
        String d = detail == null ? "" : detail.trim();
        String message = switch (code) {
            case "BRINSON_ACCOUNT_ID_REQUIRED" -> "归因评价需要提供交易账户编号。";
            case "BRINSON_ACCOUNT_NOT_FOUND" -> "找不到交易账户：" + d;
            case "BRINSON_NO_FILLS" -> "账户没有成交记录，无法计算归因：" + d;
            case "BRINSON_FROM_BEFORE_FIRST_FILL" -> "归因开始日不能早于首笔成交日。";
            case "BRINSON_TO_BEFORE_FROM" -> "归因结束日不能早于开始日：" + d;
            case "BRINSON_DATE_NOT_TRADING_DAY" -> "归因起止日期必须是交易日：" + d;
            case "BRINSON_UNKNOWN_BENCHMARK" -> "不支持的归因基准：" + d;
            case "BRINSON_INVALID_DATE" -> "日期格式不正确：" + d + "；请使用 yyyy-MM-dd。";
            default -> "归因评价参数无效，请检查账户、日期和基准。" + (d.isBlank() ? "" : "（" + d + "）");
        };
        return new BizException(BizErrorCode.BIZ_ERROR, message);
    }

    private static LocalDate parseDate(String raw, String field, LocalDate fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try { return LocalDate.parse(raw.trim()); } catch (Exception e) { throw bad("BRINSON_INVALID_DATE", field + "=" + raw); }
    }

    public Map<String, Object> evaluate(String accountId, String fromRaw, String toRaw) {
        return evaluate(accountId, fromRaw, toRaw, null);
    }

    public Map<String, Object> evaluate(String accountId, String fromRaw, String toRaw, String benchmarkCode) {
        if (accountId == null || accountId.isBlank()) throw bad("BRINSON_ACCOUNT_ID_REQUIRED", null);
        String acc = accountId.trim();
        Map<String, Object> account = repo.findAccount(acc);
        if (account == null) throw bad("BRINSON_ACCOUNT_NOT_FOUND", acc);
        LocalDate firstFill = repo.firstFillDate(acc), lastFill = repo.lastFillDate(acc);
        if (firstFill == null || lastFill == null) throw bad("BRINSON_NO_FILLS", acc);
        LocalDate requestedFrom = parseDate(fromRaw, "fromDate", firstFill);
        LocalDate to = parseDate(toRaw, "toDate", lastFill);
        boolean fromClamped = requestedFrom.isBefore(firstFill);
        LocalDate from = fromClamped ? firstFill : requestedFrom;
        if (to.isBefore(from)) throw bad("BRINSON_TO_BEFORE_FROM", from + ".." + to);
        List<LocalDate> dates = repo.tradingDates(firstFill, to);
        if (dates.isEmpty() || !dates.contains(from) || !dates.contains(to)) {
            throw bad("BRINSON_DATE_NOT_TRADING_DAY", "from=" + from + ", to=" + to);
        }
        String bench = benchmarkCode == null || benchmarkCode.isBlank() ? BENCHMARK_INTERNAL_EW_50_50 : benchmarkCode.trim();
        boolean medSemi = BENCHMARK_INTERNAL_EW_MED_SEMI_50_50.equals(bench);
        boolean itServ = BENCHMARK_INTERNAL_EW_IT_SERV_100.equals(bench);
        if (!medSemi && !itServ && !BENCHMARK_INTERNAL_EW_50_50.equals(bench)) throw bad("BRINSON_UNKNOWN_BENCHMARK", bench);
        List<String> benchmarkIndustries = itServ ? BENCHMARK_INDUSTRIES_IT_SERV : medSemi ? BENCHMARK_INDUSTRIES_MED_SEMI : BENCHMARK_INDUSTRIES_MED_BANK;
        List<Map<String, Object>> memberRows = itServ ? repo.industryMembersItService() : medSemi ? repo.industryMembersMedSemi() : repo.industryMembers();
        Map<String, BigDecimal> benchmarkWeights = new LinkedHashMap<>();
        for (String ind : benchmarkIndustries) benchmarkWeights.put(ind, itServ ? ONE : HALF);
        boolean extendedPriceFallback = medSemi || itServ;
        Map<String, String> industryByCode = new LinkedHashMap<>();
        Map<String, List<String>> membersByIndustry = new LinkedHashMap<>();
        for (String ind : benchmarkIndustries) membersByIndustry.put(ind, new ArrayList<>());
        for (Map<String, Object> r : memberRows) {
            String code = str(r.get("code")), ic = str(r.get("industryCode"));
            if (code == null || ic == null || industryByCode.containsKey(code)) continue;
            industryByCode.put(code, ic);
            membersByIndustry.computeIfAbsent(ic, k -> new ArrayList<>()).add(code);
        }
        List<Map<String, Object>> fillRows = repo.listFills(acc, to);
        Map<LocalDate, List<Fill>> fillsByDate = new LinkedHashMap<>();
        Set<String> codes = new LinkedHashSet<>(industryByCode.keySet());
        for (Map<String, Object> r : fillRows) {
            String code = str(r.get("code")); codes.add(code);
            BigDecimal fee = add(add(dec(r.get("commission")) == null ? ZERO : dec(r.get("commission")), dec(r.get("stamp_duty")) == null ? ZERO : dec(r.get("stamp_duty"))),
                    dec(r.get("transfer_fee")) == null ? ZERO : dec(r.get("transfer_fee")));
            Fill f = new Fill(code, str(r.get("side")), Long.parseLong(str(r.get("qty"))), dec(r.get("amount")), fee);
            fillsByDate.computeIfAbsent(ld(r.get("trade_date")), k -> new ArrayList<>()).add(f);
        }
        Map<String, Map<LocalDate, Bar>> bars = new LinkedHashMap<>();
        for (Map<String, Object> r : repo.dailyBars(codes, dates.get(0), to)) {
            bars.computeIfAbsent(str(r.get("code")), k -> new LinkedHashMap<>()).put(ld(r.get("trade_date")),
                    new Bar(dec(r.get("close")), dec(r.get("pre_close")), str(r.get("trade_status"))));
        }
        BigDecimal cash = dec(account.get("initial_cash"));
        Map<String, Long> qty = new LinkedHashMap<>();
        List<Map<String, Object>> daily = new ArrayList<>();
        List<BrinsonAttributionCalculator.DayResult> dailyRes = new ArrayList<>();
        List<Map<String, Object>> skipped = new ArrayList<>();
        Set<String> seenSectors = new LinkedHashSet<>();
        BigDecimal minWeightSum = null, maxWeightSum = null;
        LocalDate effectiveFrom = null, effectiveTo = null;
        int usedDays = 0;
        Map<String, BigDecimal> previousClose = new LinkedHashMap<>();
        Set<String> carriedForward = new LinkedHashSet<>();
        Set<String> preCloseFallback = new LinkedHashSet<>();
        for (LocalDate date : dates) {
            boolean compute = !date.isBefore(from);
            boolean skip = false; String skipReason = null;
            BigDecimal openingEquity = null, cashWeight = null;
            List<BrinsonAttributionCalculator.SectorResult> sectorResults = null;
            BrinsonAttributionCalculator.DayResult dr = null;
            Map<String, Object> dayJson = null;
            if (compute) {
                List<String> missing = new ArrayList<>();
                Map<String, BigDecimal> preValue = new LinkedHashMap<>(), endValue = new LinkedHashMap<>();
                for (Map.Entry<String, Long> e : qty.entrySet()) {
                    if (e.getValue() == null || e.getValue() == 0) continue;
                    String code = e.getKey(); Map<LocalDate, Bar> bm = bars.getOrDefault(code, Map.of()); Bar b = bm.get(date);
                    BigDecimal close = null, preClose = null;
                    boolean noUsableBar = b == null || b.close() == null || b.close().signum() <= 0 || "SUSPENDED".equals(b.tradeStatus());
                    if (noUsableBar) {
                        if (extendedPriceFallback) {
                            close = previousClose.get(code);
                            if (close != null && close.signum() > 0) { preClose = close; carriedForward.add(date + ":" + code); }
                        }
                        if (close == null) { missing.add(code); continue; }
                    } else {
                        close = b.close(); preClose = b.preClose();
                        if (preClose == null || preClose.signum() <= 0) {
                            if (extendedPriceFallback) {
                                preClose = previousClose.get(code);
                                if (preClose != null && preClose.signum() > 0) preCloseFallback.add(date + ":" + code);
                            }
                            if (preClose == null || preClose.signum() <= 0) { missing.add(code); continue; }
                        }
                    }
                    String ind = industryByCode.getOrDefault(code, UNCLASSIFIED);
                    preValue.merge(ind, preClose.multiply(BigDecimal.valueOf(e.getValue()), MC), (a, c) -> a.add(c, MC));
                    endValue.merge(ind, close.multiply(BigDecimal.valueOf(e.getValue()), MC), (a, c) -> a.add(c, MC));
                }
                if (!missing.isEmpty()) { skip = true; skipReason = "MISSING_OR_INVALID_PRICE:" + String.join(",", missing); }
                BigDecimal preTotal = ZERO; for (BigDecimal v : preValue.values()) preTotal = add(preTotal, v);
                openingEquity = add(cash, preTotal);
                if (!skip && openingEquity.signum() <= 0) { skip = true; skipReason = "NON_POSITIVE_OPENING_EQUITY"; }
                if (!skip && qty.values().stream().noneMatch(q -> q != null && q != 0)) {
                    skip = true; skipReason = "NO_OPENING_HOLDINGS_FIRST_DAY_EXCLUDED";
                }
                if (!skip) {
                    Map<String, BigDecimal> wp = new LinkedHashMap<>(), rp = new LinkedHashMap<>(), wb = new LinkedHashMap<>(), rb = new LinkedHashMap<>();
                    for (String ind : benchmarkIndustries) {
                        BigDecimal pre = preValue.getOrDefault(ind, ZERO), end = endValue.getOrDefault(ind, ZERO);
                        wp.put(ind, div(pre, openingEquity)); rp.put(ind, pre.signum() == 0 ? ZERO : div(end, pre).subtract(ONE, MC));
                        wb.put(ind, benchmarkWeights.get(ind));
                        BigDecimal sumRet = ZERO; int n = 0;
                        for (String c : membersByIndustry.getOrDefault(ind, List.of())) {
                            Bar b = bars.getOrDefault(c, Map.of()).get(date);
                            if (b == null || b.close() == null || b.close().signum() <= 0 || "SUSPENDED".equals(b.tradeStatus())) continue;
                            BigDecimal memberPre = b.preClose();
                            if (memberPre == null || memberPre.signum() <= 0) {
                                if (extendedPriceFallback) {
                                    memberPre = previousClose.get(c);
                                    if (memberPre != null && memberPre.signum() > 0) preCloseFallback.add(date + ":" + c);
                                }
                                if (memberPre == null || memberPre.signum() <= 0) continue;
                            }
                            sumRet = add(sumRet, div(b.close(), memberPre).subtract(ONE, MC)); n++;
                        }
                        if (n == 0) { skip = true; skipReason = "BENCHMARK_MEMBER_RETURN_MISSING:" + ind; break; }
                        rb.put(ind, div(sumRet, BigDecimal.valueOf(n)));
                    }
                    if (!skip) {
                        wp.put(CASH, div(cash, openingEquity)); rp.put(CASH, ZERO); wb.put(CASH, ZERO); rb.put(CASH, ZERO);
                        if (preValue.containsKey(UNCLASSIFIED)) {
                            BigDecimal pre = preValue.get(UNCLASSIFIED), end = endValue.get(UNCLASSIFIED);
                            wp.put(UNCLASSIFIED, div(pre, openingEquity)); rp.put(UNCLASSIFIED, pre.signum() == 0 ? ZERO : div(end, pre).subtract(ONE, MC));
                            wb.put(UNCLASSIFIED, ZERO); rb.put(UNCLASSIFIED, ZERO);
                        }
                        BigDecimal ws = ZERO; for (BigDecimal w : wp.values()) ws = add(ws, w);
                        if (minWeightSum == null || ws.compareTo(minWeightSum) < 0) minWeightSum = ws;
                        if (maxWeightSum == null || ws.compareTo(maxWeightSum) > 0) maxWeightSum = ws;
                        dr = BrinsonAttributionCalculator.calculate(date, wp, rp, wb, rb);
                        dailyRes.add(dr);
                        for (BrinsonAttributionCalculator.SectorResult sr : dr.sectors()) seenSectors.add(sr.sectorCode());
                        cashWeight = wp.get(CASH);
                        if (effectiveFrom == null) effectiveFrom = date; effectiveTo = date; usedDays++;
                    }
                }
            }
            if (compute && skip) {
                Map<String, Object> s = new LinkedHashMap<>(); s.put("date", date.toString()); s.put("reason", skipReason); skipped.add(s);
            }
            if (!skip && dr != null) {
                dayJson = dailyToMap(dr, openingEquity, cashWeight); daily.add(dayJson);
            }
            // apply today's fills AFTER computing the opening-weighted daily attribution
            for (Fill f : fillsByDate.getOrDefault(date, List.of())) {
                long q = f.qty();
                if ("BUY".equals(f.side())) { qty.merge(f.code(), q, Long::sum); cash = cash.subtract(f.amount(), MC).subtract(f.fee(), MC); }
                else if ("SELL".equals(f.side())) { qty.merge(f.code(), -q, Long::sum); cash = cash.add(f.amount(), MC).subtract(f.fee(), MC); }
            }
            if (extendedPriceFallback) {
                for (Map.Entry<String, Map<LocalDate, Bar>> be : bars.entrySet()) {
                    Bar bb = be.getValue().get(date);
                    if (bb != null && bb.close() != null && bb.close().signum() > 0) previousClose.put(be.getKey(), bb.close());
                }
            }
        }
        if (dailyRes.isEmpty()) {
            Map<String, Object> out = new LinkedHashMap<>(); out.put("standard", STANDARD); out.put("schemaVersion", SCHEMA); out.put("status", "INSUFFICIENT_DATA");
            out.put("accountId", acc); out.put("requestedFromDate", requestedFrom.toString()); out.put("requestedToDate", to.toString());
            if (fromClamped) { out.put("fromDateClamped", true); out.put("fromDateClampNote", "归因开始日 " + requestedFrom + " 早于首笔成交日 " + firstFill + "，已自动从 " + firstFill + " 开始归因。"); }
            out.put("asOfDate", to.toString()); out.put("usedDays", 0);
            List<String> earlyWarnings = new ArrayList<>(); earlyWarnings.add("NO_ATTRIBUTION_DAYS");
            if (fromClamped) earlyWarnings.add(0, "FROM_DATE_CLAMPED_TO_FIRST_FILL");
            out.put("warnings", earlyWarnings); return out;
        }
        Map<String, Acc> accBySector = new LinkedHashMap<>();
        BigDecimal sumAlloc = ZERO, sumSel = ZERO, sumInt = ZERO, sumExcess = ZERO, sumRp = ZERO, sumRb = ZERO;
        BigDecimal compP = ONE, compB = ONE;
        for (BrinsonAttributionCalculator.DayResult d : dailyRes) {
            sumAlloc = add(sumAlloc, d.allocationEffect()); sumSel = add(sumSel, d.selectionEffect()); sumInt = add(sumInt, d.interactionEffect()); sumExcess = add(sumExcess, d.excessReturn()); sumRp = add(sumRp, d.portfolioReturn()); sumRb = add(sumRb, d.benchmarkReturn());
            compP = compP.multiply(ONE.add(d.portfolioReturn(), MC), MC); compB = compB.multiply(ONE.add(d.benchmarkReturn(), MC), MC);
            for (BrinsonAttributionCalculator.SectorResult sr : d.sectors()) {
                Acc a = accBySector.computeIfAbsent(sr.sectorCode(), k -> new Acc());
                a.allocation = add(a.allocation, sr.allocation()); a.selection = add(a.selection, sr.selection()); a.interaction = add(a.interaction, sr.interaction()); a.total = add(a.total, sr.total());
                a.sumWp = add(a.sumWp, sr.portfolioWeight()); a.sumWb = add(a.sumWb, sr.benchmarkWeight()); a.days++;
            }
        }
        BigDecimal rpComp = compP.subtract(ONE, MC), rbComp = compB.subtract(ONE, MC);
        BigDecimal excessComp = sub(rpComp, rbComp);
        BigDecimal totalEffect = add(add(sumAlloc, sumSel), sumInt);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("usedDays", usedDays);
        summary.put("portfolioReturnCompounded", rd(rpComp));
        summary.put("benchmarkReturnCompounded", rd(rbComp));
        summary.put("excessReturnCompounded", rd(excessComp));
        summary.put("sumDailyPortfolioReturn", rd(sumRp));
        summary.put("sumDailyBenchmarkReturn", rd(sumRb));
        summary.put("sumDailyExcessReturn", rd(sumExcess));
        summary.put("allocationEffect", rd(sumAlloc));
        summary.put("selectionEffect", rd(sumSel));
        summary.put("interactionEffect", rd(sumInt));
        summary.put("totalEffect", rd(totalEffect));
        summary.put("linkingGap", rd(sub(excessComp, sumExcess)));
        Map<String, Object> meta = new LinkedHashMap<>();
        Map<String, Integer> benchmarkMemberCounts = new LinkedHashMap<>();
        for (String ind : benchmarkIndustries) benchmarkMemberCounts.put(ind, membersByIndustry.get(ind).size());
        meta.put("benchmarkCode", bench);
        meta.put("benchmarkName", itServ ? "内部IT服务 100% 行业等权研究基准（SW21-IT-SERV，108只，2026-12-29静态快照）" : medSemi ? "内部医药/半导体 50/50 行业等权政策基准" : "内部医药/银行 50/50 行业等权政策基准");
        meta.put("benchmarkType", itServ ? "INTERNAL_INDUSTRY_EW_IT_SERV_100" : medSemi ? "INTERNAL_INDUSTRY_EW_MED_SEMI_50_50" : "INTERNAL_INDUSTRY_EW_50_50"); meta.put("official", false); meta.put("investable", false);
        meta.put("methodVersion", itServ ? "INTERNAL_EW_IT_SERV_100_V1" : medSemi ? "INTERNAL_EW_MED_SEMI_50_50_V1" : "INTERNAL_EW_50_50_V1"); meta.put("benchmarkWeights", benchmarkWeights);
        meta.put("benchmarkReturnMethod", "equal-weight daily price return of members using close/pre_close-1; no costs; no dividends");
        meta.put("membershipSource", itServ ? "quant_industry_snapshot_member:IND-SW2021-20261229-da8ab1b1" : "quant_industry_member"); meta.put("membershipAsOf", str(repo.membershipAsOf()));
        if (itServ) { meta.put("membershipSnapshotId", "IND-SW2021-20261229-da8ab1b1"); }
        meta.put("benchmarkMemberCount", industryByCode.size());
        meta.put("benchmarkMemberCounts", benchmarkMemberCounts);
        List<Map<String, Object>> sectors = new ArrayList<>();
        for (String sc : seenSectors) {
            Acc a = accBySector.get(sc); if (a == null) continue;
            Map<String, Object> s = new LinkedHashMap<>(); s.put("industryCode", sc); s.put("industryName", industryName(sc));
            s.put("allocationEffect", rd(a.allocation)); s.put("selectionEffect", rd(a.selection)); s.put("interactionEffect", rd(a.interaction)); s.put("totalEffect", rd(a.total));
            s.put("averagePortfolioWeight", rd(div(a.sumWp, BigDecimal.valueOf(a.days))));
            s.put("averageBenchmarkWeight", rd(div(a.sumWb, BigDecimal.valueOf(a.days)))); s.put("days", a.days); sectors.add(s);
        }
        List<String> warnings = new ArrayList<>();
        if (fromClamped) warnings.add("FROM_DATE_CLAMPED_TO_FIRST_FILL");
        warnings.add("BENCHMARK_INTERNAL_NOT_OFFICIAL: " + bench + " 是内部政策基准，不是官方或可交易指数");
        if (itServ) {
            warnings.add("BENCHMARK_WEIGHTS_FIXED_IT_SERV_100: 基准为 SW21-IT-SERV 行业100%等权，按108只资格成员等权，并非自由流通市值权重");
            warnings.add("INDUSTRY_MEMBERSHIP_STATIC_IT_SERVICES: 使用已发布静态研究快照 IND-SW2021-20261229-da8ab1b1（108只，2026-12-29）用于全期，非逐日时点成员，早期日期可能含前视分类偏差");
        } else {
            warnings.add("BENCHMARK_WEIGHTS_FIXED_50_50: 按每日两行业各5万预算近似，固定50/50；并非自由流通市值权重");
            warnings.add("INDUSTRY_MEMBERSHIP_STATIC: 使用 quant_industry_member 静态研究池(asOf=" + repo.membershipAsOf() + ")用于全期，非逐日时点成员，早期日期可能含前视分类偏差");
        }
        warnings.add("BRINSON_RETURNS_GROSS_OF_FEES: 归因用价格/持仓毛收益，不含佣金/印花税/滑点；账户TWR另由EVAL_STD_V2提供");
        warnings.add("RETURN_USES_PRE_CLOSE: 行业基准用 close/pre_close-1 等权，未做分红复权");
        warnings.add("ARITHMETIC_DAILY_LINKING: 各效应为日度算术和，复利总超额与算术和间有 linkingGap");
        warnings.add("SHORT_SAMPLE_DIAGNOSTIC_ONLY: 仅 " + usedDays + " 个交易日，用于诊断，不构成预测或正式评估结论");
        if (!carriedForward.isEmpty()) warnings.add("SUSPENDED_CLOSE_CARRIED_FORWARD");
        if (!preCloseFallback.isEmpty()) warnings.add("PRE_CLOSE_FALLBACK_PRIOR_CLOSE");
        if (skipped.stream().anyMatch(s -> str(s.get("reason")).contains("NO_OPENING_HOLDINGS_FIRST_DAY"))) warnings.add("FIRST_DAY_EXCLUDED_NO_OPENING_HOLDINGS: 首日无前收持仓作为可归因组合权重，已跳过首日；详见 skippedDates");
        Map<String, Object> dataQuality = new LinkedHashMap<>();
        dataQuality.put("requestedFromDate", requestedFrom.toString()); dataQuality.put("requestedToDate", to.toString());
        dataQuality.put("usedFromDate", effectiveFrom == null ? null : effectiveFrom.toString()); dataQuality.put("usedToDate", effectiveTo == null ? null : effectiveTo.toString());
        dataQuality.put("daysRequested", dates.stream().filter(d -> !d.isBefore(from)).count()); dataQuality.put("daysUsed", usedDays); dataQuality.put("skippedDates", skipped);
        dataQuality.put("weightsMinSum", rd(minWeightSum)); dataQuality.put("weightsMaxSum", rd(maxWeightSum));
        dataQuality.put("benchmarkCode", bench);
        dataQuality.put("benchmarkMemberCoverage", benchmarkIndustries.stream().map(i -> String.valueOf(membersByIndustry.get(i).size())).collect(java.util.stream.Collectors.joining("+")));
        if (extendedPriceFallback) {
            dataQuality.put("carriedForwardCloseCount", carriedForward.size());
            dataQuality.put("carriedForwardCloseExamples", new ArrayList<>(carriedForward).subList(0, Math.min(20, carriedForward.size())));
            dataQuality.put("preCloseFallbackCount", preCloseFallback.size());
            dataQuality.put("preCloseFallbackExamples", new ArrayList<>(preCloseFallback).subList(0, Math.min(20, preCloseFallback.size())));
        }
        Boolean cashReconciles = null;
        if (to.equals(lastFill)) cashReconciles = cash.compareTo(dec(account.get("cash_total"))) == 0;
        dataQuality.put("computedCash", rd(cash)); dataQuality.put("cashReconciles", cashReconciles);
        Map<String, Object> method = new LinkedHashMap<>();
        method.put("model", "BRINSON_FACHLER"); method.put("weightBasis", "opening holdings at previous close + cash");
        method.put("allocation", "(wp_i - wb_i) * (Rb_i - Rb)"); method.put("selection", "wb_i * (Rp_i - Rb_i)"); method.put("interaction", "(wp_i - wb_i) * (Rp_i - Rb_i)");
        method.put("cashSector", "wp=cash weight, wb=0, Rp=0, Rb=0"); method.put("linking", "daily arithmetic sum; compounded totals reported separately");
        if (extendedPriceFallback) { method.put("suspensionPricePolicy", "CARRY_LAST_AVAILABLE_CLOSE_WITH_ZERO_RETURN_NO_FUTURE"); method.put("preCloseFallbackPolicy", "PRIOR_LAST_AVAILABLE_CLOSE_NO_FUTURE"); }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("standard", STANDARD); out.put("schemaVersion", SCHEMA); out.put("status", "OK");
        out.put("accountId", acc); out.put("requestedFromDate", requestedFrom.toString()); out.put("requestedToDate", to.toString()); out.put("asOfDate", to.toString());
        out.put("fromDate", from.toString()); out.put("fromDateClamped", fromClamped);
        if (fromClamped) out.put("fromDateClampNote", "归因开始日 " + requestedFrom + " 早于首笔成交日 " + firstFill + "，已自动从 " + firstFill + " 开始归因。");
        out.put("usedFromDate", effectiveFrom == null ? null : effectiveFrom.toString()); out.put("usedToDate", effectiveTo == null ? null : effectiveTo.toString());
        out.put("benchmark", meta); out.put("methodology", method); out.put("summary", summary); out.put("sectors", sectors); out.put("daily", daily);
        out.put("warnings", warnings); out.put("dataQuality", dataQuality); return out;
    }

    private static Map<String, Object> dailyToMap(BrinsonAttributionCalculator.DayResult dr, BigDecimal openingEquity, BigDecimal cashWeight) {
        Map<String, Object> d = new LinkedHashMap<>(); d.put("tradeDate", dr.date().toString());
        d.put("openingEquity", rd(openingEquity)); d.put("cashWeight", rd(cashWeight));
        d.put("portfolioReturn", rd(dr.portfolioReturn())); d.put("benchmarkReturn", rd(dr.benchmarkReturn())); d.put("excessReturn", rd(dr.excessReturn()));
        d.put("allocationEffect", rd(dr.allocationEffect())); d.put("selectionEffect", rd(dr.selectionEffect())); d.put("interactionEffect", rd(dr.interactionEffect())); d.put("totalEffect", rd(dr.totalEffect()));
        List<Map<String, Object>> ss = new ArrayList<>();
        for (BrinsonAttributionCalculator.SectorResult s : dr.sectors()) {
            Map<String, Object> sm = new LinkedHashMap<>(); sm.put("industryCode", s.sectorCode()); sm.put("industryName", industryName(s.sectorCode()));
            sm.put("portfolioWeight", rd(s.portfolioWeight())); sm.put("benchmarkWeight", rd(s.benchmarkWeight()));
            sm.put("portfolioReturn", rd(s.portfolioReturn())); sm.put("benchmarkReturn", rd(s.benchmarkReturn()));
            sm.put("allocationEffect", rd(s.allocation())); sm.put("selectionEffect", rd(s.selection())); sm.put("interactionEffect", rd(s.interaction())); sm.put("totalEffect", rd(s.total())); ss.add(sm);
        }
        d.put("sectors", ss); return d;
    }
}
