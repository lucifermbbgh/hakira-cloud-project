package com.hakira.ledger.flink.market.rule;

import com.hakira.ledger.flink.market.model.PositionFact;
import com.hakira.ledger.flink.market.model.QuoteData;
import com.hakira.ledger.flink.market.model.QuoteFacts;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.rule.AlertHits;
import com.hakira.ledger.flink.risk.util.RiskJson;

import java.io.Serializable;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * §5 B2 六条 MARKET_QUOTE 规则纯函数：
 * WATCH_PRICE_THRESHOLD / QUOTE_DAILY_MOVE / QUOTE_LIMIT_REACHED（SECURITY）+
 * POSITION_COST_BREAK / POSITION_STOP_LOSS / POSITION_TAKE_PROFIT（POSITION，按账户）。
 */
public final class MarketRuleEvaluator {
    private MarketRuleEvaluator() {}

    public static class SkipSpec implements Serializable {
        private static final long serialVersionUID = 1L;
        public String ruleCode;
        public String reasonCode;
        public String detail;

        public SkipSpec(String ruleCode, String reasonCode, String detail) {
            this.ruleCode = ruleCode; this.reasonCode = reasonCode; this.detail = detail;
        }
    }

    public static class EvalResult {
        public final List<AlertHit> hits = new ArrayList<>();
        public final List<SkipSpec> skips = new ArrayList<>();
    }

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    public static String price4(BigDecimal v) { return v == null ? null : v.setScale(4, RoundingMode.HALF_UP).toPlainString(); }

    public static String cost6(BigDecimal v) { return v == null ? null : v.setScale(6, RoundingMode.HALF_UP).toPlainString(); }

    public static String pct4(BigDecimal v) { return v == null ? null : v.setScale(4, RoundingMode.HALF_UP).toPlainString(); }

    public static String amount2(BigDecimal v) { return v == null ? null : v.setScale(2, RoundingMode.HALF_UP).toPlainString(); }

    public static String plain(BigDecimal v) {
        if (v == null) return null;
        BigDecimal s = v.stripTrailingZeros();
        if (s.scale() < 0) s = s.setScale(0);
        return s.toPlainString();
    }

    public static BigDecimal thresholdPrice(BigDecimal costPrice, BigDecimal pct) {
        // 组合阈值 pct 为 ratio（-0.06 = -6%）；不同于行情 changePct（百分数值 5.0=5%）
        return costPrice.multiply(BigDecimal.ONE.add(pct)).setScale(4, RoundingMode.HALF_UP);
    }

    public static EvalResult evaluate(QuoteFacts f) {
        EvalResult out = new EvalResult();
        if (f == null || f.quote == null || f.scope == null || !f.scope.inScope) return out;
        QuoteData q = f.quote;

        if (q.price == null) {
            for (String rc : new String[]{"WATCH_PRICE_THRESHOLD", "QUOTE_DAILY_MOVE", "QUOTE_LIMIT_REACHED",
                    "POSITION_COST_BREAK", "POSITION_STOP_LOSS", "POSITION_TAKE_PROFIT"}) {
                if (f.isFailed(rc)) continue; // 本事件查询失败的规则不进 evaluator
                out.skips.add(new SkipSpec(rc, "QUOTE_PRICE_MISSING", "quote.price is null"));
            }
            return out;
        }

        // 失败规则掩码：查询失败的规则本事件不进 evaluator（不得用默认阈值回退误报）
        if (!f.isFailed("WATCH_PRICE_THRESHOLD")) evaluateWatchPrice(f, out);
        if (!f.isFailed("QUOTE_DAILY_MOVE")) evaluateDailyMove(f, out);
        if (!f.isFailed("QUOTE_LIMIT_REACHED")) evaluateLimitReached(f, out);
        evaluatePositions(f, out);
        return out;
    }

    // ------------------------------------------------------------------ security rules

