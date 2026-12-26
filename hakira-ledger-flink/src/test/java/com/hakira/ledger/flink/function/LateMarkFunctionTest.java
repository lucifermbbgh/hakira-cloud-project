package com.hakira.ledger.flink.function;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.ledger.StreamRunLedger;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.apache.flink.streaming.api.TimerService;
import org.apache.flink.streaming.api.functions.ProcessFunction;
import org.apache.flink.util.Collector;
import org.apache.flink.util.OutputTag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-02 B0: LateMarkFunction watermark / late flag / late_count 单测（假 JDBC 账本，不依赖 Docker）。 */
class LateMarkFunctionTest {

    private RecordingJdbc.State db;
    private StreamRunLedger ledger;
    private LateMarkFunction fn;

    @BeforeEach
    void setUp() throws Exception {
        db = RecordingJdbc.install();
        Constructor<StreamRunLedger> ctor = StreamRunLedger.class.getDeclaredConstructor(
                String.class, String.class, String.class, String.class, String.class);
        ctor.setAccessible(true);
        ledger = ctor.newInstance(db.url, "tester", "secret", "SJR-late", "LIVE");
        fn = new LateMarkFunction(ledger);
    }

    @AfterEach
    void tearDown() {
        if (db != null) db.close();
    }

    private static NormalizedEvent event(long occurredAtEpochMs) {
        NormalizedEvent e = new NormalizedEvent();
        e.eventId = "E-" + occurredAtEpochMs;
        e.occurredAtEpochMs = occurredAtEpochMs;
        return e;
    }

    private static Collector<NormalizedEvent> collector(List<NormalizedEvent> out) {
        return new Collector<NormalizedEvent>() {
            @Override public void collect(NormalizedEvent record) { out.add(record); }
            @Override public void close() { }
        };
    }

    /** 手写 ProcessFunction.Context（只暴露 currentWatermark），避免 MiniCluster 依赖。 */
    private static ProcessFunction<NormalizedEvent, NormalizedEvent>.Context context(LateMarkFunction owner, long watermark) {
        return owner.new Context() {
            @Override
            public Long timestamp() { return null; }

            @Override
            public TimerService timerService() {
                return new TimerService() {
                    @Override public long currentProcessingTime() { return 0L; }
                    @Override public long currentWatermark() { return watermark; }
                    @Override public void registerProcessingTimeTimer(long time) { }
                    @Override public void deleteProcessingTimeTimer(long time) { }
                    @Override public void registerEventTimeTimer(long time) { }
                    @Override public void deleteEventTimeTimer(long time) { }
                };
            }

            @Override
            public <X> void output(OutputTag<X> outputTag, X value) { }
        };
    }

    private List<RecordingJdbc.Call> lateCountUpdates() {
        return db.callsContaining("input_count=input_count+?");
    }

    private List<RecordingJdbc.Call> watermarkUpdates() {
        return db.callsContaining("SET watermark_at=?");
    }

    @Test
    void occurredBeforeFiniteWatermarkIsMarkedLateAndCounted() throws Exception {
        List<NormalizedEvent> out = new ArrayList<>();
        NormalizedEvent e = event(999L);

        fn.processElement(e, context(fn, 1000L), collector(out));

        assertTrue(e.lateArrival);
        assertEquals(1, out.size());
        assertSame(e, out.get(0), "迟到事件不得丢弃，仍应下发");
        List<RecordingJdbc.Call> counts = lateCountUpdates();
        assertEquals(1, counts.size());
        assertEquals(List.of(0L, 0L, 0L, 1L, 0L, "SJR-late"), counts.get(0).args, "late_count 应 +1");
        List<RecordingJdbc.Call> wms = watermarkUpdates();
        assertEquals(1, wms.size());
        assertEquals(List.of(FlinkTime.formatEpochMs(1000L), "SJR-late"), wms.get(0).args);
    }

    @Test
    void equalOrAfterWatermarkIsNotLate() throws Exception {
        List<NormalizedEvent> out = new ArrayList<>();
        ProcessFunction<NormalizedEvent, NormalizedEvent>.Context ctx = context(fn, 1000L);
        NormalizedEvent equal = event(1000L);
        NormalizedEvent after = event(1001L);

        fn.processElement(equal, ctx, collector(out));
        fn.processElement(after, ctx, collector(out));

        assertFalse(equal.lateArrival, "occurredAt == watermark 不算迟到");
        assertFalse(after.lateArrival);
        assertEquals(2, out.size());
        assertTrue(lateCountUpdates().isEmpty());
        // 同一 watermark 15s 内节流，只上报一次
        assertEquals(1, watermarkUpdates().size());
    }

    @Test
    void uninitializedMinWatermarkNeverMarksLate() throws Exception {
        List<NormalizedEvent> out = new ArrayList<>();
        NormalizedEvent e = event(1L);

        fn.processElement(e, context(fn, Long.MIN_VALUE), collector(out));

        assertFalse(e.lateArrival, "watermark 未初始化（MIN）时不得判迟到");
        assertEquals(1, out.size());
        assertTrue(lateCountUpdates().isEmpty());
        assertTrue(watermarkUpdates().isEmpty(), "MIN watermark 不应上报");
    }

    @Test
    void maxWatermarkNeverMarksLateAndIsNotReported() throws Exception {
        List<NormalizedEvent> out = new ArrayList<>();
        NormalizedEvent e = event(1L);

        fn.processElement(e, context(fn, Long.MAX_VALUE), collector(out));

        assertFalse(e.lateArrival, "watermark 为 MAX（无事件可早于它）时 isLate 返回 false");
        assertEquals(1, out.size());
        assertTrue(lateCountUpdates().isEmpty());
        assertTrue(watermarkUpdates().isEmpty(), "MAX watermark 不应上报");
    }

    @Test
    void lateCountAccumulatesAcrossLateElementsAndAllAreEmitted() throws Exception {
        List<NormalizedEvent> out = new ArrayList<>();
        ProcessFunction<NormalizedEvent, NormalizedEvent>.Context ctx = context(fn, 5000L);
        NormalizedEvent a = event(1000L);
        NormalizedEvent b = event(2000L);
        NormalizedEvent c = event(4999L);

        fn.processElement(a, ctx, collector(out));
        fn.processElement(b, ctx, collector(out));
        fn.processElement(c, ctx, collector(out));

        assertTrue(a.lateArrival && b.lateArrival && c.lateArrival);
        assertEquals(3, out.size());
        List<RecordingJdbc.Call> counts = lateCountUpdates();
        assertEquals(3, counts.size(), "每个迟到元素累加一次 late_count");
        for (RecordingJdbc.Call c1 : counts) {
            assertEquals(List.of(0L, 0L, 0L, 1L, 0L, "SJR-late"), c1.args);
        }
        assertEquals(1, watermarkUpdates().size(), "watermark 上报已节流");
    }

    @Test
    void nonLateElementResetsPreviouslyLateFlag() throws Exception {
        List<NormalizedEvent> out = new ArrayList<>();
        NormalizedEvent e = event(500L);
        e.lateArrival = true;

        fn.processElement(e, context(fn, Long.MIN_VALUE), collector(out));

        assertFalse(e.lateArrival, "非迟到元素应重新写入 lateArrival=false，不能沿用旧标记");
        assertEquals(1, out.size());
        assertTrue(lateCountUpdates().isEmpty());
    }
}
