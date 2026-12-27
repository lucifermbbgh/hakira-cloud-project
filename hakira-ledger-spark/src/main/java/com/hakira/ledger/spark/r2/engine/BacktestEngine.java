package com.hakira.ledger.spark.r2.engine;

import com.hakira.ledger.spark.r2.support.R2JobException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * PHASE3-08 回测主循环（详设 §5.5–§5.11）：NEXT_OPEN 同口径；D 为 [start,end] 开市日（K+1 行）。
 * 确定性：BigDecimal 固定顺序；Signal/Score double 后 2 位 HALF_UP；逐仓 round2→Σ→equity 单一聚合。
 */
public final class BacktestEngine {
    private BacktestEngine() {}

    private static final BigDecimal ZERO2 = new BigDecimal("0.00");
    private static final BigDecimal ONE = BigDecimal.ONE;
    private static final int LOT = 100;

    public record Bar(String code, LocalDate tradeDate, BigDecimal open, BigDecimal close,
                      Long volume, String tradeStatus) {}

    public record InitialPosition(String code, int qty, BigDecimal avgCost) {}

    /**
     * factorValues 的第一层 key 必须是 metricCode@metricVersion（同 metricCode 多版本不得覆盖）。
     */
    public record Input(List<LocalDate> tradingDays,
                        List<String> universeCodes,
                        Map<LocalDate, Map<String, Bar>> bars,
                        Map<String, Map<LocalDate, Map<String, BigDecimal>>> factorValues,
                        StrategySignalEvaluator.StrategySpec spec,
                        BigDecimal initialCash,
                        List<InitialPosition> initialPositions,
                        BigDecimal initialEquity,
                        BigDecimal participationRate,
                        BacktestFeeModel feeModel,
                        Map<LocalDate, BigDecimal> benchmarkClose) {}

    public record EquityRow(LocalDate tradeDate, BigDecimal equity, BigDecimal equityIndex,
                            BigDecimal cash, BigDecimal positionValue, BigDecimal dailyReturn,
                            BigDecimal benchmarkValue, BigDecimal benchmarkIndex,
                            BigDecimal benchmarkDailyReturn, BigDecimal drawdown,
                            int holdingsCount, BigDecimal buyAmount, BigDecimal sellAmount,
                            BigDecimal fees) {}

    public record TradeRow(int tradeSeq, LocalDate signalDate, LocalDate executionDate, String code,
                           String side, String triggerCode, int requestedQty, int filledQty,
                           int expiredQty, BigDecimal price, BigDecimal amount,
                           BigDecimal commission, BigDecimal stampDuty, BigDecimal transferFee,
                           String status, String reasonCode, Integer rankNo,
                           BigDecimal targetWeight, Map<String, Object> detail) {}

    public record PositionRow(LocalDate tradeDate, String code, int qty, BigDecimal avgCost,
                              LocalDate entryDate, BigDecimal valuationPrice, LocalDate priceDate,
                              BigDecimal marketValue, BigDecimal weight) {}

    public record Outcome(List<EquityRow> equity, List<TradeRow> trades,
                          List<PositionRow> positions, Map<String, Object> metrics,
                          List<Map<String, Object>> warnings) {}

    private static final class Pos {
        String code; int qty; BigDecimal avgCost; LocalDate entryDate;
        Pos(String code, int qty, BigDecimal avgCost, LocalDate entryDate) {
            this.code = code; this.qty = qty; this.avgCost = avgCost; this.entryDate = entryDate;
        }
    }

    private record Price(BigDecimal price, LocalDate date) {}

    private record Order(LocalDate signalDate, LocalDate executionDate, String code, String side,
                         String triggerCode, int requestedQty, Integer rankNo,
                         BigDecimal targetWeight, boolean skipped) {}

    private static final class State {
        BigDecimal cash;
        TreeMap<String, Pos> positions = new TreeMap<>();
        Map<String, Price> lastPrice = new HashMap<>();
        int tradeSeq = 0;
        List<TradeRow> trades = new ArrayList<>();
        List<EquityRow> equity = new ArrayList<>();
        List<PositionRow> positionRows = new ArrayList<>();
        List<Map<String, Object>> warnings = new ArrayList<>();
        BigDecimal dayBuy = ZERO2, daySell = ZERO2, dayFees = ZERO2;
    }