    private static void evaluateWatchPrice(QuoteFacts f, EvalResult out) {
        QuoteData q = f.quote;
        BigDecimal below = f.scope.manualBelowPrice;
        BigDecimal above = f.scope.manualAbovePrice;
        if (below == null && above == null) return; // 非适用，不写 skip
        AlertRuleSpec rule = MarketRuleCatalog.require("WATCH_PRICE_THRESHOLD");
        boolean belowHit = below != null && q.price.compareTo(below) <= 0;
        boolean aboveHit = above != null && q.price.compareTo(above) >= 0;
        if (!belowHit && !aboveHit) return;
        String hitSide = belowHit ? "BELOW" : "ABOVE";
        String comparator = belowHit ? "price<=alertBelowPrice" : "price>=alertAbovePrice";
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("alertBelowPrice", price4(below));
        expected.put("alertAbovePrice", price4(above));
        expected.put("comparator", comparator);
        Map<String, Object> actual = RiskJson.map("code", q.code, "price", price4(q.price), "hitSide", hitSide);
        Map<String, Object> thresholdObs = new LinkedHashMap<>();
        thresholdObs.put("declaredBelowPrice", price4(below));
        thresholdObs.put("declaredAbovePrice", price4(above));
        thresholdObs.put("hitSide", hitSide);
        thresholdObs.put("belowHit", belowHit);
        thresholdObs.put("aboveHit", aboveHit);
        String title = belowHit
                ? "关注价触发：" + q.code + " " + price4(q.price) + " ≤ " + price4(below) + "（跌破关注价）"
                : "关注价触发：" + q.code + " " + price4(q.price) + " ≥ " + price4(above) + "（突破关注价）";
        String summary = "现价 " + price4(q.price) + (belowHit ? " 低于/等于关注下限 " + price4(below)
                : " 高于/等于关注上限 " + price4(above)) + "（hitSide=" + hitSide + "）";
        addHit(f, out, rule, q.code, null, expected, actual, thresholdObs, null, title, summary);
    }

    private static void evaluateDailyMove(QuoteFacts f, EvalResult out) {
        QuoteData q = f.quote;
        AlertRuleSpec rule = MarketRuleCatalog.require("QUOTE_DAILY_MOVE");
        if (q.changePct == null) {
            out.skips.add(new SkipSpec(rule.ruleCode, "QUOTE_CHANGE_PCT_MISSING", "quote.changePct is null"));
            return;
        }
        BigDecimal defaultThreshold = rule.decimalParam("changePctAbsGte");
        if (defaultThreshold == null) defaultThreshold = new BigDecimal("5.0");
        boolean override = f.scope.manual && f.scope.manualChangePctAbs != null;
        BigDecimal threshold = override ? f.scope.manualChangePctAbs : defaultThreshold;
        String source = override ? "WATCH_ITEM" : "RULE_DEFAULT";
        if (q.changePct.abs().compareTo(threshold) < 0) return;
        String direction = q.changePct.signum() > 0 ? "UP" : "DOWN";
        String thresholdStr = override ? plain(threshold) : rule.stringParam("changePctAbsGte");
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("changePctAbsGte", thresholdStr);
        expected.put("comparator", ">=");
        expected.put("source", source);
        Map<String, Object> actual = new LinkedHashMap<>();
        actual.put("code", q.code);
        actual.put("price", price4(q.price));
        actual.put("changePct", pct4(q.changePct));
        actual.put("direction", direction);
        Map<String, Object> thresholdObs = new LinkedHashMap<>();
        thresholdObs.put("changePctAbsGte", thresholdStr);
        thresholdObs.put("source", source);
        thresholdObs.put("watchItemChangePctAbs", f.scope.manualChangePctAbs == null ? null : pct4(f.scope.manualChangePctAbs));
        String title = (direction.equals("UP") ? "日内大幅上涨：" : "日内大幅下跌：") + q.code + " " + pct4(q.changePct)
                + "%（阈值 " + thresholdStr + "%）";
        String summary = "changePct=" + pct4(q.changePct) + "% |changePct|≥" + thresholdStr + "%（source=" + source + "）";
        addHit(f, out, rule, q.code, null, expected, actual, thresholdObs, null, title, summary);
    }

