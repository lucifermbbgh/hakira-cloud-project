package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.r2.engine.BacktestEngine;
import com.hakira.ledger.spark.r2.engine.BacktestFeeModel;
import com.hakira.ledger.spark.r2.engine.StrategySignalEvaluator;
import com.hakira.ledger.spark.r2.support.R2JobException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-11~14 手算夹具：调仓/开盘执行/费用/退出/部分成交/拒单/权益单一聚合/基准。 */
class BacktestEngineTest {
    private static final LocalDate D0 = LocalDate.parse("2026-12-21");
    private static final LocalDate D1 = LocalDate.parse("2026-12-22");
    private static final LocalDate D2 = LocalDate.parse("2026-12-23");
    private static final LocalDate D3 = LocalDate.parse("2026-12-24");
    private static final LocalDate D4 = LocalDate.parse("2026-12-25");
    private static final List<LocalDate> DAYS = List.of(D0, D1, D2, D3, D4);

    private static BigDecimal bd(String s) { return new BigDecimal(s); }

    private static StrategySignalEvaluator.StrategySpec spec(int topN, StrategySignalEvaluator.ExitPolicy exit) {
        return new StrategySignalEvaluator.StrategySpec("SCORE", null, topN, "EQUAL_WEIGHT",
                List.of(new StrategySignalEvaluator.Item("M", "v1", "HIGHER", bd("1.0"), null, null, null)),
                new StrategySignalEvaluator.Rebalance("DAILY", null), exit);
    }

    private static StrategySignalEvaluator.ExitPolicy noExit() {
        return new StrategySignalEvaluator.ExitPolicy(null, null, null);
    }

    private static BacktestEngine.Bar bar(LocalDate d, String code, String open, String close, long volume,
                                           String status) {
        return new BacktestEngine.Bar(code, d, bd(open), bd(close), volume, status);
    }

    private static Map<LocalDate, Map<String, BigDecimal>> vals(List<LocalDate> days, String... v) {
        Map<LocalDate, Map<String, BigDecimal>> out = new HashMap<>();
        for (int i = 0; i < days.size(); i++) {
            Map<String, BigDecimal> m = new LinkedHashMap<>();
            if (v.length == 1) m.put("600000", bd(v[0]));
            else { m.put("600000", bd(v[0])); m.put("600001", bd(v[1])); }
            out.put(days.get(i), m);
        }
        return out;
    }

    private static Map<LocalDate, BigDecimal> bench(String... closes) {
        Map<LocalDate, BigDecimal> m = new LinkedHashMap<>();
        for (int i = 0; i < DAYS.size() && i < closes.length; i++) m.put(DAYS.get(i), bd(closes[i]));
        return m;
    }

