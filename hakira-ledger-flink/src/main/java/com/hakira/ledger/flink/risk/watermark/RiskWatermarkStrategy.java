package com.hakira.ledger.flink.risk.watermark;

import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import org.apache.flink.api.common.eventtime.SerializableTimestampAssigner;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;

/** B1 水印策略：事件时间 = occurredAtEpochMs；乱序 30s；LIVE 空闲墙钟推进，REPLAY 不启用。 */
public final class RiskWatermarkStrategy {
    private RiskWatermarkStrategy() {}

    public static WatermarkStrategy<NormalizedEvent> create(long outOfOrderMs, boolean idleClockEnabled,
                                                           RiskMetrics metrics, RiskRunLedger ledger) {
        return WatermarkStrategy
                .<NormalizedEvent>forGenerator(ctx -> new RiskWatermarkGenerator(outOfOrderMs, idleClockEnabled, null, metrics, ledger))
                .withTimestampAssigner((SerializableTimestampAssigner<NormalizedEvent>) (e, ts) -> e.occurredAtEpochMs);
    }
}