    public static Outcome run(Input in) {
        List<LocalDate> D = in.tradingDays();
        int K = D.size() - 1;
        if (K < 1) throw new R2JobException("BACKTEST_WINDOW_TOO_SHORT", "tradingDays=" + D.size());
        Map<LocalDate, Integer> dayIndex = new HashMap<>();
        for (int i = 0; i < D.size(); i++) dayIndex.put(D.get(i), i);

        State st = new State();
        st.cash = in.initialCash().setScale(2, RoundingMode.HALF_UP);
        for (InitialPosition ip : in.initialPositions() == null ? List.<InitialPosition>of() : in.initialPositions()) {
            if (ip.code() == null || ip.qty() <= 0 || ip.qty() % LOT != 0
                    || ip.avgCost() == null || ip.avgCost().signum() <= 0) {
                throw new R2JobException("INVALID_INITIAL_STATE", "bad initial position " + ip.code());
            }
            if (st.positions.containsKey(ip.code())) {
                throw new R2JobException("INVALID_INITIAL_STATE", "duplicate initial position " + ip.code());
            }
            st.positions.put(ip.code(), new Pos(ip.code(), ip.qty(), ip.avgCost(), D.get(0)));
        }
        Map<String, Bar> firstBars = in.bars().getOrDefault(D.get(0), Map.of());
        BigDecimal initialCalc = st.cash;
        for (Pos p : st.positions.values()) {
            Bar b = firstBars.get(p.code);
            if (b == null || b.close() == null || b.close().signum() <= 0) {
                throw new R2JobException("INITIAL_STATE_VALUATION_FAILED", "no close at start for " + p.code);
            }
            initialCalc = initialCalc.add(BacktestAccounting.marketValue(p.qty, b.close()));
        }
        if (initialCalc.compareTo(in.initialEquity()) != 0) {
            throw new R2JobException("INITIAL_EQUITY_MISMATCH",
                    "computed=" + initialCalc + " recorded=" + in.initialEquity());
        }

        Map<LocalDate, BacktestBenchmark.Row> bench = BacktestBenchmark.compute(D, in.benchmarkClose());
        List<String> universe = new ArrayList<>(in.universeCodes());
        java.util.Collections.sort(universe);

        List<Order> pending = new ArrayList<>();
        BigDecimal peak = in.initialEquity();
        BigDecimal prevEquity = null;

        for (int i = 0; i <= K; i++) {
            LocalDate today = D.get(i);
            Map<String, Bar> todayBars = in.bars().getOrDefault(today, Map.of());
            st.dayBuy = ZERO2; st.daySell = ZERO2; st.dayFees = ZERO2;

            if (i > 0 && !pending.isEmpty()) {
                List<Order> orders = new ArrayList<>(pending);
                pending.clear();
                orders.sort(Comparator.comparingInt((Order o) -> "SELL".equals(o.side()) ? 0 : 1)
                        .thenComparingInt(o -> "SELL".equals(o.side()) ? 0
                                : (o.rankNo() == null ? Integer.MAX_VALUE : o.rankNo()))
                        .thenComparing(Order::code));
                for (Order o : orders) executeOrder(st, o, today, todayBars, in);
            }

            for (Bar b : todayBars.values()) {
                if (b.close() != null && b.close().signum() > 0) {
                    st.lastPrice.put(b.code(), new Price(b.close(), today));
                }
            }

            Map<String, BigDecimal> mvByCode = new LinkedHashMap<>();
            BigDecimal positionValue = ZERO2;
            for (Pos p : st.positions.values()) {
                Price pp = st.lastPrice.get(p.code);
                if (pp == null) throw new R2JobException("BACKTEST_ACCOUNTING_INVARIANT_FAILED",
                        "no valuation price for held " + p.code + " at " + today);
                BigDecimal mv = BacktestAccounting.marketValue(p.qty, pp.price);
                mvByCode.put(p.code, mv);
                positionValue = positionValue.add(mv);
            }
            positionValue = positionValue.setScale(2, RoundingMode.HALF_UP);
            BigDecimal equity = BacktestAccounting.equity(st.cash, positionValue);
            BacktestAccounting.require(equity.compareTo(st.cash.add(positionValue)) == 0,
                    "equity != cash + positionValue at " + today);
            BacktestAccounting.require(st.cash.signum() >= 0, "negative cash at " + today);
            for (Pos p : st.positions.values()) {
                BacktestAccounting.require(p.qty > 0 && p.qty % LOT == 0, "bad qty for " + p.code);
            }
            if (i == 0 && equity.compareTo(in.initialEquity()) != 0) {
                throw new R2JobException("INITIAL_EQUITY_MISMATCH",
                        "loop equity_0=" + equity + " recorded=" + in.initialEquity());
            }

            BigDecimal dailyReturn = prevEquity == null ? null
                    : equity.divide(prevEquity, 16, RoundingMode.HALF_UP).subtract(ONE)
                            .setScale(10, RoundingMode.HALF_UP);
            BigDecimal equityIndex = equity.divide(in.initialEquity(), 16, RoundingMode.HALF_UP)
                    .setScale(10, RoundingMode.HALF_UP);
            if (equity.compareTo(peak) > 0) peak = equity;
            BigDecimal drawdown = peak.signum() <= 0 ? BacktestAccounting.ZERO10
                    : peak.subtract(equity).divide(peak, 16, RoundingMode.HALF_UP)
                            .setScale(10, RoundingMode.HALF_UP);
            BacktestBenchmark.Row br = bench.get(today);
            if (br == null) throw new R2JobException("BENCHMARK_DATA_INCOMPLETE", "missing benchmark at " + today);

            st.equity.add(new EquityRow(today, equity, equityIndex, st.cash, positionValue,
                    dailyReturn, br.value(), br.index(), br.dailyReturn(), drawdown,
                    st.positions.size(), st.dayBuy.setScale(2, RoundingMode.HALF_UP),
                    st.daySell.setScale(2, RoundingMode.HALF_UP), st.dayFees.setScale(2, RoundingMode.HALF_UP)));

            for (Pos p : st.positions.values()) {
                Price pp = st.lastPrice.get(p.code);
                BigDecimal mv = mvByCode.get(p.code);
                BigDecimal weight = equity.signum() > 0
                        ? mv.divide(equity, 8, RoundingMode.HALF_UP) : null;
                st.positionRows.add(new PositionRow(today, p.code, p.qty, p.avgCost.setScale(6, RoundingMode.HALF_UP),
                        p.entryDate, pp.price(), pp.date(), mv, weight));
            }

            if (i < K) {
                Map<String, String> exits = evaluateExits(st, today, i, dayIndex, in.spec().exitPolicy());
                boolean rebalance = in.spec().rebalance().isRebalanceDay(i);
                List<Order> next = new ArrayList<>();
                if (rebalance) {
                    Map<String, Map<String, BigDecimal>> todayValues = new HashMap<>();
                    for (Map.Entry<String, Map<LocalDate, Map<String, BigDecimal>>> e : in.factorValues().entrySet()) {
                        todayValues.put(e.getKey(), e.getValue().getOrDefault(today, Map.of()));
                    }
                    StrategySignalEvaluator.Selection sel = StrategySignalEvaluator.evaluate(
                            in.spec(), universe, todayValues);
                    for (Map<String, Object> w : sel.warnings()) addWarningOnce(st.warnings, w);
                    Map<String, StrategySignalEvaluator.Selected> target = new LinkedHashMap<>();
                    for (StrategySignalEvaluator.Selected s : sel.selected()) {
                        if (!exits.containsKey(s.code())) target.put(s.code(), s);
                    }
                    Set<String> keys = new HashSet<>();
                    for (Pos p : st.positions.values()) {
                        Order o = null;
                        if (exits.containsKey(p.code)) {
                            o = new Order(today, D.get(i + 1), p.code, "SELL", exits.get(p.code),
                                    p.qty, null, null, false);
                        } else if (target.containsKey(p.code)) {
                            StrategySignalEvaluator.Selected s = target.get(p.code);
                            Bar b = todayBars.get(p.code);
                            if (b == null || b.close() == null || b.close().signum() <= 0) continue;
                            int tq = targetQty(equity, s.weight(), b.close());
                            if (tq < p.qty) {
                                o = new Order(today, D.get(i + 1), p.code, "SELL", "REBALANCE",
                                        p.qty - tq, null, null, false);
                            } else if (tq > p.qty) {
                                o = new Order(today, D.get(i + 1), p.code, "BUY", "REBALANCE",
                                        tq - p.qty, s.rankNo(), s.weight(), false);
                            }
                        } else {
                            o = new Order(today, D.get(i + 1), p.code, "SELL", "REBALANCE",
                                    p.qty, null, null, false);
                        }
                        if (o != null) addOrder(next, keys, o);
                    }
                    for (StrategySignalEvaluator.Selected s : target.values()) {
                        if (st.positions.containsKey(s.code())) continue;
                        Bar b = todayBars.get(s.code());
                        if (b == null || b.close() == null || b.close().signum() <= 0) continue;
                        int tq = targetQty(equity, s.weight(), b.close());
                        if (tq > 0) {
                            addOrder(next, keys, new Order(today, D.get(i + 1), s.code(), "BUY",
                                    "REBALANCE", tq, s.rankNo(), s.weight(), false));
                        } else if (s.weight() != null && s.weight().signum() > 0) {
                            addOrder(next, keys, new Order(today, D.get(i + 1), s.code(), "BUY",
                                    "REBALANCE", 0, s.rankNo(), s.weight(), true));
                        }
                    }
                } else {
                    Set<String> keys = new HashSet<>();
                    for (Pos p : st.positions.values()) {
                        if (exits.containsKey(p.code)) {
                            addOrder(next, keys, new Order(today, D.get(i + 1), p.code, "SELL",
                                    exits.get(p.code), p.qty, null, null, false));
                        }
                    }
                }
                pending = next;
            }
            prevEquity = equity;
        }

        Map<String, Object> metrics = BacktestMetrics.compute(st.equity, st.trades);
        return new Outcome(st.equity, st.trades, st.positionRows, metrics, st.warnings);
    }