    @Test
    void fiveDayDailyRebalanceHandComputedPathAndFees() {
        Map<LocalDate, Map<String, BacktestEngine.Bar>> bars = new HashMap<>();
        Map<String, String[]> openA = Map.of("600000", new String[]{"10.0000", "10.0000", "11.0000", "12.0000", "11.0000"},
                "600001", new String[]{"20.0000", "20.0000", "20.0000", "20.0000", "20.0000"});
        Map<String, String[]> closeA = Map.of("600000", new String[]{"10.0000", "11.0000", "12.0000", "11.0000", "12.0000"},
                "600001", new String[]{"20.0000", "20.0000", "20.0000", "20.0000", "20.0000"});
        for (int i = 0; i < DAYS.size(); i++) {
            Map<String, BacktestEngine.Bar> m = new HashMap<>();
            m.put("600000", bar(DAYS.get(i), "600000", openA.get("600000")[i], closeA.get("600000")[i], 1_000_000L, "NORMAL"));
            m.put("600001", bar(DAYS.get(i), "600001", openA.get("600001")[i], closeA.get("600001")[i], 1_000_000L, "NORMAL"));
            bars.put(DAYS.get(i), m);
        }
        Map<String, Map<LocalDate, Map<String, BigDecimal>>> fv = new HashMap<>();
        fv.put("M@v1", vals(DAYS, "2", "1"));
        BacktestEngine.Input in = new BacktestEngine.Input(DAYS, List.of("600000", "600001"), bars, fv,
                spec(2, noExit()), bd("1001000.00"), List.of(), bd("1001000.00"),
                bd("0.100000"), BacktestFeeModel.defaults(), bench("100", "102", "101", "103", "104"));
        BacktestEngine.Outcome out = BacktestEngine.run(in);
        assertEquals(5, out.equity().size());
        assertEquals(8, out.trades().size());
        assertTrue(out.warnings().isEmpty());

        BacktestEngine.EquityRow e0 = out.equity().get(0);
        assertEquals("1001000.00", e0.equity().toPlainString());
        assertNull(e0.dailyReturn());
        assertEquals("1.0000000000", e0.equityIndex().toPlainString());
        assertEquals("1.0000000000", e0.benchmarkIndex().toPlainString());
        assertEquals("100.000000", e0.benchmarkValue().toPlainString());

        BacktestEngine.EquityRow e1 = out.equity().get(1);
        assertEquals("1050740.00", e1.equity().toPlainString());
        assertEquals("0.0496903097", e1.dailyReturn().toPlainString());
        assertEquals("1.0200000000", e1.benchmarkIndex().toPlainString());
        assertEquals("0.0200000000", e1.benchmarkDailyReturn().toPlainString());
        assertEquals("1000000.00", e1.buyAmount().toPlainString());
        assertEquals("260.00", e1.fees().toPlainString());
        assertEquals(2, e1.holdingsCount());

        BacktestEngine.EquityRow e2 = out.equity().get(2);
        assertEquals("1098414.53", e2.equity().toPlainString());
        assertEquals("0.0453723376", e2.dailyReturn().toPlainString());
        assertEquals("25300.00", e2.sellAmount().toPlainString());
        assertEquals("24000.00", e2.buyAmount().toPlainString());
        assertEquals("25.47", e2.fees().toPlainString());

        BacktestEngine.EquityRow e3 = out.equity().get(3);
        assertEquals("1052690.05", e3.equity().toPlainString());
        assertEquals("0.0416277086", e3.drawdown().toPlainString());
        assertEquals("-0.0416277086", e3.dailyReturn().toPlainString());

        BacktestEngine.EquityRow e4 = out.equity().get(4);
        assertEquals("1100467.32", e4.equity().toPlainString());
        assertEquals("1.0993679520", e4.equityIndex().toPlainString());
        assertEquals("0.0453858854", e4.dailyReturn().toPlainString());
        assertEquals("1.0400000000", e4.benchmarkIndex().toPlainString());
        assertEquals("867.32", e4.cash().toPlainString());

        // 逐仓 round2 → Σ → equity 单一聚合不变量
        Map<LocalDate, BigDecimal> pvSum = new HashMap<>();
        for (BacktestEngine.PositionRow p : out.positions()) {
            pvSum.merge(p.tradeDate(), p.marketValue(), BigDecimal::add);
        }
        for (BacktestEngine.EquityRow e : out.equity()) {
            assertEquals(0, e.equity().compareTo(e.cash().add(e.positionValue())));
            BigDecimal s = pvSum.getOrDefault(e.tradeDate(), bd("0.00"));
            assertEquals(0, e.positionValue().compareTo(s), e.tradeDate().toString());
        }
        assertEquals(8, out.positions().size());

        BacktestEngine.TradeRow t1 = out.trades().get(0);
        assertEquals(1, t1.tradeSeq());
        assertEquals(D0, t1.signalDate()); assertEquals(D1, t1.executionDate());
        assertEquals("BUY", t1.side()); assertEquals("FILLED", t1.status());
        assertEquals(50000, t1.filledQty()); assertEquals(0, t1.expiredQty());
        assertEquals("125.00", t1.commission().toPlainString());
        assertEquals("5.00", t1.transferFee().toPlainString());
        assertEquals("130.00", t1.commission().add(t1.stampDuty()).add(t1.transferFee()).toPlainString());
        assertEquals("0.50000000", t1.targetWeight().toPlainString());
        assertEquals(1, t1.rankNo());
        assertEquals("REBALANCE", t1.triggerCode());
        assertEquals("10.0000", t1.price().toPlainString());
        assertEquals("500000.00", t1.amount().toPlainString());

        BacktestEngine.TradeRow sell = out.trades().get(2);
        assertEquals("SELL", sell.side());
        assertEquals("600000", sell.code());
        assertEquals("2300", String.valueOf(sell.filledQty()));
        assertEquals("6.33", sell.commission().toPlainString());
        assertEquals("12.65", sell.stampDuty().toPlainString());
        assertEquals("0.25", sell.transferFee().toPlainString());
        assertNull(sell.rankNo()); assertNull(sell.targetWeight());

        // 交易键唯一
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (BacktestEngine.TradeRow t : out.trades()) {
            assertTrue(keys.add(t.signalDate() + "|" + t.code() + "|" + t.side()));
        }

        // metrics
        Map<String, Object> m = out.metrics();
        assertEquals("1100467.32", ((BigDecimal) m.get("finalEquity")).toPlainString());
        assertEquals("0.0993679520", ((BigDecimal) m.get("totalReturn")).toPlainString());
        assertEquals("0.0400000000", ((BigDecimal) m.get("benchmarkTotalReturn")).toPlainString());
        assertEquals("0.0593679520", ((BigDecimal) m.get("excessTotalReturn")).toPlainString());
        assertEquals("1060662.380000", ((BigDecimal) m.get("averageEquity")).toPlainString());
        assertEquals("332.68", ((BigDecimal) m.get("totalFees")).toPlainString());
        assertEquals("285.61", ((BigDecimal) m.get("totalCommission")).toPlainString());
        assertEquals("35.65", ((BigDecimal) m.get("totalStampDuty")).toPlainString());
        assertEquals("11.42", ((BigDecimal) m.get("totalTransferFee")).toPlainString());
        assertEquals("1071100.00", ((BigDecimal) m.get("buyAmount")).toPlainString());
        assertEquals("71300.00", ((BigDecimal) m.get("sellAmount")).toPlainString());
        assertEquals("0.0416277086", ((BigDecimal) m.get("maxDrawdown")).toPlainString());
        assertEquals(D2.toString(), m.get("maxDrawdownStartDate"));
        assertEquals(D3.toString(), m.get("maxDrawdownEndDate"));
        assertEquals(8, m.get("filledOrderCount"));
        assertEquals(0, m.get("partialOrderCount"));
        assertEquals(2, m.get("holdingsCountEnd"));
        assertEquals("867.32", ((BigDecimal) m.get("cashEnd")).toPlainString());
        BigDecimal expTurn = bd("1142400.00").divide(bd("2121324.760000"), 10, RoundingMode.HALF_UP);
        assertEquals(0, expTurn.compareTo((BigDecimal) m.get("turnoverRatio")));
        BigDecimal expFee = bd("332.68").divide(bd("1060662.380000"), 10, RoundingMode.HALF_UP);
        assertEquals(0, expFee.compareTo((BigDecimal) m.get("feeRatio")));
        double ratio = 1100467.32 / 1001000.0;
        BigDecimal expAnn = BigDecimal.valueOf(Math.pow(ratio, 250.0 / 4) - 1.0).setScale(10, RoundingMode.HALF_UP);
        assertEquals(0, expAnn.compareTo((BigDecimal) m.get("annualizedReturn")));
    }

