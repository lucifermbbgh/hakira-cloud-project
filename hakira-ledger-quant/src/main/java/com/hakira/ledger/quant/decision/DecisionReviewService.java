package com.hakira.ledger.quant.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.quant.dto.QuantDecisionReviewRequest;
import com.hakira.ledger.quant.mapper.QuantDecisionMapper;
import com.hakira.ledger.quant.service.QuantMetricService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-06 A2 逐笔复盘：只按 trade_order.decision_id 取成交、只写一次、不覆盖。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class DecisionReviewService {

    private static final Set<String> EXIT_REASONS = Set.of("TAKE_PROFIT_NET", "STOP_LOSS", "TIME_EXIT", "MANUAL");
    private static final Set<String> FOLLOW_UPS = Set.of("BULLISH", "HOLD", "BEARISH", "NO_ACTION");

    private final QuantDecisionMapper mapper;
    private final QuantMetricService metricService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final DecisionPrecheckService precheckService;

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> review(String decisionId, QuantDecisionReviewRequest req, String operator) {
        String op = DecisionSupport.requireOperator(operator);
        Map<String, Object> d = mapper.selectDecisionForUpdate(decisionId);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化决策不存在: " + decisionId);
        LocalDate decisionDate = DecisionSupport.dateOf(d.get("decisionDate"));
        String rd = req == null ? null : req.getReviewDate();
        LocalDate reviewDate = rd == null || rd.isBlank() ? metricService.resolveDate(null) : metricService.resolveDate(rd);
        if (reviewDate.isBefore(decisionDate)) throw new BizException(BizErrorCode.BIZ_ERROR, "reviewDate 不能早于 decisionDate");
        String exitReason = req == null || req.getExitReason() == null || req.getExitReason().isBlank() ? "MANUAL" : req.getExitReason().trim().toUpperCase();
        if (!EXIT_REASONS.contains(exitReason)) throw new BizException(BizErrorCode.BIZ_ERROR, "exitReason 仅支持 " + EXIT_REASONS);
        String followUp = req == null || req.getFollowUp() == null || req.getFollowUp().isBlank() ? null : req.getFollowUp().trim().toUpperCase();
        if (followUp != null && !FOLLOW_UPS.contains(followUp)) throw new BizException(BizErrorCode.BIZ_ERROR, "followUp 仅支持 " + FOLLOW_UPS);
        String followUpNote = req == null ? null : req.getFollowUpNote();

        Map<String, Object> existing = mapper.selectReview(decisionId);
        Map<String, Object> pre0 = precheckService.precheck(decisionId);
        if (existing != null) {
            return outcome(decisionId, false, "ALREADY_REVIEWED", existing, pre0);
        }
        if (!"READY".equals(pre0.get("state"))) {
            return outcome(decisionId, false, "NOT_READY", null, pre0);
        }

        String accountId = String.valueOf(d.get("accountId"));
        List<Map<String, Object>> orders = mapper.selectDecisionOrders(decisionId, accountId);
        List<Map<String, Object>> fills = mapper.selectDecisionFills(decisionId, accountId);
        if (orders.isEmpty()) return outcome(decisionId, false, "NOT_READY", null, pre0);
        if (fills.isEmpty()) return outcome(decisionId, false, "NOT_READY", null, pre0);

        Map<String, long[]> qty = new LinkedHashMap<>();
        Map<String, BigDecimal[]> amt = new LinkedHashMap<>();
        double totalBuyAmt = 0, totalBuyFee = 0, totalSellAmt = 0, totalSellFee = 0;
        for (Map<String, Object> f : fills) {
            String code = String.valueOf(f.get("code")); String side = String.valueOf(f.get("side"));
            int q = ((Number) f.get("qty")).intValue();
            double amount = DecisionSupport.num(f.get("amount"));
            double fee = DecisionSupport.num(f.get("commission")) + DecisionSupport.num(f.get("stampDuty")) + DecisionSupport.num(f.get("transferFee"));
            long[] qs = qty.computeIfAbsent(code, k -> new long[2]);
            BigDecimal[] as = amt.computeIfAbsent(code, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            if ("BUY".equals(side)) { qs[0] += q; as[0] = as[0].add(BigDecimal.valueOf(amount)); as[1] = as[1].add(BigDecimal.valueOf(fee)); totalBuyAmt += amount; totalBuyFee += fee; }
            else if ("SELL".equals(side)) { qs[1] += q; as[2] = as[2].add(BigDecimal.valueOf(amount)); as[3] = as[3].add(BigDecimal.valueOf(fee)); totalSellAmt += amount; totalSellFee += fee; }
        }
        long allBuy = 0, allSell = 0; boolean perCodeEqual = true;
        for (Map.Entry<String, long[]> e : qty.entrySet()) { long[] q = e.getValue(); allBuy += q[0]; allSell += q[1]; if (q[0] != q[1] || q[1] == 0) perCodeEqual = false; }
        if (allBuy == 0 || allSell == 0 || allBuy != allSell || !perCodeEqual) {
            return outcome(decisionId, false, "NOT_READY", null, pre0);
        }

        List<String> codes = new ArrayList<>(qty.keySet());
        Map<String, Map<String, Object>> itemsByCode = new LinkedHashMap<>();
        for (Map<String, Object> it : mapper.listItems(decisionId)) itemsByCode.put(String.valueOf(it.get("code")), it);
        Map<String, double[]> hiLo = new LinkedHashMap<>();
        for (Map<String, Object> b : mapper.selectBars(codes, decisionDate, reviewDate)) {
            String code = String.valueOf(b.get("code")); double low = DecisionSupport.num(b.get("low")), high = DecisionSupport.num(b.get("high"));
            double[] mm = hiLo.computeIfAbsent(code, k -> new double[]{low, high});
            mm[0] = Math.min(mm[0], low); mm[1] = Math.max(mm[1], high);
        }
        Map<String, Map<String, Object>> barOnReview = new LinkedHashMap<>();
        for (Map<String, Object> b : mapper.selectBars(codes, reviewDate, reviewDate)) barOnReview.put(String.valueOf(b.get("code")), b);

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
            Double openGap = rb == null || buyAvg == 0 ? null : round6(DecisionSupport.num(rb.get("open")) / buyAvg - 1);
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
        BigDecimal b0 = mapper.selectBenchmarkClose(decisionDate);
        BigDecimal b1 = mapper.selectBenchmarkClose(reviewDate);
        BigDecimal benchReturn = b0 == null || b1 == null || b0.signum() == 0 ? null : b1.divide(b0, 8, RoundingMode.HALF_UP).subtract(BigDecimal.ONE).setScale(6, RoundingMode.HALF_UP);
        BigDecimal excess = netReturn != null && benchReturn != null ? netReturn.subtract(benchReturn) : null;

        List<String> linkedOrderIds = new ArrayList<>(); for (Map<String, Object> o : orders) linkedOrderIds.add(String.valueOf(o.get("orderId")));
        List<String> linkedFillIds = new ArrayList<>();
        List<Map<String, Object>> sortedFills = new ArrayList<>(fills);
        sortedFills.sort((a, b) -> String.valueOf(a.get("fillId")).compareTo(String.valueOf(b.get("fillId"))));
        StringBuilder digestLines = new StringBuilder();
        for (Map<String, Object> f : sortedFills) {
            linkedFillIds.add(String.valueOf(f.get("fillId")));
            String line = String.join("|",
                    String.valueOf(f.get("fillId")), String.valueOf(f.get("orderId")), String.valueOf(f.get("qty")),
                    String.valueOf(f.get("amount")), String.valueOf(f.get("commission")), String.valueOf(f.get("stampDuty")),
                    String.valueOf(f.get("transferFee")), String.valueOf(f.get("tradeDate")));
            if (digestLines.length() > 0) digestLines.append('\n');
            digestLines.append(line);
        }
        String inputDigest = DecisionSupport.sha256Hex(digestLines.toString());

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
        detail.put("linkedOrderIds", linkedOrderIds); detail.put("linkedFillIds", linkedFillIds); detail.put("computedBy", "A2_LINKED");
        rv.put("detailJson", DecisionSupport.json(objectMapper, detail));
        rv.put("reviewedBy", op); rv.put("inputDigest", inputDigest);
        mapper.insertReview(rv);
        mapper.updateStatus(decisionId, "CLOSED");
        Map<String, Object> ad = new LinkedHashMap<>();
        ad.put("reviewId", rv.get("reviewId")); ad.put("reviewDate", reviewDate.toString());
        ad.put("netPnl", netPnl); ad.put("netReturn", netReturn); ad.put("orderCount", orders.size()); ad.put("fillCount", fills.size());
        DecisionSupport.audit(mapper, objectMapper, "DECISION_REVIEWED", op, decisionId, ad);
        Map<String, Object> preAfter = precheckService.precheck(decisionId);
        return outcome(decisionId, true, "REVIEWED", rv, preAfter);
    }

    private Map<String, Object> outcome(String decisionId, boolean applied, String outcome, Map<String, Object> review, Map<String, Object> precheck) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("decisionId", decisionId); out.put("applied", applied); out.put("outcome", outcome);
        Object rc = precheck.get("reviewCount");
        out.put("reviewCount", review == null ? (rc instanceof Number ? ((Number) rc).intValue() : 0) : 1);
        out.put("review", DecisionSupport.reviewView(objectMapper, review)); out.put("precheck", precheck);
        return out;
    }

    private double round6(double v) { return BigDecimal.valueOf(v).setScale(6, RoundingMode.HALF_UP).doubleValue(); }
    private double round4(double v) { return BigDecimal.valueOf(v).setScale(4, RoundingMode.HALF_UP).doubleValue(); }
}
