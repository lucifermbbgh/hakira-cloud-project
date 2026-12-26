package com.hakira.ledger.flink.risk.watermark;

import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import org.apache.flink.api.common.eventtime.Watermark;
import org.apache.flink.api.common.eventtime.WatermarkGenerator;
import org.apache.flink.api.common.eventtime.WatermarkOutput;

import java.util.function.LongSupplier;

/**
 * B1 水印生成器：maxSeen − outOfOrderMs；LIVE 再用 now − outOfOrderMs 推进（空闲墙钟），
 * REPLAY 只用 maxSeen（不启用墙钟），单调不回退。初始 Long.MIN_VALUE 表示尚未见过事件/不得推进。
 */
public class RiskWatermarkGenerator implements WatermarkGenerator<NormalizedEvent> {
    private final long outOfOrderMs;
    private final boolean idleClockEnabled;
    private final LongSupplier clock; // null => System.currentTimeMillis
    private final RiskMetrics metrics;
    private final RiskRunLedger ledger;
    private long maxSeen = Long.MIN_VALUE;
    private long lastEmitted = Long.MIN_VALUE;
    private long idleAdvances = 0L;

    public RiskWatermarkGenerator(long outOfOrderMs, boolean idleClockEnabled) {
        this(outOfOrderMs, idleClockEnabled, null, null, null);
    }

    public RiskWatermarkGenerator(long outOfOrderMs, boolean idleClockEnabled, LongSupplier clock,
                                  RiskMetrics metrics, RiskRunLedger ledger) {
        this.outOfOrderMs = outOfOrderMs;
        this.idleClockEnabled = idleClockEnabled;
        this.clock = clock;
        this.metrics = metrics;
        this.ledger = ledger;
    }

    @Override
    public void onEvent(NormalizedEvent event, long eventTimestamp, WatermarkOutput output) {
        maxSeen = Math.max(maxSeen, event.occurredAtEpochMs);
    }

    @Override
    public void onPeriodicEmit(WatermarkOutput output) {
        long now = clock == null ? System.currentTimeMillis() : clock.getAsLong();
        long candidate = Long.MIN_VALUE;
        boolean idleAdvanced = false;
        if (maxSeen != Long.MIN_VALUE) candidate = maxSeen - outOfOrderMs;
        if (idleClockEnabled) {
            long idleCandidate = now - outOfOrderMs;
            if (idleCandidate > candidate) {
                candidate = idleCandidate;
                idleAdvanced = true;
            }
        }
        if (candidate == Long.MIN_VALUE) return;
        if (candidate > lastEmitted) {
            lastEmitted = candidate;
            output.emitWatermark(new Watermark(candidate));
            if (idleAdvanced) {
                idleAdvances++;
                if (metrics != null) {
                    metrics.recordIdleAdvance();
                    if (ledger != null) metrics.maybeFlush(ledger, now);
                }
            }
        }
    }

    public long maxSeen() { return maxSeen; }
    public long lastEmitted() { return lastEmitted; }
    public long idleAdvances() { return idleAdvances; }
}