    @Test
    void partialFillIsCappedByParticipationAndNeverRefills() {
        List<LocalDate> days = List.of(D0, D1);
        Map<LocalDate, Map<String, BacktestEngine.Bar>> bars = new HashMap<>();
        bars.put(D0, Map.of("600000", bar(D0, "600000", "10.0000", "10.0000", 1_000_000L, "NORMAL")));
        bars.put(D1, Map.of("600000", bar(D1, "600000", "10.0000", "10.0000", 1000L, "NORMAL")));
        Map<String, Map<LocalDate, Map<String, BigDecimal>>> fv = new HashMap<>();
        fv.put("M@v1", vals(days, "1"));
        BacktestEngine.Input in = new BacktestEngine.Input(days, List.of("600000"), bars, fv,
                spec(1, noExit()), bd("2000.00"),
                List.of(new BacktestEngine.InitialPosition("600000", 100, bd("10.000000"))),
                bd("3000.00"), bd("0.100000"), BacktestFeeModel.defaults(),
                Map.of(D0, bd("100"), D1, bd("100")));
        BacktestEngine.Outcome out = BacktestEngine.run(in);
        assertEquals(1, out.trades().size());
        BacktestEngine.TradeRow t = out.trades().get(0);
        assertEquals(200, t.requestedQty());
        assertEquals(100, t.filledQty());
        assertEquals(100, t.expiredQty());
        assertEquals("PARTIALLY_FILLED", t.status());
        assertEquals("PARTICIPATION_CAP", t.reasonCode());
        assertEquals("1000.00", t.amount().toPlainString());
        assertEquals("5.00", t.commission().toPlainString());
        assertEquals("0.01", t.transferFee().toPlainString());
        assertEquals("2994.99", out.equity().get(1).equity().toPlainString());
        assertEquals("994.99", out.equity().get(1).cash().toPlainString());
        BacktestEngine.PositionRow p = out.positions().get(out.positions().size() - 1);
        assertEquals(200, p.qty());
        assertEquals("10.025050", p.avgCost().toPlainString());
        assertEquals(1, out.metrics().get("partialOrderCount"));
    }

