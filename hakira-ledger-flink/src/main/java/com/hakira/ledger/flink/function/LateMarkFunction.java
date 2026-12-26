package com.hakira.ledger.flink.function;

import com.hakira.ledger.flink.ledger.StreamRunLedger;
import com.hakira.ledger.flink.model.NormalizedEvent;
import org.apache.flink.streaming.api.functions.ProcessFunction;
import org.apache.flink.util.Collector;

/** 迟到判定：occurredAt < 当前 watermark 标记 late_arrival（不丢弃）。 */
public class LateMarkFunction extends ProcessFunction<NormalizedEvent, NormalizedEvent> {
    private static final long serialVersionUID = 1L;
    private final StreamRunLedger ledger;
    private transient long lastSentWatermark = Long.MIN_VALUE;
    private transient long lastWatermarkSentAt = 0L;

    public LateMarkFunction(StreamRunLedger ledger) {
        this.ledger = ledger;
    }

    public static boolean isLate(long watermark, long occurredAtEpochMs) {
        return watermark != Long.MIN_VALUE && watermark != Long.MAX_VALUE && occurredAtEpochMs < watermark;
    }

    @Override
    public void processElement(NormalizedEvent e, Context ctx, Collector<NormalizedEvent> out) {
        long wm = ctx.timerService().currentWatermark();
        boolean late = isLate(wm, e.occurredAtEpochMs);
        e.lateArrival = late;
        if (late) ledger.addCounts(0, 0, 0, 1, 0);
        if (wm > Long.MIN_VALUE && wm < Long.MAX_VALUE) {
            long now = System.currentTimeMillis();
            if (wm > lastSentWatermark || now - lastWatermarkSentAt >= 15000L) {
                ledger.updateWatermark(wm);
                lastSentWatermark = Math.max(lastSentWatermark, wm);
                lastWatermarkSentAt = now;
            }
        }
        out.collect(e);
    }
}
