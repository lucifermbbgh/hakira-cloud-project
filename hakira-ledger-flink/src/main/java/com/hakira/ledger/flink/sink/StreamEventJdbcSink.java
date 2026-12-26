package com.hakira.ledger.flink.sink;

import com.hakira.ledger.flink.contract.CanonicalEventWriter;
import com.hakira.ledger.flink.ledger.StreamRunLedger;
import com.hakira.ledger.flink.model.NormalizedEvent;
import org.apache.flink.api.common.state.CheckpointListener;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.functions.sink.RichSinkFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.DriverManager;

/** 幂等写入 stream_event_record：新插入/同 hash 重复/同 id 不同 hash 进 DLQ（写入逻辑复用 CanonicalEventWriter）。 */
public class StreamEventJdbcSink extends RichSinkFunction<NormalizedEvent> implements CheckpointListener {
    private static final long serialVersionUID = 1L;
    private static final Logger LOG = LoggerFactory.getLogger(StreamEventJdbcSink.class);

    private final StreamRunLedger ledger;
    private transient Connection conn;

    public StreamEventJdbcSink(StreamRunLedger ledger) { this.ledger = ledger; }

    @Override
    public void open(Configuration parameters) throws Exception {
        conn = DriverManager.getConnection(ledger.getJdbcUrl(), ledger.getJdbcUser(), ledger.getJdbcPassword());
        conn.setAutoCommit(true);
    }

    @Override
    public void invoke(NormalizedEvent e, Context context) throws Exception {
        CanonicalEventWriter.Result r = CanonicalEventWriter.write(conn, e, ledger.getRunId(),
                "REPLAY".equals(ledger.getRunMode()));
        if (r.inserted) ledger.addCounts(0, 1, 0, 0, 0);
        else if (r.duplicate) ledger.addCounts(0, 0, 1, 0, 0);
        else ledger.addCounts(0, 0, 0, 0, 1);
    }

    @Override
    public void notifyCheckpointComplete(long checkpointId) {
        try {
            ledger.checkpoint(checkpointId, null);
        } catch (Exception ex) {
            LOG.error("ledger checkpoint update failed: checkpointId={}, error={}", checkpointId, ex.getMessage());
        }
    }

    @Override
    public void close() throws Exception {
        if (conn != null) { try { conn.close(); } catch (Exception ignored) {} }
        super.close();
    }
}
