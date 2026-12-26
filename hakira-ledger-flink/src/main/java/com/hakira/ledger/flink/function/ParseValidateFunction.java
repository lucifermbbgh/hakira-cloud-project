package com.hakira.ledger.flink.function;

import com.hakira.ledger.flink.contract.EventEnvelopeNormalizer;
import com.hakira.ledger.flink.contract.NormalizationResult;
import com.hakira.ledger.flink.ledger.StreamRunLedger;
import com.hakira.ledger.flink.model.DlqRecord;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.model.RawKafkaRecord;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.functions.ProcessFunction;
import org.apache.flink.util.Collector;
import org.apache.flink.util.OutputTag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** 解析/校验：合法事件进入时间语义，坏事件走 DLQ side output；启动心跳线程。 */
public class ParseValidateFunction extends ProcessFunction<RawKafkaRecord, NormalizedEvent> {
    private static final long serialVersionUID = 1L;
    private static final Logger LOG = LoggerFactory.getLogger(ParseValidateFunction.class);
    public static final OutputTag<DlqRecord> DLQ_TAG = new OutputTag<DlqRecord>("dlq") {};

    private final StreamRunLedger ledger;
    private final EventEnvelopeNormalizer normalizer;
    private transient ScheduledExecutorService heartbeatExecutor;

    public ParseValidateFunction(StreamRunLedger ledger, EventEnvelopeNormalizer normalizer) {
        this.ledger = ledger;
        this.normalizer = normalizer;
    }

    @Override
    public void open(Configuration parameters) throws Exception {
        super.open(parameters);
        heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "b0-ledger-heartbeat");
            t.setDaemon(true);
            return t;
        });
        heartbeatExecutor.scheduleAtFixedRate(() -> {
            try {
                ledger.heartbeat();
            } catch (Exception ex) {
                LOG.warn("ledger heartbeat failed: {}", ex.getMessage());
            }
        }, 15L, 15L, TimeUnit.SECONDS);
    }

    @Override
    public void close() throws Exception {
        if (heartbeatExecutor != null) heartbeatExecutor.shutdownNow();
        super.close();
    }

    @Override
    public void processElement(RawKafkaRecord raw, Context ctx, Collector<NormalizedEvent> out) {
        NormalizationResult r;
        try {
            r = normalizer.normalize(raw, System.currentTimeMillis());
        } catch (Exception e) {
            r = NormalizationResult.dlq(DlqRecord.of(raw, null, "INTERNAL_ERROR",
                    e.getClass().getSimpleName() + ": " + e.getMessage(), null, null));
        }
        if (r.isOk()) {
            r.event.replay = "REPLAY".equals(ledger.getRunMode());
            out.collect(r.event);
        } else {
            ctx.output(DLQ_TAG, r.dlq);
        }
        ledger.addCounts(1, 0, 0, 0, 0);
    }
}