    private static void evaluateLimitReached(QuoteFacts f, EvalResult out) {
        QuoteData q = f.quote;
        AlertRuleSpec rule = MarketRuleCatalog.require("QUOTE_LIMIT_REACHED");
        if (q.limitUp == null && q.limitDown == null) {
            out.skips.add(new SkipSpec(rule.ruleCode, "QUOTE_LIMIT_UNKNOWN", "limitUp and limitDown are both null"));
            return;
        }
        BigDecimal eps = rule.decimalParam("priceEpsilon");
        if (eps == null) eps = new BigDecimal("0.0001");
        boolean up = q.limitUp != null && q.price.compareTo(q.limitUp.subtract(eps)) >= 0;
        boolean down = q.limitDown != null && q.price.compareTo(q.limitDown.add(eps)) <= 0;
        if (!up && !down) return;
        String hit = up ? "LIMIT_UP" : "LIMIT_DOWN";
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("limitUp", price4(q.limitUp));
        expected.put("limitDown", price4(q.limitDown));
        expected.put("priceEpsilon", plain(eps));
        Map<String, Object> actual = RiskJson.map("code", q.code, "price", price4(q.price), "hit", hit);
        Map<String, Object> thresholdObs = new LinkedHashMap<>();
        thresholdObs.put("limitUp", price4(q.limitUp));
        thresholdObs.put("limitDown", price4(q.limitDown));
        thresholdObs.put("priceEpsilon", plain(eps));
        thresholdObs.put("hit", hit);
        thresholdObs.put("hitUp", up);
        thresholdObs.put("hitDown", down);
        String title = (up ? "触及涨停：" : "触及跌停：") + q.code + " " + price4(q.price);
        String summary = "price=" + price4(q.price) + "，limitUp=" + price4(q.limitUp) + "，limitDown=" + price4(q.limitDown)
                + "，hit=" + hit;
        addHit(f, out, rule, q.code, null, expected, actual, thresholdObs, null, title, summary);
    }

    // ------------------------------------------------------------------ position rules

