package com.hakira.ledger.quant.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.quant.dto.QuantDecisionCreateRequest;
import com.hakira.ledger.quant.dto.QuantDecisionReviewRequest;
import com.hakira.ledger.quant.mapper.QuantDecisionMapper;
import com.hakira.ledger.quant.mapper.QuantRuleMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE2-19 量化决策卡：从 rule run 生成 → 确认 → T+1 预览 → review（按 trade_order.strategy=decisionId 关联）→ 累计统计。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class QuantDecisionService {

    private static final Set<String> EXIT_REASONS = Set.of("TAKE_PROFIT_NET", "STOP_LOSS", "TIME_EXIT", "MANUAL");
    private static final Set<String> FOLLOW_UPS = Set.of("BULLISH", "HOLD", "BEARISH", "NO_ACTION");

    private final QuantDecisionMapper decisionMapper;
    private final QuantRuleMapper ruleMapper;
    private final QuantMetricService metricService;
    private final ObjectMapper objectMapper;

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> create(QuantDecisionCreateRequest req, String operator) {
        if (req == null || req.getRunId() == null || req.getRunId().isBlank()) throw new BizException(BizErrorCode.BIZ_ERROR, "runId 不能为空");
        Map<String, Object> run = ruleMapper.selectRun(req.getRunId().trim());
        if (run == null) throw new BizException(BizErrorCode.BIZ_ERROR, "策略运行不存在: " + req.getRunId());
        String accountId = req.getAccountId() == null ? "" : req.getAccountId().trim();
        if (accountId.isEmpty() || decisionMapper.countAccount(accountId) == 0) throw new BizException(BizErrorCode.BIZ_ERROR, "账户不存在: " + req.getAccountId());
        BigDecimal budget = req.getTotalBudget();
        if (budget == null || budget.signum() <= 0) throw new BizException(BizErrorCode.BIZ_ERROR, "totalBudget 必须 > 0");
        int maxItems = req.getMaxItems() == null ? 10 : req.getMaxItems();
        if (maxItems < 1 || maxItems > 100) throw new BizException(BizErrorCode.BIZ_ERROR, "maxItems 需在 1-100");

        List<Map<String, Object>> allResults = ruleMapper.listResults(String.valueOf(run.get("runId")));
        List<Map<String, Object>> picked = new ArrayList<>();
        for (Map<String, Object> r : allResults) {
            if (flag(r.get("triggered")) == 1) picked.add(r);
            if (picked.size() >= maxItems) break;
        }
        if (picked.isEmpty()) throw new BizException(BizErrorCode.BIZ_ERROR, "该 run 没有 triggered=1 的结果，无法生成决策");

        LocalDate decisionDate = dateOf(run.get("tradeDate"));
        List<String> codes = new ArrayList<>();
        for (Map<String, Object> r : picked) codes.add(String.valueOf(r.get("code")));
        Map<String, BigDecimal> closeByCode = new LinkedHashMap<>();
        for (Map<String, Object> r : decisionMapper.selectCloses(decisionDate, codes)) {
            closeByCode.put(String.valueOf(r.get("code")), dec(r.get("close")));
        }
        String decisionId = "QD-" + IdGeneratorUtil.getId();
        BigDecimal perWeight = new BigDecimal("0.95").divide(BigDecimal.valueOf(picked.size()), 4, RoundingMode.HALF_UP);
        // 设计：target_weight = min(1/N, 0.10)（单票最多 10%，N 少时多留现金）
        if (perWeight.compareTo(new BigDecimal("0.10")) > 0) perWeight = new BigDecimal("0.10");
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("decisionId", decisionId); d.put("accountId", accountId); d.put("decisionDate", decisionDate);
        d.put("dataCutoff", LocalDateTime.of(decisionDate, LocalTime.of(15, 0)));
        d.put("ruleId", run.get("ruleId")); d.put("ruleVersion", run.get("ruleVersion")); d.put("runId", run.get("runId"));
        d.put("totalBudget", budget.setScale(2, RoundingMode.HALF_UP)); d.put("maxItems", maxItems);
        d.put("exitPolicyJson", json(req.getExitPolicy() == null ? defaultExitPolicy() : req.getExitPolicy()));
        d.put("status", "DRAFT"); d.put("note", req.getNote());
        d.put("createdBy", operator == null ? "system" : operator);
        decisionMapper.insertDecision(d);

        for (Map<String, Object> r : picked) {
            String code = String.valueOf(r.get("code"));
            BigDecimal ref = closeByCode.get(code);
            if (ref == null) throw new BizException(BizErrorCode.BIZ_ERROR, "缺少参考价（" + code + " " + decisionDate + " 无收盘价）");
            BigDecimal targetAmount = budget.multiply(perWeight).setScale(2, RoundingMode.HALF_UP);
            int lot = 100;
            int qty = targetAmount.divide(ref.multiply(BigDecimal.valueOf(lot)), 0, RoundingMode.DOWN).intValue() * lot;
            Map<String, Object> it = new LinkedHashMap<>();
            it.put("decisionId", decisionId); it.put("code", code); it.put("name", r.get("name"));
            it.put("rankNo", r.get("rankNo")); it.put("score", r.get("score")); it.put("triggered", 1);
            it.put("targetWeight", perWeight); it.put("plannedQty", qty); it.put("referencePrice", ref);
            it.put("estimatedAmount", ref.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP));
            decisionMapper.insertItem(it);
        }
        log.info("量化决策卡已创建: {} run={} account={} items={} budget={}", decisionId, req.getRunId(), accountId, picked.size(), budget);
        return detail(decisionId);
    }

    public List<Map<String, Object>> list(String accountId, String dateStr, String status, Integer limit) {
        int lim = limit == null ? 20 : Math.min(Math.max(limit, 1), 100);
        String acc = accountId == null || accountId.isBlank() ? null : accountId.trim();
        LocalDate date = null;
        if (dateStr != null && !dateStr.isBlank()) { try { date = LocalDate.parse(dateStr.trim()); } catch (Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "date 格式应为 yyyy-MM-dd"); } }
        String st = status == null || status.isBlank() ? null : status.trim().toUpperCase();
        return decisionMapper.listDecisions(acc, date, st, lim);
    }

    public Map<String, Object> detail(String decisionId) {
        Map<String, Object> d = decisionMapper.selectDecision(decisionId);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化决策不存在: " + decisionId);
        d.put("exitPolicy", parseJson(str(d.get("exitPolicyJson"))));
        List<Map<String, Object>> items = decisionMapper.listItems(decisionId);
        Map<String, Object> review = decisionMapper.selectReview(decisionId);
        if (review != null) {
            Object raw = review.remove("detailJson");
            if (raw != null) review.put("detail", parseJson(String.valueOf(raw)));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("decision", d); out.put("items", items); out.put("review", review);
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> confirm(String decisionId) { return changeStatus(decisionId, "DRAFT", "CONFIRMED", "确认"); }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> cancel(String decisionId) { return changeStatus(decisionId, "DRAFT", "CANCELLED", "取消"); }

    private Map<String, Object> changeStatus(String decisionId, String from, String to, String label) {
        Map<String, Object> d = decisionMapper.selectDecision(decisionId);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化决策不存在: " + decisionId);
        if (!from.equals(String.valueOf(d.get("status")))) throw new BizException(BizErrorCode.BIZ_ERROR, "当前状态 " + d.get("status") + " 不能" + label + "（仅 " + from + "）");
        decisionMapper.updateStatus(decisionId, to);
        log.info("量化决策{}: {} {}→{}", label, decisionId, from, to);
        return detail(decisionId);
    }

    /** T+1 预览：只读日线，不落库；按标准股票费率估算（佣金0.025%最低5、印花0.05%卖出、过户0.001%）。 */
    public Map<String, Object> preview(String decisionId, String tradeDateStr) {
        Map<String, Object> d = decisionMapper.selectDecision(decisionId);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化决策不存在: " + decisionId);
        LocalDate tradeDate = tradeDateStr == null || tradeDateStr.isBlank() ? metricService.resolveDate(null) : metricService.resolveDate(tradeDateStr);
        Map<String, Object> policy = parseMap(str(d.get("exitPolicyJson")));
        double takeProfit = policy.get("takeProfitNetPct") == null ? 0.005 : num(policy.get("takeProfitNetPct"));
        double stopLoss = policy.get("stopLossPct") == null ? 0.03 : num(policy.get("stopLossPct"));
        List<Map<String, Object>> items = decisionMapper.listItems(decisionId);
        List<String> codes = new ArrayList<>();
        for (Map<String, Object> it : items) codes.add(String.valueOf(it.get("code")));
        Map<String, Map<String, Object>> barByCode = new LinkedHashMap<>();
        for (Map<String, Object> b : decisionMapper.selectBars(codes, tradeDate, tradeDate)) barByCode.put(String.valueOf(b.get("code")), b);

        List<Map<String, Object>> outItems = new ArrayList<>();
        double sumW = 0, sumGap = 0, sumOpen = 0, sumClose = 0; int nGap = 0, nOpen = 0, nClose = 0;
        boolean haveAllBars = true;
        for (Map<String, Object> it : items) {
            String code = String.valueOf(it.get("code"));
            BigDecimal ref = dec(it.get("referencePrice"));
            int qty = it.get("plannedQty") == null ? 0 : ((Number) it.get("plannedQty")).intValue();
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("code", code); o.put("name", it.get("name")); o.put("plannedQty", qty); o.put("referencePrice", ref);
            Map<String, Object> b = barByCode.get(code);
            if (b == null || ref == null) {
                haveAllBars = false;
                o.put("available", false); o.put("message", "该交易日无行情（停牌/数据未到?）");
                outItems.add(o); continue;
            }
            o.put("available", true);
            double open = num(b.get("open")), high = num(b.get("high")), low = num(b.get("low")), close = num(b.get("close"));
            double openGap = open / ref.doubleValue() - 1;
            o.put("open", open); o.put("high", high); o.put("low", low); o.put("close", close); o.put("openGapPct", round6(openGap));
            Double netOpen = qty > 0 ? estNetReturn(qty, ref.doubleValue(), open) : null;
            Double netClose = qty > 0 ? estNetReturn(qty, ref.doubleValue(), close) : null;
            Double netHigh = qty > 0 ? estNetReturn(qty, ref.doubleValue(), high) : null;
            o.put("hypoNetReturnOpen", netOpen == null ? null : round6(netOpen));
            o.put("hypoNetReturnClose", netClose == null ? null : round6(netClose));
            o.put("openStopTriggered", openGap <= -stopLoss);
            o.put("intradayStopTouched", low <= ref.doubleValue() * (1 - stopLoss));
            o.put("takeProfitTouched", netHigh != null && netHigh >= takeProfit);
            outItems.add(o);
            sumW += qty > 0 ? qty * ref.doubleValue() : 0; sumGap += openGap * (qty > 0 ? qty * ref.doubleValue() : 0); nGap++;
            if (netOpen != null) { sumOpen += netOpen * qty * ref.doubleValue(); nOpen++; }
            if (netClose != null) { sumClose += netClose * qty * ref.doubleValue(); nClose++; }
        }
        int stopOpenCount = 0, stopIntradayCount = 0, takeProfitCount = 0;
        for (Map<String, Object> o : outItems) {
            if (Boolean.TRUE.equals(o.get("openStopTriggered"))) stopOpenCount++;
            if (Boolean.TRUE.equals(o.get("intradayStopTouched"))) stopIntradayCount++;
            if (Boolean.TRUE.equals(o.get("takeProfitTouched"))) takeProfitCount++;
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("openGapPct", nGap > 0 && sumW > 0 ? round6(sumGap / sumW) : null);
        summary.put("avgHypoNetReturnOpen", nOpen > 0 && sumW > 0 ? round6(sumOpen / sumW) : null);
        summary.put("avgHypoNetReturnClose", nClose > 0 && sumW > 0 ? round6(sumClose / sumW) : null);
        summary.put("openStopCount", stopOpenCount); summary.put("intradayStopCount", stopIntradayCount); summary.put("takeProfitCount", takeProfitCount);
        summary.put("allBarsAvailable", haveAllBars);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("decisionId", decisionId); out.put("tradeDate", tradeDate.toString()); out.put("exitPolicy", policy);
        out.put("items", outItems); out.put("summary", summary);
        out.put("feeModel", "预览估算：佣金 0.025% 最低5元；印花税 0.05%（卖出）；过户费 0.001%；实际以 trade_fill 为准");
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> review(String decisionId, QuantDecisionReviewRequest req) {
        Map<String, Object> d = decisionMapper.selectDecision(decisionId);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化决策不存在: " + decisionId);
        if ("DRAFT".equals(String.valueOf(d.get("status")))) throw new BizException(BizErrorCode.BIZ_ERROR, "DRAFT 决策不可复盘，请先 confirm");
        if ("CANCELLED".equals(String.valueOf(d.get("status")))) throw new BizException(BizErrorCode.BIZ_ERROR, "CANCELLED 决策不可复盘");
        String accountId = String.valueOf(d.get("accountId"));
        LocalDate decisionDate = dateOf(d.get("decisionDate"));
        String rd = req == null ? null : req.getReviewDate();
        LocalDate reviewDate = rd == null || rd.isBlank() ? metricService.resolveDate(null) : metricService.resolveDate(rd);
        if (reviewDate.isBefore(decisionDate)) throw new BizException(BizErrorCode.BIZ_ERROR, "reviewDate 不能早于 decisionDate");
        String exitReason = req == null || req.getExitReason() == null || req.getExitReason().isBlank() ? "MANUAL" : req.getExitReason().trim().toUpperCase();
        if (!EXIT_REASONS.contains(exitReason)) throw new BizException(BizErrorCode.BIZ_ERROR, "exitReason 仅支持 " + EXIT_REASONS);
        String followUp = req == null || req.getFollowUp() == null || req.getFollowUp().isBlank() ? null : req.getFollowUp().trim().toUpperCase();
        if (followUp != null && !FOLLOW_UPS.contains(followUp)) throw new BizException(BizErrorCode.BIZ_ERROR, "followUp 仅支持 " + FOLLOW_UPS);
        String followUpNote = req == null ? null : req.getFollowUpNote();

        List<Map<String, Object>> orders = decisionMapper.selectDecisionOrders(decisionId, accountId);
        if (orders.isEmpty()) throw new BizException(BizErrorCode.BIZ_ERROR, "未找到决策关联的委托：下单时请把 trade_order.strategy 设为 " + decisionId);
        List<Map<String, Object>> fills = decisionMapper.selectDecisionFills(decisionId, accountId);
        if (fills.isEmpty()) throw new BizException(BizErrorCode.BIZ_ERROR, "未找到决策关联成交（订单可能尚未成交）");

        Map<String, long[]> qty = new LinkedHashMap<>(); // code -> [buyQty, sellQty]
        Map<String, BigDecimal[]> amt = new LinkedHashMap<>(); // code -> [buyAmt, buyFee, sellAmt, sellFee]
        double totalBuyAmt = 0, totalBuyFee = 0, totalSellAmt = 0, totalSellFee = 0;
        for (Map<String, Object> f : fills) {
            String code = String.valueOf(f.get("code")); String side = String.valueOf(f.get("side"));
            int q = ((Number) f.get("qty")).intValue();
            double amount = num(f.get("amount"));
            double fee = num(f.get("commission")) + num(f.get("stampDuty")) + num(f.get("transferFee"));
            long[] qs = qty.computeIfAbsent(code, k -> new long[2]);
            BigDecimal[] as = amt.computeIfAbsent(code, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            if ("BUY".equals(side)) { qs[0] += q; as[0] = as[0].add(BigDecimal.valueOf(amount)); as[1] = as[1].add(BigDecimal.valueOf(fee)); totalBuyAmt += amount; totalBuyFee += fee; }
            else if ("SELL".equals(side)) { qs[1] += q; as[2] = as[2].add(BigDecimal.valueOf(amount)); as[3] = as[3].add(BigDecimal.valueOf(fee)); totalSellAmt += amount; totalSellFee += fee; }
        }
        long allBuy = 0, allSell = 0;
        for (long[] q : qty.values()) { allBuy += q[0]; allSell += q[1]; }
        if (allBuy == 0) throw new BizException(BizErrorCode.BIZ_ERROR, "没有 BUY 成交，无法复盘");
        if (allSell == 0) throw new BizException(BizErrorCode.BIZ_ERROR, "没有 SELL 成交（尚未卖出），无法复盘");
        if (allBuy != allSell) throw new BizException(BizErrorCode.BIZ_ERROR, "尚有持仓未卖出：BUY " + allBuy + " 股，SELL " + allSell + " 股");

        List<String> codes = new ArrayList<>(qty.keySet());
        Map<String, Map<String, Object>> itemsByCode = new LinkedHashMap<>();
        for (Map<String, Object> it : decisionMapper.listItems(decisionId)) itemsByCode.put(String.valueOf(it.get("code")), it);
        Map<String, double[]> hiLo = new LinkedHashMap<>(); // code -> [minLow,maxHigh]
        for (Map<String, Object> b : decisionMapper.selectBars(codes, decisionDate, reviewDate)) {
            String code = String.valueOf(b.get("code")); double low = num(b.get("low")), high = num(b.get("high"));
            double[] mm = hiLo.computeIfAbsent(code, k -> new double[]{low, high});
            mm[0] = Math.min(mm[0], low); mm[1] = Math.max(mm[1], high);
        }
        Map<String, Map<String, Object>> barOnReview = new LinkedHashMap<>();
        for (Map<String, Object> b : decisionMapper.selectBars(codes, reviewDate, reviewDate)) barOnReview.put(String.valueOf(b.get("code")), b);

        List<Map<String, Object>> details = new ArrayList<>();
        double gapWeighted = 0, gapWeight = 0, maeWeighted = 0, mfeWeighted = 0;
        for (String code : codes) {
            long bq = qty.get(code)[0], sq = qty.get(code)[1];
            BigDecimal[] as = amt.get(code);
            BigDecimal buyAmt = as[0], buyFee = as[1], sellAmt = as[2], sellFee = as[3];
            BigDecimal netPnl = sellAmt.subtract(buyAmt).subtract(buyFee).subtract(sellFee);
            BigDecimal netReturn = buyAmt.add(buyFee).signum() == 0 ? null : netPnl.divide(buyAmt.add(buyFee), 6, RoundingMode.HALF_UP);
            double buyAvg = bq > 0 ? buyAmt.doubleValue() / bq : 0;
            double sellAvg = sq > 0 ? sellAmt.doubleValue() / sq : 0;
            double[] mm = hiLo.get(code);
            Double mae = mm == null || buyAvg == 0 ? null : round6(mm[0] / buyAvg - 1);
            Double mfe = mm == null || buyAvg == 0 ? null : round6(mm[1] / buyAvg - 1);
            Map<String, Object> rb = barOnReview.get(code);
            Double openGap = rb == null || buyAvg == 0 ? null : round6(num(rb.get("open")) / buyAvg - 1);
            Map<String, Object> it0 = itemsByCode.get(code);
            Map<String, Object> det = new LinkedHashMap<>();
            det.put("code", code); det.put("name", it0 == null ? null : it0.get("name"));
            det.put("buyQty", bq); det.put("sellQty", sq); det.put("buyAvgPrice", round4(buyAvg)); det.put("sellAvgPrice", round4(sellAvg));
            det.put("buyAmount", buyAmt); det.put("sellAmount", sellAmt); det.put("buyFees", buyFee); det.put("sellFees", sellFee);
            det.put("netPnl", netPnl); det.put("netReturn", netReturn); det.put("mae", mae); det.put("mfe", mfe); det.put("openGapPct", openGap);
            details.add(det);
            if (openGap != null) { gapWeighted += openGap * buyAmt.doubleValue(); gapWeight += buyAmt.doubleValue(); }
            if (mae != null) maeWeighted += mae * buyAmt.doubleValue();
            if (mfe != null) mfeWeighted += mfe * buyAmt.doubleValue();
        }
        BigDecimal totalBuy = BigDecimal.valueOf(totalBuyAmt), totalBuyFees = BigDecimal.valueOf(totalBuyFee);
        BigDecimal sell = BigDecimal.valueOf(totalSellAmt), sellFees = BigDecimal.valueOf(totalSellFee);
        BigDecimal gross = sell.subtract(totalBuy);
        BigDecimal fees = totalBuyFees.add(sellFees);
        BigDecimal netPnl = gross.subtract(fees);
        BigDecimal netReturn = totalBuy.add(totalBuyFees).signum() == 0 ? null : netPnl.divide(totalBuy.add(totalBuyFees), 6, RoundingMode.HALF_UP);
        BigDecimal b0 = decisionMapper.selectBenchmarkClose(decisionDate);
        BigDecimal b1 = decisionMapper.selectBenchmarkClose(reviewDate);
        BigDecimal benchReturn = b0 == null || b1 == null || b0.signum() == 0 ? null : b1.divide(b0, 8, RoundingMode.HALF_UP).subtract(BigDecimal.ONE).setScale(6, RoundingMode.HALF_UP);
        BigDecimal excess = netReturn != null && benchReturn != null ? netReturn.subtract(benchReturn) : null;

        Map<String, Object> rv = new LinkedHashMap<>();
        rv.put("reviewId", "QRV-" + IdGeneratorUtil.getId());
        rv.put("decisionId", decisionId); rv.put("reviewDate", reviewDate);
        rv.put("buyAmount", totalBuy); rv.put("sellAmount", sell); rv.put("fees", fees);
        rv.put("grossPnl", gross); rv.put("netPnl", netPnl); rv.put("netReturn", netReturn);
        rv.put("benchmarkReturn", benchReturn); rv.put("excessReturn", excess);
        rv.put("mae", maeWeighted == 0 ? null : round6(maeWeighted / (gapWeight == 0 ? 1 : gapWeight)));
        rv.put("mfe", mfeWeighted == 0 ? null : round6(mfeWeighted / (gapWeight == 0 ? 1 : gapWeight)));
        rv.put("openGapPct", gapWeight == 0 ? null : round6(gapWeighted / gapWeight));
        rv.put("win", netPnl.signum() > 0 ? 1 : 0); rv.put("exitReason", exitReason);
        rv.put("followUp", followUp); rv.put("followUpNote", followUpNote);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("items", details); detail.put("orderCount", orders.size()); detail.put("fillCount", fills.size());
        rv.put("detailJson", json(detail));
        decisionMapper.deleteReview(decisionId);
        decisionMapper.insertReview(rv);
        decisionMapper.updateStatus(decisionId, "CLOSED");
        log.info("量化决策复盘完成: {} reviewDate={} netPnl={} netReturn={} excess={}", decisionId, reviewDate, netPnl, netReturn, excess);
        return detail(decisionId);
    }

    public Map<String, Object> stats(String accountId, String fromStr, String toStr) {
        LocalDate from = parseDateOrNull(fromStr, "from"); LocalDate to = parseDateOrNull(toStr, "to");
        String acc = accountId == null || accountId.isBlank() ? null : accountId.trim();
        long decisions = decisionMapper.countDecisions(acc, from, to);
        List<Map<String, Object>> rows = decisionMapper.listReviewSeries(acc, from, to);
        int reviewed = rows.size(), wins = 0;
        double sumNet = 0, sumFees = 0, sumReturn = 0, sumExcess = 0, grossProfit = 0, grossLoss = 0;
        int nReturn = 0, nExcess = 0;
        double equity = 1.0, peak = 1.0, maxDd = 0;
        for (Map<String, Object> r : rows) {
            double net = num(r.get("netPnl")); sumNet += net; sumFees += num(r.get("fees"));
            if (flag(r.get("win")) == 1) wins++;
            if (net > 0) grossProfit += net; else if (net < 0) grossLoss += -net;
            if (r.get("netReturn") != null) { double nr = num(r.get("netReturn")); sumReturn += nr; nReturn++; equity *= (1 + nr); peak = Math.max(peak, equity); maxDd = Math.min(maxDd, equity / peak - 1); }
            if (r.get("excessReturn") != null) { sumExcess += num(r.get("excessReturn")); nExcess++; }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("decisions", decisions); m.put("reviewed", reviewed); m.put("unreviewed", decisions - reviewed);
        m.put("wins", wins); m.put("winRate", reviewed == 0 ? null : round6((double) wins / reviewed));
        m.put("cumulativeNetPnl", round2(sumNet)); m.put("cumulativeFees", round2(sumFees));
        m.put("avgNetReturn", nReturn == 0 ? null : round6(sumReturn / nReturn));
        m.put("avgExcessReturn", nExcess == 0 ? null : round6(sumExcess / nExcess));
        m.put("profitFactor", grossLoss == 0 ? null : round4(grossProfit / grossLoss));
        m.put("maxDrawdownPct", reviewed == 0 ? null : round6(maxDd));
        m.put("note", "maxDrawdownPct 基于 review 顺序的 netReturn 复合净值；样本少仅为 exploratory");
        return m;
    }

    private Map<String, Object> defaultExitPolicy() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("takeProfitNetPct", 0.005); p.put("stopLossPct", 0.03);
        p.put("stopRule", "T+1_OPEN_GAP_OR_INTRADAY"); p.put("timeExit", "T+1_CLOSE");
        return p;
    }

    private Double estNetReturn(int qty, double buy, double sell) {
        double b = qty * buy, s = qty * sell;
        double bf = Math.max(5, b * 0.00025) + b * 0.00001;
        double sf = Math.max(5, s * 0.00025) + s * 0.0005 + s * 0.00001;
        return (s - b - bf - sf) / (b + bf);
    }
    private int flag(Object o) { if (o instanceof Boolean) return ((Boolean) o) ? 1 : 0; if (o instanceof Number) return ((Number) o).intValue(); return 0; }
    private double num(Object o) { return o == null ? 0 : ((Number) o).doubleValue(); }
    private BigDecimal dec(Object o) { if (o == null) return null; if (o instanceof BigDecimal) return (BigDecimal) o; return new BigDecimal(String.valueOf(o)); }
    private String str(Object o) { return o == null ? null : String.valueOf(o); }
    private LocalDate dateOf(Object o) {
        if (o == null) throw new BizException(BizErrorCode.BIZ_ERROR, "缺少日期");
        String s = String.valueOf(o).substring(0, Math.min(10, String.valueOf(o).length()));
        try { return LocalDate.parse(s); } catch (Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "日期格式错误: " + o); }
    }
    private LocalDate parseDateOrNull(String s, String label) {
        if (s == null || s.isBlank()) return null;
        try { return LocalDate.parse(s.trim()); } catch (Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, label + " 日期格式应为 yyyy-MM-dd"); }
    }
    private double round6(double v) { return BigDecimal.valueOf(v).setScale(6, RoundingMode.HALF_UP).doubleValue(); }
    private double round4(double v) { return BigDecimal.valueOf(v).setScale(4, RoundingMode.HALF_UP).doubleValue(); }
    private double round2(double v) { return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue(); }
    private String json(Object o) { try { return objectMapper.writeValueAsString(o); } catch (Exception e) { return "{}"; } }
    private Object parseJson(String s) { try { return objectMapper.readValue(s, Object.class); } catch (Exception e) { return null; } }
    @SuppressWarnings("unchecked") private Map<String, Object> parseMap(String s) { Object o = parseJson(s); return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<>(); }
}
