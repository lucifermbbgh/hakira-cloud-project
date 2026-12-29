package com.hakira.ledger.quant.feedback;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PHASE3-12 feedback metrics calculator. Pure code: no DB or clock access.
 * One Outcome is one review outcome for one scope (e.g. one code in one review,
 * or the aggregated outcome of one review for one industry).
 */
public final class FeedbackCalculator {
    private FeedbackCalculator() {}

    public static final int WINDOW_20 = 20;

    public record Outcome(String reviewId, LocalDate reviewDate, BigDecimal netPnl,
                          BigDecimal buyAmount, BigDecimal buyFees, String exitReason) {
        public BigDecimal cost() { return nullSafe(buyAmount).add(nullSafe(buyFees)); }
        public boolean isWin() { return nullSafe(netPnl).signum() > 0; }
        public boolean isLoss() { return nullSafe(netPnl).signum() < 0; }
    }

    public record MetricDef(String code, String key) {}

    /** The response keys are the camelCase names from the PHASE3-12 proposal. */
    public static final List<MetricDef> METRICS = List.of(
            new MetricDef("FB_REVIEW_COUNT_20D", "reviewCount"),
            new MetricDef("FB_WIN_RATE_20D", "winRate"),
            new MetricDef("FB_NET_PNL_20D", "netPnl"),
            new MetricDef("FB_NET_RETURN_20D", "netReturn"),
            new MetricDef("FB_PROFIT_FACTOR_20D", "profitFactor"),
            new MetricDef("FB_AVG_WIN_20D", "avgWin"),
            new MetricDef("FB_AVG_LOSS_20D", "avgLoss"),
            new MetricDef("FB_LOSS_STREAK", "lossStreak"),
            new MetricDef("FB_STOP_LOSS_COUNT_20D", "stopLossCount"),
            new MetricDef("FB_PCT_STOPPED_20D", "pctStopped"),
            new MetricDef("FB_DAYS_SINCE_LAST_LOSS", "daysSinceLastLoss"));

    private static final int SCALE = 8;

    private static BigDecimal nullSafe(BigDecimal value) { return value == null ? BigDecimal.ZERO : value; }
    private static BigDecimal scale(BigDecimal value) { return value == null ? null : value.setScale(SCALE, RoundingMode.HALF_UP); }

    /** Last {@code windowDays} open trading dates up to and including asOf. */
    public static List<LocalDate> windowTradeDates(List<LocalDate> tradeDates, LocalDate asOf, int windowDays) {
        List<LocalDate> upTo = new ArrayList<>();
        for (LocalDate d : tradeDates) {
            if (d != null && !d.isAfter(asOf)) upTo.add(d);
        }
        if (upTo.isEmpty()) return List.of();
        int from = Math.max(0, upTo.size() - Math.max(1, windowDays));
        return new ArrayList<>(upTo.subList(from, upTo.size()));
    }

    /** Outcomes visible at close of asOf whose review_date is inside the trailing window. */
    public static List<Outcome> selectWindow(List<Outcome> all, List<LocalDate> tradeDates, LocalDate asOf, int windowDays) {
        List<LocalDate> dates = windowTradeDates(tradeDates, asOf, windowDays);
        if (dates.isEmpty()) return List.of();
        LocalDate from = dates.get(0);
        List<Outcome> selected = new ArrayList<>();
        for (Outcome o : all) {
            if (o == null || o.reviewDate() == null) continue;
            if (!o.reviewDate().isBefore(from) && !o.reviewDate().isAfter(asOf)) selected.add(o);
        }
        selected.sort(Comparator.comparing(Outcome::reviewDate).thenComparing(Outcome::reviewId));
        return selected;
    }

    /**
     * Compute all feedback metrics for one scope.
     * Returned map keys are {@link #METRICS} keys. An empty sample returns null values
     * (not zero) for every metric; callers persist sample_count separately.
     */
    public static Map<String, BigDecimal> calculate(List<Outcome> outcomes, List<LocalDate> tradeDates, LocalDate asOf) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        for (MetricDef def : METRICS) out.put(def.key(), null);
        if (outcomes == null || outcomes.isEmpty()) return out;

        int n = outcomes.size();
        BigDecimal sumPnl = BigDecimal.ZERO;
        BigDecimal sumCost = BigDecimal.ZERO;
        BigDecimal winSum = BigDecimal.ZERO;
        BigDecimal lossSum = BigDecimal.ZERO;
        int wins = 0, losses = 0, stops = 0;
        for (Outcome o : outcomes) {
            BigDecimal pnl = nullSafe(o.netPnl());
            sumPnl = sumPnl.add(pnl);
            sumCost = sumCost.add(o.cost());
            if (o.isWin()) { wins++; winSum = winSum.add(pnl); }
            if (o.isLoss()) { losses++; lossSum = lossSum.add(pnl); }
            if ("STOP_LOSS".equals(o.exitReason())) stops++;
        }
        out.put("reviewCount", BigDecimal.valueOf(n));
        out.put("winRate", scale(BigDecimal.valueOf(wins).divide(BigDecimal.valueOf(n), MathContext.DECIMAL128)));
        out.put("netPnl", scale(sumPnl));
        out.put("netReturn", sumCost.signum() == 0 ? null : scale(sumPnl.divide(sumCost, MathContext.DECIMAL128)));
        out.put("profitFactor", lossSum.signum() == 0 ? null : scale(winSum.divide(lossSum.abs(), MathContext.DECIMAL128)));
        out.put("avgWin", wins == 0 ? null : scale(winSum.divide(BigDecimal.valueOf(wins), MathContext.DECIMAL128)));
        out.put("avgLoss", losses == 0 ? null : scale(lossSum.divide(BigDecimal.valueOf(losses), MathContext.DECIMAL128)));
        out.put("stopLossCount", BigDecimal.valueOf(stops));
        out.put("pctStopped", scale(BigDecimal.valueOf(stops).divide(BigDecimal.valueOf(n), MathContext.DECIMAL128)));

        List<Outcome> desc = new ArrayList<>(outcomes);
        desc.sort(Comparator.comparing(Outcome::reviewDate).thenComparing(Outcome::reviewId).reversed());
        int streak = 0;
        for (Outcome o : desc) {
            if (o.isLoss()) streak++; else break;
        }
        out.put("lossStreak", BigDecimal.valueOf(streak));

        LocalDate lastLoss = null;
        for (Outcome o : outcomes) {
            if (o.isLoss() && (lastLoss == null || o.reviewDate().isAfter(lastLoss))) lastLoss = o.reviewDate();
        }
        if (lastLoss != null) {
            long days = 0;
            for (LocalDate d : tradeDates) {
                if (!d.isAfter(asOf) && d.isAfter(lastLoss)) days++;
            }
            out.put("daysSinceLastLoss", BigDecimal.valueOf(days));
        }
        return out;
    }

    /** Stable SHA-256 over the scope outcomes; same inputs reproduce the same digest. */
    public static String digest(List<Outcome> outcomes) {
        List<Outcome> sorted = new ArrayList<>(outcomes);
        sorted.sort(Comparator.comparing(Outcome::reviewId).thenComparing(Outcome::reviewDate));
        StringBuilder sb = new StringBuilder();
        for (Outcome o : sorted) {
            sb.append(o.reviewId()).append('|').append(o.reviewDate()).append('|')
              .append(o.netPnl()).append('|').append(o.buyAmount()).append('|')
              .append(o.buyFees()).append('|').append(o.exitReason()).append('\n');
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