    private static void evaluatePositions(QuoteFacts f, EvalResult out) {
        if (f.positions == null || f.positions.isEmpty()) return;
        QuoteData q = f.quote;
        AlertRuleSpec costRule = MarketRuleCatalog.require("POSITION_COST_BREAK");
        AlertRuleSpec stopRule = MarketRuleCatalog.require("POSITION_STOP_LOSS");
        AlertRuleSpec takeRule = MarketRuleCatalog.require("POSITION_TAKE_PROFIT");
        boolean costFailed = f.isFailed("POSITION_COST_BREAK");
        boolean stopFailed = f.isFailed("POSITION_STOP_LOSS");
        boolean takeFailed = f.isFailed("POSITION_TAKE_PROFIT");

        for (PositionFact p : f.positions) {
            QuoteFacts.AccountThresholds th = f.thresholdsByAccount == null ? null : f.thresholdsByAccount.get(p.accountId);
            boolean thresholdsFailed = th != null && th.thresholdsFailed;
            boolean stopBlocked = stopFailed || thresholdsFailed;
            boolean takeBlocked = takeFailed || thresholdsFailed;
            boolean invalid = p.costPrice == null || p.costPrice.signum() <= 0 || p.qtyTotal == null || p.qtyTotal.signum() <= 0;
            if (invalid) {
                String detail = p.accountId + ":" + p.code + " costPrice/qtyTotal missing or non-positive";
                if (!costFailed) out.skips.add(new SkipSpec(costRule.ruleCode, "POSITION_FIELDS_INVALID", detail));
                if (!stopBlocked) out.skips.add(new SkipSpec(stopRule.ruleCode, "POSITION_FIELDS_INVALID", detail));
                if (!takeBlocked) out.skips.add(new SkipSpec(takeRule.ruleCode, "POSITION_FIELDS_INVALID", detail));
                continue;
            }
            String subjectId = p.accountId + ":" + p.code;
            // POSITION_COST_BREAK: price < costPrice（阈值候选查询失败不影响本规则）
            if (!costFailed && q.price.compareTo(p.costPrice) < 0) {
                Map<String, Object> expected = new LinkedHashMap<>();
                expected.put("costPrice", cost6(p.costPrice));
                expected.put("comparator", "price<costPrice");
                Map<String, Object> actual = positionActual(f, p);
                Map<String, Object> thresholdObs = new LinkedHashMap<>();
                thresholdObs.put("costPrice", cost6(p.costPrice));
                thresholdObs.put("comparator", "price<costPrice");
                String title = "跌破持仓成本线：" + p.accountId + " " + p.code + " " + price2(q.price) + " < " + price2(p.costPrice);
                String summary = "现价 " + price4(q.price) + " 低于持仓成本 " + cost6(p.costPrice) + "（数量 "
                        + plain(p.qtyTotal) + "，浮动盈亏 " + amount2(unrealizedPnl(q.price, p)) + "）";
                addHit(f, out, costRule, subjectId, p.accountId, expected, actual, thresholdObs,
                        impact(q.price, p), title, summary);
            }

            if (!stopBlocked && th != null && th.stopLoss != null) {
                PositionThresholdResolver.Resolution res = th.stopLoss;
                BigDecimal tp = thresholdPrice(p.costPrice, res.effectivePct);
                if (q.price.compareTo(tp) <= 0) {
                    Map<String, Object> expected = new LinkedHashMap<>();
                    expected.put("costPrice", cost6(p.costPrice));
                    expected.put("effectiveStopLossPct", pct4(res.effectivePct));
                    expected.put("thresholdPrice", price4(tp));
                    expected.put("selectedPortfolioId", res.selectedPortfolioId);
                    expected.put("mergePolicy", "EARLIEST_TRIGGER");
                    expected.put("comparator", "price<=thresholdPrice");
                    Map<String, Object> actual = positionActual(f, p);
                    Map<String, Object> thresholdObs = positionThresholdObs(p, res, tp, "effectiveStopLossPct", "price<=thresholdPrice");
                    String title = "触及持仓止损线：" + p.accountId + " " + p.code + " " + price2(q.price) + " ≤ "
                            + price2(tp) + "（" + pct4(res.effectivePct.multiply(HUNDRED)) + "%）";
                    String summary = "现价 " + price4(q.price) + " ≤ 止损价 " + price4(tp) + "（成本 " + cost6(p.costPrice)
                            + "，有效止损 " + pct4(res.effectivePct.multiply(HUNDRED)) + "%，组合 " + res.selectedPortfolioId + "）";
                    addHit(f, out, stopRule, subjectId, p.accountId, expected, actual, thresholdObs,
                            impact(q.price, p), title, summary);
                }
            }
            if (!takeBlocked && th != null && th.takeProfit != null) {
                PositionThresholdResolver.Resolution res = th.takeProfit;
                BigDecimal tp = thresholdPrice(p.costPrice, res.effectivePct);
                if (q.price.compareTo(tp) >= 0) {
                    Map<String, Object> expected = new LinkedHashMap<>();
                    expected.put("costPrice", cost6(p.costPrice));
                    expected.put("effectiveTakeProfitPct", pct4(res.effectivePct));
                    expected.put("thresholdPrice", price4(tp));
                    expected.put("selectedPortfolioId", res.selectedPortfolioId);
                    expected.put("mergePolicy", "EARLIEST_TRIGGER");
                    expected.put("comparator", "price>=thresholdPrice");
                    Map<String, Object> actual = positionActual(f, p);
                    Map<String, Object> thresholdObs = positionThresholdObs(p, res, tp, "effectiveTakeProfitPct", "price>=thresholdPrice");
                    String title = "触及持仓止盈线：" + p.accountId + " " + p.code + " " + price2(q.price) + " ≥ "
                            + price2(tp) + "（" + pct4(res.effectivePct.multiply(HUNDRED)) + "%）";
                    String summary = "现价 " + price4(q.price) + " ≥ 止盈价 " + price4(tp) + "（成本 " + cost6(p.costPrice)
                            + "，有效止盈 " + pct4(res.effectivePct.multiply(HUNDRED)) + "%，组合 " + res.selectedPortfolioId + "）";
                    addHit(f, out, takeRule, subjectId, p.accountId, expected, actual, thresholdObs,
                            impact(q.price, p), title, summary);
                }
            }
        }
    }

