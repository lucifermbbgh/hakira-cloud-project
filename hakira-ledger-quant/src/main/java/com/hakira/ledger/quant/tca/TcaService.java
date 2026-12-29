package com.hakira.ledger.quant.tca;

import com.hakira.ledger.quant.evaluation.v2.EvaluationV2Service;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * PHASE3-12 TCA read model. All inputs are the stored trade orders/fills limited to business
 * date <= asOf. It never writes an order, fill, decision, rule or evaluation.
 */
@Service
@RequiredArgsConstructor
public class TcaService {
    static final String STANDARD = "TCA_V1";
    static final String SCHEMA_VERSION = "tca-execution-quality-v1";
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private final JdbcTemplate jdbc;
    private final EvaluationV2Service evaluationV2;

    public Map<String,Object> summary(String accountId, String fromDate, String toDate, String asOf) {
        String min = jdbc.queryForObject("SELECT DATE_FORMAT(MIN(trade_date),'%Y-%m-%d') FROM trade_order WHERE account_id=? AND source='STRATEGY'", String.class, accountId);
        if (min == null) return empty(accountId, fromDate, toDate, asOf, "NO_DATA");
        String max = jdbc.queryForObject("SELECT DATE_FORMAT(MAX(trade_date),'%Y-%m-%d') FROM trade_order WHERE account_id=? AND source='STRATEGY'", String.class, accountId);
        LocalDate from = fromDate == null || fromDate.isBlank() ? LocalDate.parse(min) : LocalDate.parse(fromDate.trim());
        LocalDate to = toDate == null || toDate.isBlank() ? LocalDate.parse(max) : LocalDate.parse(toDate.trim());
        LocalDate cutoff = asOf == null || asOf.isBlank() ? to : LocalDate.parse(asOf.trim());
        LocalDate effective = to.isAfter(cutoff) ? cutoff : to;
        if (effective.isBefore(from)) return empty(accountId, fromDate, toDate, asOf, "NO_DATA");

        List<Map<String,Object>> raw = jdbc.queryForList(ORDER_SQL, accountId, from, effective);
        List<Row> rows = new ArrayList<>();
        for (Map<String,Object> m : raw) rows.add(Row.of(m));
        long excluded = jdbc.queryForObject("SELECT COUNT(*) FROM trade_order WHERE account_id=? AND trade_date>=? AND trade_date<=? AND COALESCE(source,'') <> 'STRATEGY'", Long.class, accountId, from, effective);

        Agg all = new Agg();
        Map<String,Agg> policies = new LinkedHashMap<>();
        for (String p : List.of("NEXT_OPEN","INTRADAY_BF","UNCLASSIFIED_POLICY")) policies.put(p, new Agg());
        Map<String,Agg> sides = new LinkedHashMap<>(); for (String s : List.of("BUY","SELL")) sides.put(s, new Agg());
        for (Row r : rows) {
            all.add(r);
            policies.computeIfAbsent(r.policy, k -> new Agg()).add(r);
            sides.computeIfAbsent(r.side, k -> new Agg()).add(r);
        }

        List<String> warnings = new ArrayList<>();
        if (excluded > 0) warnings.add("NON_STRATEGY_ORDER_EXCLUDED_" + excluded);
        boolean intraday = rows.stream().anyMatch(x -> "INTRADAY_BF".equals(x.policy));
        if (intraday) warnings.add("INTRADAY_BF_NO_INDEPENDENT_BENCHMARK");
        boolean unclassified = rows.stream().anyMatch(x -> "UNCLASSIFIED_POLICY".equals(x.policy));
        if (unclassified) warnings.add("UNCLASSIFIED_POLICY_EXCLUDED_FROM_SLIPPAGE");
        if (!cutoff.equals(to)) warnings.add("TO_DATE_CLIPPED_TO_ASOF");
        warnings.add("CURRENT_ORDER_STATUS_NOT_RECONSTRUCTED_HISTORICALLY");
        warnings.add("DECISION_REFERENCE_MOVE_IS_NOT_EXECUTION_SLIPPAGE");

        EquityInfo eq = averageEquity(accountId, from, effective, warnings);
        BigDecimal gross = all.filledAmount;
        BigDecimal turnover = eq == null ? null : TcaCalculator.ratio(gross, eq.average);

        Map<String,Object> out = new LinkedHashMap<>();
        out.put("standard", STANDARD); out.put("schemaVersion", SCHEMA_VERSION);
        out.put("status", rows.isEmpty() ? "NO_DATA" : "OK");
        out.put("accountId", accountId); out.put("fromDate", from.toString()); out.put("requestedToDate", to.toString());
        out.put("asOfDate", cutoff.toString()); out.put("effectiveToDate", effective.toString());
        out.put("source", "STRATEGY"); out.put("excludedNonStrategyOrders", excluded);

        Map<String,Object> overview = view(all);
        overview.put("turnoverDefinition", "gross filled notional (BUY+SELL) / average daily equity; not annualized");
        overview.put("averageEquity", eq == null ? null : eq.average);
        overview.put("averageEquitySampleDays", eq == null ? null : eq.days);
        overview.put("turnoverRate", turnover);
        out.put("overview", overview);

        List<Map<String,Object>> byPolicy = new ArrayList<>();
        for (Map.Entry<String,Agg> e : policies.entrySet()) {
            if (e.getValue().orderCount == 0) continue;
            Map<String,Object> v = view(e.getValue());
            v.put("policy", e.getKey());
            v.put("benchmarkStatus", "NEXT_OPEN".equals(e.getKey()) ? "DAILY_OPEN" : ("INTRADAY_BF".equals(e.getKey()) ? "NO_INDEPENDENT_BENCHMARK" : "NO_EXECUTION_POLICY"));
            byPolicy.add(v);
        }
        out.put("byPolicy", byPolicy);

        List<Map<String,Object>> bySide = new ArrayList<>();
        for (String s : List.of("BUY","SELL")) { Map<String,Object> v = view(sides.get(s)); v.put("side", s); bySide.add(v); }
        out.put("bySide", bySide);

        Map<String,Object> slip = new LinkedHashMap<>();
        slip.put("benchmark", "market_daily_bar.open"); slip.put("policy", "NEXT_OPEN");
        slip.put("comparableOrderCount", all.comparableCount);
        slip.put("coverageOfFilledStrategyOrders", TcaCalculator.ratio(all.comparableCount, all.filledOrderCount));
        slip.put("qtyWeightedAverageSlippageBps", all.weightedBps());
        slip.put("simpleAverageSlippageBps", all.simpleAverageBps());
        slip.put("implementationShortfallAmount", all.shortfall.compareTo(ZERO) == 0 && all.comparableCount == 0 ? null : all.shortfall.setScale(2, java.math.RoundingMode.HALF_UP));
        slip.put("definition", "signed adverse cost: BUY (fill-open)*qty; SELL (open-fill)*qty; positive = adverse");
        List<Map<String,Object>> ss = new ArrayList<>();
        for (String s : List.of("BUY","SELL")) { Agg a=sides.get(s); Map<String,Object> v=new LinkedHashMap<>(); v.put("side",s); v.put("comparableOrderCount",a.comparableCount); v.put("qtyWeightedAverageSlippageBps", a.weightedBps()); v.put("implementationShortfallAmount", a.comparableCount==0?null:a.shortfall.setScale(2, java.math.RoundingMode.HALF_UP)); ss.add(v); }
        slip.put("bySide", ss);
        out.put("slippage", slip);

        Map<String,Object> ref = new LinkedHashMap<>();
        ref.put("basis", "BUY filled orders vs quant_decision_item.reference_price");
        ref.put("note", "INFORMATIONAL_ONLY: includes signal-to-open price movement, NOT execution slippage");
        ref.put("orderCount", all.referenceCount); ref.put("qty", all.referenceQty);
        ref.put("adverseMoveAmount", all.referenceCount == 0 ? null : all.referenceMove.setScale(2, java.math.RoundingMode.HALF_UP));
        ref.put("qtyWeightedMoveBps", all.referenceWeightedBps());
        out.put("decisionReference", ref);

        out.put("unfilledReasons", unfilledReasons(rows));
        out.put("warnings", warnings);
        return out;
    }