    @Test
    void insufficientCashRejectsWholeOrderAndKeepsCash() {
        List<LocalDate> days = List.of(D0, D1);
        Map<LocalDate, Map<String, BacktestEngine.Bar>> bars = new HashMap<>();
        bars.put(D0, Map.of("600000", bar(D0, "600000", "10.0000", "10.0000", 1_000_000L, "NORMAL")));
        bars.put(D1, Map.of("600000", bar(D1, "600000", "10.0000", "10.0000", 1_000_000L, "NORMAL")));
        Map<String, Map<LocalDate, Map<String, BigDecimal>>> fv = new HashMap<>();
        fv.put("M@v1", vals(days, "1"));
        BacktestEngine.Input in = new BacktestEngine.Input(days, List.of("600000"), bars, fv,
                spec(1, noExit()), bd("1000.00"), List.of(), bd("1000.00"),
                bd("0.100000"), BacktestFeeModel.defaults(), Map.of(D0, bd("100"), D1, bd("100")));
        BacktestEngine.Outcome out = BacktestEngine.run(in);
        BacktestEngine.TradeRow t = out.trades().get(0);
        assertEquals("REJECTED", t.status());
        assertEquals("INSUFFICIENT_CASH", t.reasonCode());
        assertEquals(0, t.filledQty());
        assertNull(t.price()); assertNull(t.amount());
        assertEquals("1000.00", out.equity().get(1).cash().toPlainString());
        assertEquals("1000.00", out.equity().get(1).equity().toPlainString());
        assertEquals(1, out.metrics().get("rejectedOrderCount"));
    }

