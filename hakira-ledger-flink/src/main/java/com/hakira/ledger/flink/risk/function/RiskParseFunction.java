package com.hakira.ledger.flink.risk.function;

import com.hakira.ledger.flink.contract.EventEnvelopeNormalizer;
import com.hakira.ledger.flink.contract.NormalizationResult;
import com.hakira.ledger.flink.ledger.StreamRunLedger;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.model.RawKafkaRecord;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import org.apache.flink.api.common.state.CheckpointListener;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.functions.ProcessFunction;
import org.apache.flink.util.Collector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** B1 解析：复用 B0 EventEnvelopeNormalizer；非法信封只计数（不重复写 DLQ）；启动 15s 心跳线程。 */
public class RiskParseFunction extends ProcessFunction<RawKafkaRecord, NormalizedEvent> implements CheckpointListener {
    private static final long serialVersionUID = 1L;
    private static final Logger LOG = LoggerFactory.getLogger(RiskParseFunction.class);
    private final RiskRunLedger ledger;
    private final EventEnvelopeNormalizer normalizer;
    private final RiskMetrics metrics;
    private transient ScheduledExecutorService heartbeatExecutor;

    public RiskParseFunction(RiskRunLedger ledger, EventEnvelopeNormalizer normalizer, RiskMetrics metrics) {
        this.ledger = ledger;
        this.normalizer = normalizer;
        this.metrics = metrics;
    }

    @Override
    public void open(Configuration parameters) throws Exception {
        super.open(parameters);
        heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "b1-ledger-heartbeat");
            t.setDaemon(true);
            return t;
        });
        heartbeatExecutor.scheduleAtFixedRate(() -> {
            try {
                ledger.heartbeat();
            } catch (Exception ex) {
                LOG.warn("b1 ledger heartbeat failed: {}", ex.getMessage());
            }
        }, 15L, 15L, TimeUnit.SECONDS);
    }

    @Override
    public void notifyCheckpointComplete(long checkpointId) {
        try {
            metrics.flush(ledger);
        } catch (Exception ex) {
            LOG.warn("b1 parse metrics flush on checkpoint failed: {}", ex.getMessage());
        }
    }

    @Override
    public void close() throws Exception {
        if (heartbeatExecutor != null) heartbeatExecutor.shutdownNow();
        super.close();
    }

    @Override
    public void processElement(RawKafkaRecord raw, Context ctx, Collector<NormalizedEvent> out) {
        boolean valid;
        try {
            NormalizationResult r = normalizer.normalize(raw, System.currentTimeMillis());
            valid = r.isOk();
            if (valid) {
                r.event.replay = "REPLAY".equals(ledger.getRunMode());
                out.collect(r.event);
            } else {
                LOG.debug("b1 invalid envelope skipped: topic={} part={} off={} code={}",
                        raw.topic, raw.partition, raw.offset, r.dlq == null ? null : r.dlq.reasonCode);
            }
        } catch (Exception e) {
            valid = false;
            LOG.warn("b1 normalize exception: {}", e.getMessage());
        }
        metrics.recordInput(valid);
        metrics.maybeFlush(ledger, System.currentTimeMillis());
    }
}