    private EquityInfo averageEquity(String accountId, LocalDate from, LocalDate to, List<String> warnings) {
        try {
            Map<String,Object> ev = evaluationV2.evaluate(accountId, from.toString(), to.toString(), "IDX-000300", ZERO);
            Object dailyObj = ev.get("daily");
            if (!(dailyObj instanceof List<?> daily) || daily.isEmpty()) return null;
            BigDecimal sum = ZERO; int n = 0;
            for (Object o : daily) {
                if (o instanceof Map<?,?> m) {
                    Object x = m.get("equity");
                    if (x != null) { sum = sum.add(new BigDecimal(x.toString())); n++; }
                }
            }
            return n == 0 ? null : new EquityInfo(sum.divide(BigDecimal.valueOf(n), 2, java.math.RoundingMode.HALF_UP), n);
        } catch (RuntimeException ex) {
            warnings.add("AVERAGE_EQUITY_UNAVAILABLE");
            return null;
        }
    }

    private static Map<String,Object> view(Agg a) {
        Map<String,Object> v = new LinkedHashMap<>();
        v.put("orderCount", a.orderCount); v.put("filledOrderCount", a.filledOrderCount); v.put("cancelledOrderCount", a.cancelledOrderCount);
        v.put("unfilledOrderCount", a.orderCount - a.filledOrderCount);
        v.put("orderFillRate", TcaCalculator.ratio(a.filledOrderCount, a.orderCount));
        v.put("requestedQty", a.requestedQty); v.put("filledQty", a.filledQty);
        v.put("quantityFillRate", TcaCalculator.ratio(a.filledQty, a.requestedQty));
        v.put("plannedBuyQty", a.plannedBuyQty); v.put("filledBuyQtyVsPlan", a.filledBuyQty);
        v.put("buyPlanFillRate", TcaCalculator.ratio(a.filledBuyQty, a.plannedBuyQty));
        v.put("feeAmount", a.fee.setScale(2, java.math.RoundingMode.HALF_UP));
        v.put("filledAmount", a.filledAmount.setScale(2, java.math.RoundingMode.HALF_UP));
        v.put("buyAmount", a.buyAmount.setScale(2, java.math.RoundingMode.HALF_UP));
        v.put("sellAmount", a.sellAmount.setScale(2, java.math.RoundingMode.HALF_UP));
        v.put("comparableOrderCount", a.comparableCount);
        v.put("qtyWeightedAverageSlippageBps", a.weightedBps());
        v.put("simpleAverageSlippageBps", a.simpleAverageBps());
        v.put("implementationShortfallAmount", a.comparableCount == 0 ? null : a.shortfall.setScale(2, java.math.RoundingMode.HALF_UP));
        return v;
    }

