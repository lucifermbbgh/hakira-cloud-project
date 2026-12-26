package com.hakira.ledger.flink.market.function;

import com.hakira.ledger.flink.contract.CanonicalEventWriter;
import com.hakira.ledger.flink.contract.DlqEventWriter;
import com.hakira.ledger.flink.contract.EventEnvelopeNormalizer;
import com.hakira.ledger.flink.contract.NormalizationResult;
import com.hakira.ledger.flink.market.job.MarketTopics;
import com.hakira.ledger.flink.market.metrics.MarketMetrics;
import com.hakira.ledger.flink.model.DlqRecord;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.model.RawKafkaRecord;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.util.RiskJdbc;
import org.apache.flink.api.common.state.CheckpointListener;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.functions.ProcessFunction;
import org.apache.flink.util.Collector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * B2 入口算子：B0 normalizer → 仅接受 MARKET.QUOTE_SNAPSHOT / ANNOUNCEMENT.PUBLISHED →
 * canonical（CanonicalEventWriter，重复 eventId/hash 仍继续向下游评估）→ 主输出 NormalizedEvent；
 * 非法/不支持类型写 stream_dlq_event（DlqEventWriter）。
 */
public class MarketIngestFunction extends ProcessFunction<RawKafkaRecord, NormalizedEvent> implements CheckpointListener {
    private static final long serialVersionUID = 1L;
    private static final Logger LOG = LoggerFactory.getLogger(MarketIngestFunction.class);
    private static final Set<String> SUPPORTED = Set.of(MarketTopics.QUOTE, MarketTopics.ANNOUNCEMENT);

    private final RiskRunLedger ledger;
    private final EventEnvelopeNormalizer normalizer;
    private final MarketMetrics metrics;
    private transient Connection conn;
    private transient ScheduledExecutorService heartbeatExecutor;

    public MarketIngestFunction(RiskRunLedger ledger, EventEnvelopeNormalizer normalizer, MarketMetrics metrics) {
        this.ledger = ledger;
        this.normalizer = normalizer;
        this.metrics = metrics;
    }

    private boolean isReplay() { return "REPLAY".equals(ledger.getRunMode()); }

    @Override
    public void open(Configuration parameters) throws Exception {
        super.open(parameters);
        conn = RiskJdbc.connect(ledger.getJdbcUrl(), ledger.getJdbcUser(), ledger.getJdbcPassword());
        conn.setAutoCommit(true);
        heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "b2-ledger-heartbeat");
            t.setDaemon(true);
            return t;
        });
        heartbeatExecutor.scheduleAtFixedRate(() -> {
            try { ledger.heartbeat(); } catch (Exception ex) { LOG.warn("b2 ledger heartbeat failed: {}", ex.getMessage()); }
        }, 15L, 15L, TimeUnit.SECONDS);
    }

    @Override
    public void close() throws Exception {
        try { metrics.flush(ledger); } catch (Exception ex) { LOG.warn("b2 ingest metrics flush failed: {}", ex.getMessage()); }
        if (heartbeatExecutor != null) heartbeatExecutor.shutdownNow();
        if (conn != null) { try { conn.close(); } catch (Exception ignored) {} }
        super.close();
    }

    @Override
    public void notifyCheckpointComplete(long checkpointId) {
        try { metrics.flush(ledger); } catch (Exception ex) { LOG.warn("b2 ingest metrics flush on checkpoint failed: {}", ex.getMessage()); }
    }

    @Override
    public void processElement(RawKafkaRecord raw, Context ctx, Collector<NormalizedEvent> out) throws Exception {
        long nowMs = System.currentTimeMillis();
        metrics.recordInput();
        NormalizationResult r;
        try {
            r = normalizer.normalize(raw, nowMs);
        } catch (Exception e) {
            LOG.warn("b2 normalize exception topic={} partition={} offset={}: {}", raw.topic, raw.partition, raw.offset, e.getMessage());
            boolean inserted = DlqEventWriter.write(conn, raw.topic, raw.partition, raw.offset, null, "INTERNAL_ERROR",
                    "normalize exception: " + e.getMessage(), null,
                    raw.value == null ? null : new String(raw.value, java.nio.charset.StandardCharsets.UTF_8), ledger.getRunId());
            if (inserted) metrics.recordDlq();
            metrics.maybeFlush(ledger, nowMs);
            return;
        }
        if (!r.isOk()) {
            DlqRecord d = r.dlq;
            boolean inserted = DlqEventWriter.write(conn, d.topic, d.partitionNo, d.kafkaOffset, d.eventId,
                    d.reasonCode, d.reasonDetail, d.payloadHash, d.rawPayload, ledger.getRunId());
            if (inserted) metrics.recordDlq();
            metrics.maybeFlush(ledger, nowMs);
            return;
        }
        NormalizedEvent ev = r.event;
        if (!SUPPORTED.contains(ev.eventType)) {
            boolean inserted = DlqEventWriter.write(conn, ev.topic, ev.partitionNo, ev.kafkaOffset, ev.eventId,
                    "EVENT_TYPE_UNSUPPORTED", "eventType=" + ev.eventType, ev.rawPayloadHash, ev.rawPayload, ledger.getRunId());
            if (inserted) metrics.recordDlq();
            metrics.maybeFlush(ledger, nowMs);
            return;
        }
        CanonicalEventWriter.Result cr = CanonicalEventWriter.write(conn, ev, ledger.getRunId(), isReplay());
        if (cr.conflictDlq) {
            // conflict 已写 EVENT_ID_CONFLICT DLQ：本事件到此为止，不得再写 snapshot/告警/公告
            metrics.recordDlq();
            metrics.maybeFlush(ledger, nowMs);
            return;
        }
        if (cr.inserted) metrics.recordCanonicalInserted();
        else if (cr.duplicate) metrics.recordCanonicalDuplicate();
        ev.replay = isReplay();
        out.collect(ev);
        metrics.maybeFlush(ledger, nowMs);
    }
}