    @Test
    void stopLossAndTakeProfitAndMaxHoldSellAtNextOpen() {
        // stop loss: D1 close -6% triggers, sell D2 open 9.3
        BacktestEngine.Outcome sl = exitScenario(new StrategySignalEvaluator.ExitPolicy(bd("0.05"), null, null),
                new String[]{"10.0000", "9.4000", "9.2000"}, new String[]{"10.0000", "10.0000", "9.3000"});
        assertEquals(1, sl.trades().size());
        BacktestEngine.TradeRow t = sl.trades().get(0);
        assertEquals("SELL", t.side());
        assertEquals("STOP_LOSS", t.triggerCode());
        assertEquals(D1, t.signalDate()); assertEquals(D2, t.executionDate());
        assertEquals("9.3000", t.price().toPlainString());
        assertEquals("1024.52", sl.equity().get(2).equity().toPlainString());
        assertEquals(0, sl.equity().get(2).holdingsCount());

        // take profit: D1 close +20% triggers
        BacktestEngine.Outcome tp = exitScenario(new StrategySignalEvaluator.ExitPolicy(null, bd("0.10"), null),
                new String[]{"10.0000", "12.0000", "11.0000"}, new String[]{"10.0000", "10.0000", "12.5000"});
        assertEquals("TAKE_PROFIT", tp.trades().get(0).triggerCode());
        assertEquals(D1, tp.trades().get(0).signalDate());

        // max hold 1: entry D0 -> D1 index diff 1 triggers MAX_HOLD
        BacktestEngine.Outcome mh = exitScenario(new StrategySignalEvaluator.ExitPolicy(null, null, 1),
                new String[]{"10.0000", "10.1000", "10.1000"}, new String[]{"10.0000", "10.0000", "10.0000"});
        assertEquals("MAX_HOLD", mh.trades().get(0).triggerCode());
        assertEquals(D1, mh.trades().get(0).signalDate());
    }

    private static BacktestEngine.Outcome exitScenario(StrategySignalEvaluator.ExitPolicy exit,
            String[] close, String[] open) {
        List<LocalDate> days = List.of(D0, D1, D2);
        Map<LocalDate, Map<String, BacktestEngine.Bar>> bars = new HashMap<>();
        for (int i = 0; i < 3; i++) {
            bars.put(days.get(i), Map.of("600000", bar(days.get(i), "600000", open[i], close[i], 1_000_000L, "NORMAL")));
        }
        Map<String, Map<LocalDate, Map<String, BigDecimal>>> fv = new HashMap<>();
        fv.put("M@v1", vals(days, "1"));
        BacktestEngine.Input in = new BacktestEngine.Input(days, List.of("600000"), bars, fv,
                spec(1, exit), bd("100.00"),
                List.of(new BacktestEngine.InitialPosition("600000", 100, bd("10.000000"))),
                bd("1100.00"), bd("0.100000"), BacktestFeeModel.defaults(),
                Map.of(D0, bd("100"), D1, bd("100"), D2, bd("100")));
        return BacktestEngine.run(in);
    }