    private static List<Map<String,Object>> unfilledReasons(List<Row> rows) {
        Map<String, Map<String,Object>> groups = new LinkedHashMap<>();
        for (Row r : rows) {
            if ("FILLED".equals(r.status)) continue;
            String k = r.status + "||" + (r.rejectReason == null ? "" : r.rejectReason) + "||" + r.policy;
            Map<String,Object> g = groups.computeIfAbsent(k, x -> {
                Map<String,Object> m = new LinkedHashMap<>(); m.put("status", r.status); m.put("reason", r.rejectReason == null ? "UNSPECIFIED" : r.rejectReason); m.put("policy", r.policy); m.put("opsDetail", r.cancelDetail); m.put("orderCount", 0); m.put("requestedQty", 0L); m.put("unfilledQty", 0L); return m;
            });
            g.put("orderCount", ((Number)g.get("orderCount")).intValue() + 1);
            g.put("requestedQty", ((Number)g.get("requestedQty")).longValue() + r.qty);
            g.put("unfilledQty", ((Number)g.get("unfilledQty")).longValue() + (r.qty - r.filledQty));
        }
        return new ArrayList<>(groups.values());
    }

    private static Map<String,Object> empty(String account, String from, String to, String asOf, String status) {
        Map<String,Object> m = new LinkedHashMap<>();
        m.put("standard", STANDARD); m.put("schemaVersion", SCHEMA_VERSION); m.put("status", status);
        m.put("accountId", account); m.put("fromDate", from); m.put("requestedToDate", to); m.put("asOfDate", asOf);
        m.put("warnings", List.of("NO_STRATEGY_ORDERS_IN_RANGE")); return m;
    }

    private static final String ORDER_SQL =
        "SELECT o.order_id,o.code,o.side,o.execution_policy,o.status,o.qty,o.filled_qty,o.avg_fill_price," +
        "o.filled_amount,o.reject_reason,o.trade_date,o.decision_id,o.source,b.open AS daily_open," +
        "i.planned_qty AS planned_qty,i.reference_price AS reference_price," +
        "COALESCE(f.fee_amount,0) AS fee_amount,COALESCE(f.fill_amount_sum,0) AS fill_amount_sum," +
        "l.detail AS cancel_detail " +
        "FROM trade_order o " +
        "LEFT JOIN market_daily_bar b ON b.code=o.code AND b.trade_date=o.trade_date " +
        "LEFT JOIN quant_decision_item i ON i.decision_id=o.decision_id AND i.code=o.code " +
        "LEFT JOIN (SELECT order_id,SUM(commission+stamp_duty+transfer_fee) fee_amount,SUM(amount) fill_amount_sum FROM trade_fill GROUP BY order_id) f ON f.order_id=o.order_id " +
        "LEFT JOIN (SELECT entity_id,MAX(detail) detail FROM trade_ops_log WHERE action='ORDER_CANCELLED' GROUP BY entity_id) l ON l.entity_id=o.order_id " +
        "WHERE o.account_id=? AND o.trade_date>=? AND o.trade_date<=? AND o.source='STRATEGY' " +
        "ORDER BY o.trade_date,o.order_id";

    private record EquityInfo(BigDecimal average, int days) {}