    private static void addOrder(List<Order> out, Set<String> keys, Order o) {
        String key = o.signalDate() + "|" + o.code() + "|" + o.side();
        if (!keys.add(key)) {
            throw new R2JobException("TRADE_KEY_DUPLICATE", "duplicate order key " + key);
        }
        out.add(o);
    }

    private static int targetQty(BigDecimal equity, BigDecimal weight, BigDecimal close) {
        if (weight == null || weight.signum() <= 0) return 0;
        BigDecimal amount = equity.multiply(weight);
        BigDecimal denom = close.multiply(BigDecimal.valueOf(LOT));
        try {
            BigDecimal lots = amount.divide(denom, 0, RoundingMode.FLOOR);
            return lots.multiply(BigDecimal.valueOf(LOT)).intValueExact();
        } catch (ArithmeticException e) {
            throw new R2JobException("BACKTEST_ACCOUNTING_INVARIANT_FAILED", "targetQty overflow");
        }
    }

    private static Map<String, String> evaluateExits(State st, LocalDate today, int i,
                                                     Map<LocalDate, Integer> dayIndex,
                                                     StrategySignalEvaluator.ExitPolicy ep) {
        Map<String, String> exits = new LinkedHashMap<>();
        for (Pos p : st.positions.values()) {
            Price pp = st.lastPrice.get(p.code);
            if (pp == null || !pp.date().equals(today)) continue;
            BigDecimal r = pp.price().divide(p.avgCost, 16, RoundingMode.HALF_UP).subtract(ONE);
            if (ep.stopLossPct() != null && r.compareTo(ep.stopLossPct().negate()) <= 0) {
                exits.put(p.code, "STOP_LOSS");
            } else if (ep.takeProfitPct() != null && r.compareTo(ep.takeProfitPct()) >= 0) {
                exits.put(p.code, "TAKE_PROFIT");
            } else if (ep.maxHoldDays() != null) {
                Integer ei = dayIndex.get(p.entryDate);
                if (ei != null && i - ei >= ep.maxHoldDays()) exits.put(p.code, "MAX_HOLD");
            }
        }
        return exits;
    }

