package com.hakira.ledger.flink.risk.function;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.model.EvalSkip;
import com.hakira.ledger.flink.risk.model.WindowAgg;
import com.hakira.ledger.flink.risk.model.WindowSpec;
import com.hakira.ledger.flink.risk.rule.EventFields;
import com.hakira.ledger.flink.risk.rule.RiskRuleCatalog;
import com.hakira.ledger.flink.risk.rule.WindowRuleEvaluator;
import com.hakira.ledger.flink.risk.util.RiskJson;
import org.apache.flink.api.common.state.MapState;
import org.apache.flink.streaming.api.functions.KeyedProcessFunction;
import org.apache.flink.util.Collector;

import java.util.Map;

/**
 * 窗口 KeyedProcessFunction 公共处理（§4.5）：事件时间固定窗口 + seenEventIds 聚合幂等 +
 * 首次达阈值立即产出 + windowEnd+lateness 事件时间 timer 清理 + 超窗迟到 EVAL_SKIP。
 */
public final class WindowFunctionSupport {
    private WindowFunctionSupport() {}

    public static void process(String ruleCode, MapState<Long, WindowAgg> windows, NormalizedEvent e,
                               KeyedProcessFunction<String, NormalizedEvent, AlertHit>.Context ctx,
                               Collector<AlertHit> out, RiskMetrics metrics, RiskRunLedger ledger) throws Exception {
        AlertRuleSpec rule = RiskRuleCatalog.require(ruleCode);
        Map<String, Object> data = RiskJson.parseData(e.dataJson);
        if (!WindowRuleEvaluator.matches(rule, e, data)) return;
        WindowSpec spec = rule.windowSpec();
        WindowRuleEvaluator.Bounds b = WindowRuleEvaluator.bounds(rule, spec, e);
        if (b == null) return;
        long wm = ctx.timerService().currentWatermark();
        long detectedAtMs = System.currentTimeMillis();
        if (wm > Long.MIN_VALUE && wm < Long.MAX_VALUE && b.endMs + spec.latenessMs <= wm) {
            EvalSkip skip = EvalSkip.of(rule, e, detectedAtMs, "LATE_AFTER_WINDOW_CLOSED",
                    "window closed: windowEnd+lateness <= watermark");
            skip.windowStart = FlinkTime.formatEpochMs(b.startMs);
            skip.windowEnd = FlinkTime.formatEpochMs(b.endMs);
            ctx.output(RiskTags.SKIP_TAG, skip);
            return;
        }
        WindowAgg agg = windows.get(b.startMs);
        if (agg == null) {
            agg = new WindowAgg(b.startMs, b.endMs, b.key);
            ctx.timerService().registerEventTimeTimer(b.endMs + spec.latenessMs);
        }
        boolean wasTruncated = agg.truncated;
        WindowAgg.OfferOutcome oc = agg.accept(e.eventId, EventFields.decimal(data, "amount"));
        if (oc == WindowAgg.OfferOutcome.DUPLICATE) return;
        if (oc == WindowAgg.OfferOutcome.TRUNCATED) {
            windows.put(b.startMs, agg);
            if (!wasTruncated) {
                metrics.recordTruncated();
                metrics.maybeFlush(ledger, System.currentTimeMillis());
            }
            return;
        }
        boolean fire = false;
        if (!agg.fired && WindowRuleEvaluator.thresholdReached(rule, agg)) {
            agg.fired = true;
            fire = true;
        }
        windows.put(b.startMs, agg);
        if (fire) {
            out.collect(WindowRuleEvaluator.buildHit(rule, spec, e, data, agg, detectedAtMs));
        }
        metrics.maybeFlush(ledger, System.currentTimeMillis());
    }
}