    private static final class Agg {
        int orderCount, filledOrderCount, cancelledOrderCount, comparableCount, referenceCount;
        long requestedQty, filledQty, plannedBuyQty, filledBuyQty, referenceQty;
        BigDecimal fee=ZERO, filledAmount=ZERO, buyAmount=ZERO, sellAmount=ZERO;
        BigDecimal shortfall=ZERO, benchmarkNotional=ZERO, bpsSum=ZERO, referenceMove=ZERO, referenceNotional=ZERO;
        void add(Row r) {
            orderCount++; if ("FILLED".equals(r.status)) filledOrderCount++; if ("CANCELLED".equals(r.status)) cancelledOrderCount++;
            requestedQty += r.qty; filledQty += r.filledQty; fee = fee.add(r.fee); filledAmount = filledAmount.add(r.fillAmount);
            if ("BUY".equals(r.side)) buyAmount = buyAmount.add(r.fillAmount); else if ("SELL".equals(r.side)) sellAmount = sellAmount.add(r.fillAmount);
            if (r.plannedQty != null && "BUY".equals(r.side)) { plannedBuyQty += r.plannedQty; filledBuyQty += r.filledQty; }
            if (r.slipBps != null) { comparableCount++; shortfall = shortfall.add(r.slipAmount); benchmarkNotional = benchmarkNotional.add(r.benchmarkNotional); bpsSum = bpsSum.add(r.slipBps); }
            if (r.referenceMove != null) { referenceCount++; referenceQty += r.filledQty; referenceMove = referenceMove.add(r.referenceMove); referenceNotional = referenceNotional.add(r.referenceNotional); }
        }
        BigDecimal weightedBps() { return TcaCalculator.weightedBps(shortfall, benchmarkNotional); }
        BigDecimal simpleAverageBps() { return comparableCount == 0 ? null : bpsSum.divide(BigDecimal.valueOf(comparableCount), 4, java.math.RoundingMode.HALF_UP); }
        BigDecimal referenceWeightedBps() { return TcaCalculator.weightedBps(referenceMove, referenceNotional); }
    }

    private static final class Row {
        String orderId, code, side, policy, status, rejectReason, cancelDetail;
        long qty, filledQty; Integer plannedQty; BigDecimal fee=ZERO, fillAmount=ZERO;
        BigDecimal slipBps, slipAmount, benchmarkNotional, referenceMove, referenceNotional;
        static Row of(Map<String,Object> m) {
            Row r = new Row();
            r.orderId = str(m,"order_id"); r.code = str(m,"code"); r.side = str(m,"side"); r.status = str(m,"status");
            String p = str(m,"execution_policy"); r.policy = p == null || p.isBlank() ? "UNCLASSIFIED_POLICY" : p;
            r.rejectReason = str(m,"reject_reason"); r.cancelDetail = str(m,"cancel_detail");
            r.qty = lng(m,"qty"); r.filledQty = lng(m,"filled_qty");
            r.plannedQty = m.get("planned_qty") == null ? null : ((Number)m.get("planned_qty")).intValue();
            r.fee = dec(m,"fee_amount") == null ? ZERO : dec(m,"fee_amount");
            r.fillAmount = dec(m,"fill_amount_sum") == null ? ZERO : dec(m,"fill_amount_sum");
            BigDecimal avg = dec(m,"avg_fill_price"); BigDecimal open = dec(m,"daily_open");
            boolean eligible = "NEXT_OPEN".equals(r.policy) && "FILLED".equals(r.status) && r.filledQty > 0 && avg != null && open != null && open.signum() > 0;
            if (eligible) {
                r.slipBps = TcaCalculator.slippageBps(r.side, avg, open);
                r.slipAmount = TcaCalculator.shortfallAmount(r.side, avg, open, r.filledQty);
                r.benchmarkNotional = open.multiply(BigDecimal.valueOf(r.filledQty));
            }
            BigDecimal ref = dec(m,"reference_price");
            if ("BUY".equals(r.side) && "FILLED".equals(r.status) && r.filledQty > 0 && avg != null && ref != null && ref.signum() > 0) {
                r.referenceMove = TcaCalculator.shortfallAmount("BUY", avg, ref, r.filledQty);
                r.referenceNotional = ref.multiply(BigDecimal.valueOf(r.filledQty));
            }
            return r;
        }
        private static String str(Map<String,Object> m, String key) { Object v = val(m,key); return v == null ? null : String.valueOf(v); }
        private static long lng(Map<String,Object> m, String key) { Object v = val(m,key); return v == null ? 0L : ((Number)v).longValue(); }
        private static BigDecimal dec(Map<String,Object> m, String key) { Object v = val(m,key); return v == null ? null : new BigDecimal(String.valueOf(v)); }
        private static Object val(Map<String,Object> m, String key) {
            if (m.containsKey(key)) return m.get(key);
            for (Map.Entry<String,Object> e : m.entrySet()) if (e.getKey().equalsIgnoreCase(key)) return e.getValue();
            return null;
        }
    }
}
