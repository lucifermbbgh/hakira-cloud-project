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

/** 账户窗口（keyed by accountId）：TRADE_BURST_1M（1m/lateness 60s/≥10 笔）+ ACCOUNT_DAILY_AMOUNT（tradeDate/≥5,000,000）。 */
public class AccountWindowFunction extends KeyedProcessFunction<String, NormalizedEvent, AlertHit> implements CheckpointListener {
    private static final Logger LOG = LoggerFactory.getLogger(AccountWindowFunction.class);
    private static final long serialVersionUID = 1L;
    private final RiskRunLedger ledger;
    private final RiskMetrics metrics;
    private transient MapState<Long, WindowAgg> burstWindows;
    private transient MapState<Long, WindowAgg> dailyWindows;

    public AccountWindowFunction(RiskRunLedger ledger, RiskMetrics metrics) {
        this.ledger = ledger;
        this.metrics = metrics;
    }

    @Override
    public void open(Configuration parameters) throws Exception {
        super.open(parameters);
        burstWindows = getRuntimeContext().getMapState(
                new MapStateDescriptor<>("b1-trade-burst-windows", Long.class, WindowAgg.class));
        dailyWindows = getRuntimeContext().getMapState(
                new MapStateDescriptor<>("b1-account-daily-windows", Long.class, WindowAgg.class));
    }

    @Override
    public void processElement(NormalizedEvent e, Context ctx, Collector<AlertHit> out) throws Exception {
        WindowFunctionSupport.process("TRADE_BURST_1M", burstWindows, e, ctx, out, metrics, ledger);
        WindowFunctionSupport.process("ACCOUNT_DAILY_AMOUNT", dailyWindows, e, ctx, out, metrics, ledger);
    }

    @Override
    public void notifyCheckpointComplete(long checkpointId) {
        try {
            metrics.flush(ledger);
        } catch (Exception ex) {
            LOG.warn("b1 account-window metrics flush on checkpoint failed: {}", ex.getMessage());
        }
    }

    @Override
    public void onTimer(long timestamp, OnTimerContext ctx, Collector<AlertHit> out) throws Exception {
        WindowSpec burst = RiskRuleCatalog.require("TRADE_BURST_1M").windowSpec();
        long burstStart = timestamp - burst.windowMs - burst.latenessMs;
        if (burstWindows.contains(burstStart)) burstWindows.remove(burstStart);
        WindowSpec daily = RiskRuleCatalog.require("ACCOUNT_DAILY_AMOUNT").windowSpec();
        long dailyStart = timestamp - daily.windowMs - daily.latenessMs;
        if (dailyWindows.contains(dailyStart)) dailyWindows.remove(dailyStart);
    }
}