    @Test
    void skippedBelowLotAndNonNormalTradeStatusExpired() {
        List<LocalDate> days = List.of(D0, D1);
        Map<LocalDate, Map<String, BacktestEngine.Bar>> bars = new HashMap<>();
        Map<String, BacktestEngine.Bar> b0 = new HashMap<>();
        b0.put("600000", bar(D0, "600000", "10.0000", "10.0000", 1_000_000L, "NORMAL"));
        b0.put("600001", bar(D0, "600001", "4.0000", "4.0000", 1_000_000L, "NORMAL"));
        bars.put(D0, b0);
        Map<String, BacktestEngine.Bar> b1 = new HashMap<>();
        b1.put("600000", bar(D1, "600000", "10.0000", "10.0000", 1_000_000L, "NORMAL"));
        b1.put("600001", bar(D1, "600001", "4.0000", "4.0000", 1_000_000L, "LIMIT_UP"));
        bars.put(D1, b1);
        Map<String, Map<LocalDate, Map<String, BigDecimal>>> fv = new HashMap<>();
        fv.put("M@v1", vals(days, "1", "1"));
        BacktestEngine.Input in = new BacktestEngine.Input(days, List.of("600000", "600001"), bars, fv,
                spec(2, noExit()), bd("1000.00"), List.of(), bd("1000.00"),
                bd("0.100000"), BacktestFeeModel.defaults(), Map.of(D0, bd("100"), D1, bd("100")));
        BacktestEngine.Outcome out = BacktestEngine.run(in);
        assertEquals(2, out.trades().size());
        BacktestEngine.TradeRow skip = out.trades().get(0);
        assertEquals("SKIPPED", skip.status());
        assertEquals("BELOW_LOT", skip.reasonCode());
        assertEquals(0, skip.requestedQty());
        assertEquals("600000", skip.code());
        BacktestEngine.TradeRow exp = out.trades().get(1);
        assertEquals("EXPIRED", exp.status());
        assertEquals("NON_NORMAL_TRADE_STATUS", exp.reasonCode());
        assertEquals(100, exp.requestedQty());
        assertEquals(100, exp.expiredQty());
        assertEquals(0, exp.filledQty());
        assertEquals("1000.00", out.equity().get(1).equity().toPlainString());
    }

    @Test
    void expiredReasonsNoBarVolumeCapZeroAndInvalidOpen() {
        assertEquals("NO_BAR", expiredScenario(null, "10.0000", "NORMAL").reasonCode());
        assertEquals("VOLUME_CAP_ZERO", expiredScenario(500L, "10.0000", "NORMAL").reasonCode());
        assertEquals("INVALID_OPEN", expiredScenario(1_000_000L, "0.0000", "NORMAL").reasonCode());
    }

    private static BacktestEngine.TradeRow expiredScenario(Long volume, String open, String status) {
        List<LocalDate> days = List.of(D0, D1);
        Map<LocalDate, Map<String, BacktestEngine.Bar>> bars = new HashMap<>();
        bars.put(D0, Map.of("600000", bar(D0, "600000", "10.0000", "10.0000", 1_000_000L, "NORMAL")));
        if (volume != null) {
            bars.put(D1, Map.of("600000", bar(D1, "600000", open, "10.0000", volume, status)));
        }
        Map<String, Map<LocalDate, Map<String, BigDecimal>>> fv = new HashMap<>();
        fv.put("M@v1", vals(days, "1"));
        BacktestEngine.Input in = new BacktestEngine.Input(days, List.of("600000"), bars, fv,
                spec(1, noExit()), bd("1000.00"), List.of(), bd("1000.00"),
                bd("0.100000"), BacktestFeeModel.defaults(), Map.of(D0, bd("100"), D1, bd("100")));
        BacktestEngine.Outcome out = BacktestEngine.run(in);
        BacktestEngine.TradeRow t = out.trades().get(0);
        assertEquals("EXPIRED", t.status());
        assertEquals(0, t.filledQty());
        assertEquals(100, t.expiredQty());
        return t;
    }

    @Test
    void initialEquityMismatchFailsWithStableCode() {
        List<LocalDate> days = List.of(D0, D1);
        Map<LocalDate, Map<String, BacktestEngine.Bar>> bars = new HashMap<>();
        bars.put(D0, Map.of("600000", bar(D0, "600000", "10.0000", "10.0000", 1_000_000L, "NORMAL")));
        bars.put(D1, Map.of("600000", bar(D1, "600000", "10.0000", "10.0000", 1_000_000L, "NORMAL")));
        Map<String, Map<LocalDate, Map<String, BigDecimal>>> fv = new HashMap<>();
        fv.put("M@v1", vals(days, "1"));
        BacktestEngine.Input in = new BacktestEngine.Input(days, List.of("600000"), bars, fv,
                spec(1, noExit()), bd("1000.00"), List.of(), bd("1000.01"),
                bd("0.100000"), BacktestFeeModel.defaults(), Map.of(D0, bd("100"), D1, bd("100")));
        R2JobException e = assertThrows(R2JobException.class, () -> BacktestEngine.run(in));
        assertEquals("INITIAL_EQUITY_MISMATCH", e.errorCode());
    }

