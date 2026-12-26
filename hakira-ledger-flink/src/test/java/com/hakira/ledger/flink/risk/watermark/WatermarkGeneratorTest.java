package com.hakira.ledger.flink.risk.watermark;

import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.function.RiskLateMarkFunction;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;
import com.hakira.ledger.flink.risk.util.RiskJson;
import org.apache.flink.api.common.eventtime.Watermark;
import org.apache.flink.api.common.eventtime.WatermarkOutput;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-03 B1: 水印生成器（乱序 30s、LIVE 空闲墙钟、REPLAY 不启用、单调）与迟到判定。 */
class WatermarkGeneratorTest {
    private static final long T0 = LocalDateTime.of(2026, 12, 26, 14, 30, 0)
            .atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli();
    private static final long OUT = 30_000L;

    static class CapturingOutput implements WatermarkOutput {
        final List<Long> emitted = new ArrayList<>();
        boolean idle = false;
        @Override public void emitWatermark(Watermark watermark) { emitted.add(watermark.getTimestamp()); }
        @Override public void markIdle() { idle = true; }
        @Override public void markActive() { idle = false; }
    }

    private static NormalizedEvent ev(long occurredMs) {
        NormalizedEvent e = new NormalizedEvent();
        e.occurredAtEpochMs = occurredMs;
        return e;
    }

    @Test
    void replayEmitsNothingBeforeAnyEventAndThenMaxSeenMinusOutOfOrder() {
        RiskWatermarkGenerator g = new RiskWatermarkGenerator(OUT, false, () -> T0 + 10_000_000L, null, null);
        CapturingOutput out = new CapturingOutput();
        g.onPeriodicEmit(out);
        assertTrue(out.emitted.isEmpty(), "REPLAY 不得用墙钟推进，且初始 Long.MIN_VALUE 不发射");
        g.onEvent(ev(T0), T0, out);
        g.onPeriodicEmit(out);
        assertEquals(List.of(T0 - OUT), out.emitted);
        g.onPeriodicEmit(out);
        assertEquals(1, out.emitted.size(), "相同水位不重复 emit，单调不回退");
        assertEquals(0, g.idleAdvances());
    }

    @Test
    void liveIdleClockAdvancesWatermarkAndCountsIdleAdvances() {
        long[] now = {T0 + 60_000L};
        RiskWatermarkGenerator g = new RiskWatermarkGenerator(OUT, true, () -> now[0], null, null);
        CapturingOutput out = new CapturingOutput();
        g.onPeriodicEmit(out);
        assertEquals(List.of(T0 + 30_000L), out.emitted, "LIVE 无事件时按 now-30s 推进");
        assertEquals(1, g.idleAdvances());

        g.onEvent(ev(T0), T0, out);
        now[0] = T0 + 100_000L;
        g.onPeriodicEmit(out);
        assertEquals(T0 + 70_000L, out.emitted.get(1));
        assertEquals(2, g.idleAdvances());

        now[0] = T0 + 50_000L; // 时钟回拨：水位不得回退
        g.onPeriodicEmit(out);
        assertEquals(2, out.emitted.size());
        assertEquals(T0 + 70_000L, g.lastEmitted());
    }

    @Test
    void liveEventDrivenWatermarkWinsWhenAheadOfIdleClock() {
        long[] now = {T0 + 1_000L};
        RiskWatermarkGenerator g = new RiskWatermarkGenerator(OUT, true, () -> now[0], null, null);
        CapturingOutput out = new CapturingOutput();
        g.onEvent(ev(T0 + 120_000L), T0 + 120_000L, out);
        g.onPeriodicEmit(out);
        assertEquals(T0 + 90_000L, out.emitted.get(0), "轻微未来事件（允许 ≤ now+60s）时水位取 maxSeen-30s");
        assertEquals(0, g.idleAdvances());
    }

    @Test
    void watermarkIsMonotonicAcrossOutOfOrderEvents() {
        RiskWatermarkGenerator g = new RiskWatermarkGenerator(OUT, false, () -> 0L, null, null);
        CapturingOutput out = new CapturingOutput();
        g.onEvent(ev(T0 + 60_000L), T0 + 60_000L, out);
        g.onPeriodicEmit(out);
        g.onEvent(ev(T0), T0, out);
        g.onPeriodicEmit(out);
        assertEquals(List.of(T0 + 30_000L), out.emitted);
        assertEquals(T0 + 60_000L, g.maxSeen());
    }

    @Test
    void lateArrivalPredicateBoundaries() {
        assertFalse(RiskLateMarkFunction.isLate(Long.MIN_VALUE, T0));
        assertFalse(RiskLateMarkFunction.isLate(Long.MAX_VALUE, T0));
        assertFalse(RiskLateMarkFunction.isLate(T0, T0), "equal is not late");
        assertFalse(RiskLateMarkFunction.isLate(T0, T0 + 1));
        assertTrue(RiskLateMarkFunction.isLate(T0, T0 - 1));
    }

    @Test
    void liveIdleAdvancesAreAccumulatedInMetrics() {
        long[] now = {T0 + 60_000L};
        RiskWatermarkGenerator g = new RiskWatermarkGenerator(OUT, true, () -> now[0], null, null);
        CapturingOutput out = new CapturingOutput();
        g.onPeriodicEmit(out);
        g.onPeriodicEmit(out);
        assertEquals(1, g.idleAdvances(), "same watermark does not count twice");
    }
}