    private static String price2(BigDecimal v) { return v == null ? null : v.setScale(2, RoundingMode.HALF_UP).toPlainString(); }

    private static Map<String, Object> positionActual(QuoteFacts f, PositionFact p) {
        Map<String, Object> actual = new LinkedHashMap<>();
        actual.put("accountId", p.accountId);
        actual.put("code", f.quote.code);
        actual.put("price", price4(f.quote.price));
        actual.put("qtyTotal", p.qtyTotal);
        actual.put("unrealizedPnlAmount", amount2(unrealizedPnl(f.quote.price, p)));
        BigDecimal pnlPct = unrealizedPnlPct(f.quote.price, p);
        actual.put("unrealizedPnlPct", pnlPct == null ? null : pnlPct.toPlainString());
        return actual;
    }

    private static BigDecimal unrealizedPnl(BigDecimal price, PositionFact p) {
        return price.subtract(p.costPrice).multiply(p.qtyTotal).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * §5.5：ratio 口径（非百分数），示例 (9.90-10.58)/10.58 = -0.06427（详设 actualJson 原样）。
     * 以 HALF_UP 保留 5 位小数，和详设示例 -0.06427 对齐（review 要求全链统一 ratio）。
     */
    public static BigDecimal unrealizedPnlPct(BigDecimal price, PositionFact p) {
        if (p.costPrice == null || p.costPrice.signum() == 0) return null;
        return price.subtract(p.costPrice).divide(p.costPrice, 5, RoundingMode.HALF_UP);
    }

    private static Map<String, Object> impact(BigDecimal price, PositionFact p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "UNREALIZED_PNL_ESTIMATE");
        m.put("amount", amount2(unrealizedPnl(price, p)));
        m.put("currency", "CNY");
        m.put("qtyTotal", p.qtyTotal);
        m.put("price", price4(price));
        m.put("costPrice", cost6(p.costPrice));
        m.put("formula", "(price-costPrice)*qtyTotal");
        m.put("estimated", true);
        m.put("description", "按快照价估算的浮动盈亏（未计费用，非已实现）");
        return m;
    }

