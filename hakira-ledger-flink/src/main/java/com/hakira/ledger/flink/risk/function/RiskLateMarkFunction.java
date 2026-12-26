package com.hakira.ledger.flink.risk.function;

import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import org.apache.flink.api.common.state.CheckpointListener;
import org.apache.flink.streaming.api.functions.ProcessFunction;
import org.apache.flink.util.Collector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** B1 迟到标注：occurredAt < 当前水印 → late_arrival=1（不丢弃），并刷新账本 watermark_at。 */
public class RiskLateMarkFunction extends ProcessFunction<NormalizedEvent, NormalizedEvent> implements CheckpointListener {
    private static final Logger LOG = LoggerFactory.getLogger(RiskLateMarkFunction.class);
    private static final long serialVersionUID = 1L;
    private final RiskRunLedger ledger;
    private final RiskMetrics metrics;
    private transient long lastSentWatermark = Long.MIN_VALUE;
    private transient long lastWatermarkSentAt = 0L;

    public RiskLateMarkFunction(RiskRunLedger ledger, RiskMetrics metrics) {
        this.ledger = ledger;
        this.metrics = metrics;
    }

    @Override
    public void notifyCheckpointComplete(long checkpointId) {
        try {
            metrics.flush(ledger);
        } catch (Exception ex) {
            LOG.warn("b1 late-mark metrics flush on checkpoint failed: {}", ex.getMessage());
        }
    }

    public static boolean isLate(long watermark, long occurredAtEpochMs) {
        return watermark != Long.MIN_VALUE && watermark != Long.MAX_VALUE && occurredAtEpochMs < watermark;
    }

    @Override
    public void processElement(NormalizedEvent e, Context ctx, Collector<NormalizedEvent> out) {
        long wm = ctx.timerService().currentWatermark();
        boolean late = isLate(wm, e.occurredAtEpochMs);
        e.lateArrival = late;
        if (late) metrics.recordLate();
        if (wm > Long.MIN_VALUE && wm < Long.MAX_VALUE) {
            long now = System.currentTimeMillis();
            if (wm > lastSentWatermark || now - lastWatermarkSentAt >= 15000L) {
                ledger.updateWatermark(wm);
                lastSentWatermark = Math.max(lastSentWatermark, wm);
                lastWatermarkSentAt = now;
            }
        }
        out.collect(e);
        metrics.maybeFlush(ledger, System.currentTimeMillis());
    }
}
