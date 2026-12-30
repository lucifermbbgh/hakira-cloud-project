package com.hakira.ledger.quant.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DailyExitEngineTest {
    private DailyExitEngine.Input input(DailyExitEngine.Bar bar) {
        DailyExitEngine.Input i = new DailyExitEngine.Input();
        i.heldQty = 1000; i.availableQty = 1000; i.costBasis = 10000; i.takeProfitNetPct = 0.005; i.stopLossPct = 0.03;
        i.participationRate = 0.10; i.lotSize = 100; i.tradeStatus = "NORMAL"; i.timeExit = "T+1_CLOSE"; i.bar = bar;
        return i;
    }
    private DailyExitEngine.Bar b(double o, double h, double l, double c, long v) {
        return new DailyExitEngine.Bar("2026-01-06", o, h, l, c, v);
    }

    @Test void zeroQtySkipped() {
        DailyExitEngine.Input i = input(b(10,10.1,9.9,10,100000)); i.heldQty = 0;
        assertEquals("SKIPPED_ZERO_QTY", DailyExitEngine.evaluate(i).outcome);
    }
    @Test void noBar() {
        assertEquals("NO_DAILY_BAR", DailyExitEngine.evaluate(input(null)).outcome);
    }
    @Test void invalidOhlc() {
        assertEquals("NO_DAILY_BAR", DailyExitEngine.evaluate(input(b(10,9,10.1,10,100000))).outcome);
    }
    @Test void noCost() {
        DailyExitEngine.Input i = input(b(10,10.05,9.9,10,100000)); i.costBasis = 0;
        assertEquals("SKIPPED_NO_COST", DailyExitEngine.evaluate(i).outcome);
    }
    @Test void notT1Available() {
        DailyExitEngine.Input i = input(b(10,10.05,9.9,10,100000)); i.availableQty = 0;
        assertEquals("SKIPPED_NOT_T1_AVAILABLE", DailyExitEngine.evaluate(i).outcome);
    }
    @Test void unsupportedTimeExit() {
        DailyExitEngine.Input i = input(b(10,10.05,9.9,10,100000)); i.timeExit = "T+5_CLOSE";
        assertEquals("UNSUPPORTED_TIME_EXIT_POLICY", DailyExitEngine.evaluate(i).outcome);
    }
    @Test void limitDownIsUnfilled() {
        DailyExitEngine.Input i = input(b(9.5,9.5,9.5,9.5,100000)); i.tradeStatus = "LIMIT_DOWN";
        var r = DailyExitEngine.evaluate(i);
        assertEquals("UNFILLED_DAILY_LIMIT_DOWN", r.outcome); assertEquals(0, r.simFillQty);
    }
    @Test void suspendedIsNotTraded() {
        DailyExitEngine.Input i = input(b(10,10.1,9.9,10,100000)); i.tradeStatus = "SUSPENDED";
        assertEquals("NO_DAILY_TRADE", DailyExitEngine.evaluate(i).outcome);
    }
    @Test void zeroVolumeIsUnfilled() {
        DailyExitEngine.Input i = input(b(10,10.5,9.9,10.2,0));
        assertEquals("UNFILLED_DAILY_VOLUME", DailyExitEngine.evaluate(i).outcome);
    }
    @Test void openGapTakeProfitUsesOpen() {
        var r = DailyExitEngine.evaluate(input(b(10.2,10.3,10.0,10.1,1000000)));
        assertEquals("DAILY_OPEN_TAKE_PROFIT", r.outcome); assertEquals(10.2, r.simFillPrice);
        assertEquals("09:30:00", r.simFillTime); assertEquals("SESSION_OPEN", r.fillTimePrecision); assertEquals(1000, r.simFillQty);
    }
    @Test void openGapStopLossUsesOpen() {
        var r = DailyExitEngine.evaluate(input(b(9.5,9.9,9.4,9.6,1000000)));
        assertEquals("DAILY_OPEN_STOP_LOSS", r.outcome); assertEquals(9.5, r.simFillPrice);
        assertEquals("SESSION_OPEN", r.fillTimePrecision);
    }
    @Test void takeProfitHighOnlyFillsAtThreshold() {
        var r = DailyExitEngine.evaluate(input(b(10.0,10.5,9.9,10.2,1000000)));
        assertEquals("DAILY_TAKE_PROFIT", r.outcome); assertEquals(10.0601, r.simFillPrice);
        assertEquals("15:00:00", r.simFillTime); assertEquals("DAY_APPROXIMATE", r.fillTimePrecision);
    }
    @Test void stopLossLowOnlyFillsAtThreshold() {
        var r = DailyExitEngine.evaluate(input(b(10.0,10.05,9.6,9.9,1000000)));
        assertEquals("DAILY_STOP_LOSS", r.outcome); assertEquals(9.71, r.simFillPrice);
        assertTrue(r.detail.contains("DAY_APPROXIMATE") || "DAY_APPROXIMATE".equals(r.fillTimePrecision));
    }
    @Test void bothThresholdsAreAmbiguousThenCloseTimeExit() {
        var r = DailyExitEngine.evaluate(input(b(10.0,10.5,9.6,10.3,1000000)));
        assertEquals("AMBIGUOUS_DAILY_BAR_CLOSE_TIME_EXIT", r.outcome);
        assertEquals("AMBIGUOUS_TP_SL", r.triggerReason); assertEquals(10.3, r.simFillPrice);
        assertEquals("15:00:00", r.simFillTime); assertEquals("DAY_APPROXIMATE", r.fillTimePrecision);
    }
    @Test void noThresholdTimeExitAtClose() {
        var r = DailyExitEngine.evaluate(input(b(10.0,10.05,9.9,10.02,1000000)));
        assertEquals("DAILY_CLOSE_TIME_EXIT", r.outcome); assertEquals(10.02, r.simFillPrice);
        assertEquals("TIME_EXIT", r.triggerReason);
    }
    @Test void volumeCapLeavesRemainingQtyForNextDay() {
        var r = DailyExitEngine.evaluate(input(b(10.0,10.5,9.9,10.2,1000)));
        assertEquals("DAILY_TAKE_PROFIT", r.outcome); assertEquals(100, r.simFillQty); assertEquals(900, r.simRemainingQty);
        assertTrue(r.detail.contains("部分成交"));
    }
    @Test void t1PartialAvailableOnlySellsAvailablePart() {
        DailyExitEngine.Input i = input(b(10.0,10.5,9.9,10.2,1000000)); i.availableQty = 400;
        var r = DailyExitEngine.evaluate(i);
        assertEquals(400, r.simFillQty); assertEquals(600, r.simRemainingQty);
    }
    @Test void limitUpCanStillSellIntoBuyers() {
        DailyExitEngine.Input i = input(b(10.0,10.5,9.9,10.2,1000000)); i.tradeStatus = "LIMIT_UP";
        var r = DailyExitEngine.evaluate(i);
        assertEquals("DAILY_TAKE_PROFIT", r.outcome); assertEquals(1000, r.simFillQty);
    }
}