    private static Map<String, Object> positionThresholdObs(PositionFact p, PositionThresholdResolver.Resolution res,
                                                            BigDecimal tp, String pctKey, String comparator) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("costPrice", cost6(p.costPrice));
        m.put(pctKey, pct4(res.effectivePct));
        m.put("thresholdPrice", price4(tp));
        m.put("selectedPortfolioId", res.selectedPortfolioId);
        m.put("mergePolicy", "EARLIEST_TRIGGER");
        m.put("comparator", comparator);
        List<Map<String, Object>> candidates = new ArrayList<>();
        for (PositionThresholdResolver.Candidate c : res.candidates) {
            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("portfolioId", c.portfolioId);
            cm.put("pct", pct4(c.pct));
            cm.put("source", c.source);
            cm.put("thresholdPrice", price4(thresholdPrice(p.costPrice, c.pct)));
            candidates.add(cm);
        }
        m.put("candidates", candidates);
        return m;
    }

    // ------------------------------------------------------------------ hit/observation assembly

    private static void addHit(QuoteFacts f, EvalResult out, AlertRuleSpec rule, String subjectId, String accountId,
                               Map<String, Object> expected, Map<String, Object> actual, Map<String, Object> thresholdObs,
                               Map<String, Object> actualImpact, String title, String summary) {
        QuoteData q = f.quote;
        // §5.7：桶由「该规则」的 dedupe_window_minutes 与 quoteTime 推导（SECURITY 240m，POSITION 1440m）
        MarketBucketKey.Bucket bucket = MarketBucketKey.bucket(q.quoteTimeEpochMs, rule.dedupeWindowMinutes);
        String occurrenceKey = MarketBucketKey.occurrenceKey(rule.ruleCode, rule.ruleVersion, subjectId, bucket.startEpochSec);
        AlertHit hit = AlertHits.build(rule, f.event, f.detectedAtMs, subjectId, occurrenceKey,
                expected, actual, null, null, actualImpact, null, title, summary,
                accountId, q.code, null, null, null);
        hit.windowStart = bucket.startDb;
        hit.windowEnd = bucket.endDb;
        hit.lateArrival = false;
        hit.isReplay = f.isReplay || (f.event != null && f.event.replay);
        hit.observedJson = RiskJson.toJson(buildObserved(f, rule, thresholdObs));
        out.hits.add(hit);
    }

    public static Map<String, Object> buildObserved(QuoteFacts f, AlertRuleSpec rule, Map<String, Object> thresholdObs) {
        QuoteData q = f.quote;
        Map<String, Object> observed = new LinkedHashMap<>();
        observed.put("domain", "MARKET_QUOTE");
        observed.put("ruleCode", rule.ruleCode);
        MarketBucketKey.Bucket bk = MarketBucketKey.bucket(q.quoteTimeEpochMs, rule.dedupeWindowMinutes);
        Map<String, Object> bucket = new LinkedHashMap<>();
        bucket.put("start", bk.startDb);
        bucket.put("end", bk.endDb);
        bucket.put("minutes", bk.minutes);
        observed.put("bucket", bucket);
        observed.put("evaluatedAt", f.evaluatedAtDb);

        Map<String, Object> quote = new LinkedHashMap<>();
        quote.put("eventId", f.event == null ? null : f.event.eventId);
        quote.put("code", q.code);
        quote.put("price", price4(q.price));
        quote.put("prevClose", price4(q.prevClose));
        quote.put("changePct", pct4(q.changePct));
        quote.put("high", price4(q.high));
        quote.put("low", price4(q.low));
        quote.put("limitUp", price4(q.limitUp));
        quote.put("limitDown", price4(q.limitDown));
        quote.put("volume", q.volume);
        quote.put("volumeUnit", "LOT");
        quote.put("amount", amount2(q.amount));
        quote.put("quoteTime", q.quoteTimeDb);
        quote.put("fetchedAt", q.fetchedAtDb);
        quote.put("tradeDate", q.tradeDate);
        quote.put("source", q.source);
        quote.put("isPoc", q.isPoc);
        quote.put("stale", q.stale);
        quote.put("staleReason", q.staleReason);
        observed.put("quote", quote);

        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("inScope", f.scope.inScope);
        scope.put("holding", f.scope.holding);
        scope.put("manual", f.scope.manual); // boolean（Lead 定稿）
        scope.put("holdingAccounts", new ArrayList<>(f.scope.holdingAccounts));
        Map<String, Object> manualThresholds = new LinkedHashMap<>();
        manualThresholds.put("alertBelowPrice", price4(f.scope.manualBelowPrice));
        manualThresholds.put("alertAbovePrice", price4(f.scope.manualAbovePrice));
        manualThresholds.put("changePctAbs", pct4(f.scope.manualChangePctAbs));
        scope.put("manualThresholds", f.scope.manual ? manualThresholds : null);
        observed.put("scope", scope);

        List<Map<String, Object>> positions = new ArrayList<>();
        if (f.positions != null) {
            for (PositionFact p : f.positions) {
                Map<String, Object> pm = new LinkedHashMap<>();
                pm.put("accountId", p.accountId);
                pm.put("qtyTotal", p.qtyTotal);
                pm.put("qtyAvailable", p.qtyAvailable);
                pm.put("costPrice", cost6(p.costPrice));
                positions.add(pm);
            }
        }
        observed.put("positions", positions);
        observed.put("threshold", thresholdObs);
        return observed;
    }
}