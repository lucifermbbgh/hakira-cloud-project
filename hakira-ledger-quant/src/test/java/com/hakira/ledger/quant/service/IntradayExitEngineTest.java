package com.hakira.ledger.quant.service;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class IntradayExitEngineTest {
    private IntradayExitEngine.Input input(List<IntradayExitEngine.Bar> bars) {
        IntradayExitEngine.Input i = new IntradayExitEngine.Input();
        i.heldQty=1000; i.costBasis=10000; i.takeProfitNetPct=0.005; i.stopLossPct=0.03;
        i.participationRate=0.10; i.lotSize=100; i.preClose=10.0; i.priceLimitPct=10.0; i.bars=bars; return i;
    }
    private IntradayExitEngine.Bar b(String t,double o,double h,double l,double c,long v) { return new IntradayExitEngine.Bar(t,o,h,l,c,v); }

    @Test void takeProfitTriggersThenFillsAtNextBarOpen() {
        var r=IntradayExitEngine.evaluate(input(List.of(
            b("09:31:00",10.0,10.20,9.95,10.1,100000),
            b("09:32:00",10.15,10.16,10.0,10.1,1000000))));
        assertEquals("SIMULATED_FILLED_TAKE_PROFIT", r.outcome);
        assertEquals("09:31:00", r.triggerBarTime); assertEquals(10.15, r.simFillPrice);
        assertEquals(1000, r.simFillQty); assertEquals("09:32:00", r.simFillTime);
    }

    @Test void bothThresholdsInSameBarAreAmbiguousAndNotFilled() {
        var r=IntradayExitEngine.evaluate(input(List.of(b("09:31:00",10.0,10.2,9.6,10.0,1000000))));
        assertEquals("AMBIGUOUS_BAR", r.outcome); assertEquals(0, r.simFillQty);
    }

    @Test void limitDownNextBarIsUnfilledNotFilled() {
        var r=IntradayExitEngine.evaluate(input(List.of(
            b("09:31:00",10.0,10.2,9.9,10.0,1000000),
            b("09:32:00",9.0,9.0,9.0,9.0,1000000))));
        assertEquals("UNFILLED_LIMIT_DOWN", r.outcome); assertEquals(0, r.simFillQty);
    }

    @Test void smallNextBarVolumeCapsFill() {
        var r=IntradayExitEngine.evaluate(input(List.of(
            b("09:31:00",10.0,10.2,9.9,10.0,1000000),
            b("09:32:00",10.15,10.16,10.0,10.1,1000))));
        assertEquals("SIMULATED_PARTIAL_VOLUME_CAP", r.outcome); assertEquals(100, r.simFillQty); assertEquals(900, r.simRemainingQty);
    }

    @Test void noThresholdTriggersUsesTimeExitAtClose() {
        var r=IntradayExitEngine.evaluate(input(List.of(
            b("14:59:00",10.0,10.01,9.99,10.0,1000000),
            b("15:00:00",10.0,10.01,9.99,10.0,1000000))));
        assertEquals("SIMULATED_TIME_EXIT", r.outcome); assertEquals("TIME_EXIT", r.triggerReason); assertEquals(1000, r.simFillQty);
    }
}