    private static void executeOrder(State st, Order o, LocalDate today,
                                     Map<String, Bar> todayBars, Input in) {
        BigDecimal commission = ZERO2, stamp = ZERO2, transfer = ZERO2;
        BigDecimal price = null, amount = null;
        int fill = 0, expiredQty = 0;
        String status; String reason = null;
        Map<String, Object> detail = new LinkedHashMap<>();

        if (o.skipped()) {
            st.trades.add(new TradeRow(++st.tradeSeq, o.signalDate(), o.executionDate(), o.code(), o.side(),
                    o.triggerCode(), 0, 0, 0, null, null, ZERO2, ZERO2, ZERO2, "SKIPPED",
                    "BELOW_LOT", o.rankNo(), o.targetWeight(), null));
            return;
        }

        Bar b = todayBars.get(o.code());
        if (b == null) {
            status = "EXPIRED"; reason = "NO_BAR"; expiredQty = o.requestedQty();
        } else if (!"NORMAL".equals(b.tradeStatus())) {
            status = "EXPIRED"; reason = "NON_NORMAL_TRADE_STATUS"; expiredQty = o.requestedQty();
        } else if (b.open() == null || b.open().signum() <= 0) {
            status = "EXPIRED"; reason = "INVALID_OPEN"; expiredQty = o.requestedQty();
        } else {
            long volume = b.volume() == null ? 0L : b.volume();
            long cap = BigDecimal.valueOf(volume).multiply(in.participationRate())
                    .divide(BigDecimal.valueOf(LOT), 0, RoundingMode.FLOOR)
                    .multiply(BigDecimal.valueOf(LOT)).longValue();
            detail.put("capQty", cap);
            detail.put("volume", volume);
            if (cap <= 0) {
                status = "EXPIRED"; reason = "VOLUME_CAP_ZERO"; expiredQty = o.requestedQty();
            } else {
                int available = "SELL".equals(o.side())
                        ? (st.positions.containsKey(o.code()) ? st.positions.get(o.code()).qty : 0)
                        : Integer.MAX_VALUE;
                detail.put("availableQty", available);
                int potential = (int) Math.min((long) o.requestedQty(), Math.min(cap, (long) available));
                if (potential <= 0) {
                    status = "EXPIRED"; reason = "AVAILABLE_QTY_SHORT"; expiredQty = o.requestedQty();
                } else {
                    BacktestFeeModel.Fees f = in.feeModel().fees(o.side(), b.open(), potential);
                    if ("BUY".equals(o.side())
                            && st.cash.compareTo(f.amount().add(f.totalFees())) < 0) {
                        status = "REJECTED"; reason = "INSUFFICIENT_CASH"; expiredQty = 0;
                    } else {
                        fill = potential; price = b.open(); amount = f.amount();
                        commission = f.commission(); stamp = f.stampDuty(); transfer = f.transferFee();
                        BigDecimal fees = commission.add(stamp).add(transfer);
                        if ("SELL".equals(o.side())) {
                            st.cash = st.cash.add(amount).subtract(fees).setScale(2, RoundingMode.HALF_UP);
                            Pos p = st.positions.get(o.code());
                            if (p == null) throw new R2JobException("BACKTEST_ACCOUNTING_INVARIANT_FAILED",
                                    "sell without position " + o.code() + " at " + today);
                            p.qty -= fill;
                            if (p.qty == 0) st.positions.remove(o.code());
                            st.daySell = st.daySell.add(amount);
                            st.dayFees = st.dayFees.add(fees);
                        } else {
                            st.cash = st.cash.subtract(amount).subtract(fees).setScale(2, RoundingMode.HALF_UP);
                            Pos old = st.positions.get(o.code());
                            int oldQty = old == null ? 0 : old.qty;
                            int newQty = oldQty + fill;
                            BigDecimal newAvg = BacktestAccounting.averageCost(oldQty,
                                    old == null ? null : old.avgCost, amount, fees, newQty);
                            LocalDate entry = old == null ? today : old.entryDate;
                            st.positions.put(o.code(), new Pos(o.code(), newQty, newAvg, entry));
                            if (st.lastPrice.get(o.code()) == null) {
                                st.lastPrice.put(o.code(), new Price(b.open(), today));
                            }
                            st.dayBuy = st.dayBuy.add(amount);
                            st.dayFees = st.dayFees.add(fees);
                        }
                        BacktestAccounting.require(st.cash.signum() >= 0,
                                "negative cash after fill at " + today);
                        if (fill == o.requestedQty()) {
                            status = "FILLED"; reason = null;
                        } else {
                            status = "PARTIALLY_FILLED";
                            expiredQty = o.requestedQty() - fill;
                            boolean shortAvail = "SELL".equals(o.side()) && available < o.requestedQty();
                            reason = shortAvail ? "AVAILABLE_QTY_SHORT" : "PARTICIPATION_CAP";
                        }
                    }
                }
            }
        }

        st.trades.add(new TradeRow(++st.tradeSeq, o.signalDate(), o.executionDate(), o.code(), o.side(),
                o.triggerCode(), o.requestedQty(), fill, expiredQty, price, amount,
                commission, stamp, transfer, status, reason, o.rankNo(), o.targetWeight(),
                detail.isEmpty() ? null : detail));
    }

    private static void addWarningOnce(List<Map<String, Object>> warnings, Map<String, Object> w) {
        String code = String.valueOf(w.get("code"));
        for (Map<String, Object> existing : warnings) {
            if (code.equals(String.valueOf(existing.get("code")))) return;
        }
        warnings.add(w);
    }
}