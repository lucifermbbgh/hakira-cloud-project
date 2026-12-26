package com.hakira.ledger.flink.risk.function;

import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.WindowAgg;
import com.hakira.ledger.flink.risk.model.WindowSpec;
import com.hakira.ledger.flink.risk.rule.RiskRuleCatalog;
import org.apache.flink.api.common.state.CheckpointListener;
import org.apache.flink.api.common.state.MapState;
import org.apache.flink.api.common.state.MapStateDescriptor;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.functions.KeyedProcessFunction;
import org.apache.flink.util.Collector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 单规则窗口算子基类：MapState<windowStartMs, WindowAgg> + event-time timer 清理。 */
public abstract class AbstractSingleWindowFunction extends KeyedProcessFunction<String, NormalizedEvent, AlertHit> implements CheckpointListener {
    private static final Logger LOG = LoggerFactory.getLogger(AbstractSingleWindowFunction.class);
    private static final long serialVersionUID = 1L;
    protected final RiskRunLedger ledger;
    protected final RiskMetrics metrics;
    private final String ruleCode;
    private final String stateName;
    protected transient MapState<Long, WindowAgg> windows;

    protected AbstractSingleWindowFunction(String ruleCode, String stateName, RiskRunLedger ledger, RiskMetrics metrics) {
        this.ruleCode = ruleCode;
        this.stateName = stateName;
        this.ledger = ledger;
        this.metrics = metrics;
    }

    @Override
    public void open(Configuration parameters) throws Exception {
        super.open(parameters);
        windows = getRuntimeContext().getMapState(new MapStateDescriptor<>(stateName, Long.class, WindowAgg.class));
    }

    @Override
    public void processElement(NormalizedEvent e, Context ctx, Collector<AlertHit> out) throws Exception {
        WindowFunctionSupport.process(ruleCode, windows, e, ctx, out, metrics, ledger);
    }

    @Override
    public void notifyCheckpointComplete(long checkpointId) {
        try {
            metrics.flush(ledger);
        } catch (Exception ex) {
            LOG.warn("b1 window metrics flush on checkpoint failed: {}", ex.getMessage());
        }
    }

    @Override
    public void onTimer(long timestamp, OnTimerContext ctx, Collector<AlertHit> out) throws Exception {
        WindowSpec spec = RiskRuleCatalog.require(ruleCode).windowSpec();
        long windowStart = timestamp - spec.windowMs - spec.latenessMs;
        if (windows.contains(windowStart)) windows.remove(windowStart);
    }
}