    @Test
    void multiVersionSameMetricCodeFeedsBothVersionsIntoSignalAndResultHash() {
        List<LocalDate> days = List.of(D0, D1);
        Map<LocalDate, Map<String, BacktestEngine.Bar>> bars = new HashMap<>();
        bars.put(D0, Map.of("600000", bar(D0, "600000", "15.0000", "15.0000", 1_000_000L, "NORMAL"),
                "600001", bar(D0, "600001", "15.0000", "15.0000", 1_000_000L, "NORMAL")));
        bars.put(D1, Map.of("600000", bar(D1, "600000", "15.0000", "15.0000", 1_000_000L, "NORMAL"),
                "600001", bar(D1, "600001", "15.0000", "15.0000", 1_000_000L, "NORMAL")));
        Map<String, Map<LocalDate, Map<String, BigDecimal>>> fv = new HashMap<>();
        Map<LocalDate, Map<String, BigDecimal>> v1 = new HashMap<>();
        Map<LocalDate, Map<String, BigDecimal>> v2 = new HashMap<>();
        for (LocalDate d : days) {
            v1.put(d, new LinkedHashMap<>(Map.of("600000", bd("4"), "600001", bd("3"))));
            v2.put(d, new LinkedHashMap<>(Map.of("600000", bd("3"), "600001", bd("4"))));
        }
        fv.put("X@v1", v1);
        fv.put("X@v2", v2);
        StrategySignalEvaluator.StrategySpec mvSpec = new StrategySignalEvaluator.StrategySpec("SCORE", null, 1,
                "EQUAL_WEIGHT",
                List.of(new StrategySignalEvaluator.Item("X", "v1", "HIGHER", bd("1.0"), null, null, null),
                        new StrategySignalEvaluator.Item("X", "v2", "HIGHER", bd("3.0"), null, null, null)),
                new StrategySignalEvaluator.Rebalance("DAILY", null), noExit());
        BacktestEngine.Input in = new BacktestEngine.Input(days, List.of("600000", "600001"), bars, fv,
                mvSpec, bd("1000000.00"), List.of(), bd("1000000.00"), bd("0.100000"),
                BacktestFeeModel.defaults(), Map.of(D0, bd("100"), D1, bd("100")));
        BacktestEngine.Outcome out = BacktestEngine.run(in);
        assertEquals(1, out.trades().size());
        BacktestEngine.TradeRow t = out.trades().get(0);
        // v1 p(A)=.75,p(B)=.25; v2 p(A)=.25,p(B)=.75; w1=1,w2=3 -> B 62.50 > A 37.50（旧 bug 用 code-only key 会选 A）
        assertEquals("600001", t.code());
        assertEquals("BUY", t.side()); assertEquals("FILLED", t.status());
        assertEquals(66600, t.filledQty());
        assertEquals("999000.00", t.amount().toPlainString());
        assertEquals("249.75", t.commission().toPlainString());
        assertEquals("9.99", t.transferFee().toPlainString());
        assertEquals("740.26", out.equity().get(1).cash().toPlainString());
        assertEquals("999740.26", out.equity().get(1).equity().toPlainString());
        String h1 = com.hakira.ledger.spark.r2.engine.BacktestResultHasher.resultHash(
                "multi-version-input", out.metrics(), out.equity(), out.trades());
        BacktestEngine.Outcome second = BacktestEngine.run(in);
        String h2 = com.hakira.ledger.spark.r2.engine.BacktestResultHasher.resultHash(
                "multi-version-input", second.metrics(), second.equity(), second.trades());
        assertEquals(h1, h2);
        assertEquals(64, h1.length());
    }
}
