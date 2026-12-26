package com.hakira.ledger.flink.sink;

import com.hakira.ledger.flink.contract.DlqEventWriter;
import com.hakira.ledger.flink.ledger.StreamRunLedger;
import com.hakira.ledger.flink.model.DlqRecord;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.functions.sink.RichSinkFunction;

import java.sql.Connection;
import java.sql.DriverManager;

/** DLQ side output 写 stream_dlq_event（同坐标同原因 upsert last_seen；SQL/幂等复用 DlqEventWriter）。 */
public class StreamDlqJdbcSink extends RichSinkFunction<DlqRecord> {
    private static final long serialVersionUID = 1L;

    private final StreamRunLedger ledger;
    private transient Connection conn;

    public StreamDlqJdbcSink(StreamRunLedger ledger) { this.ledger = ledger; }

    @Override
    public void open(Configuration parameters) throws Exception {
        conn = DriverManager.getConnection(ledger.getJdbcUrl(), ledger.getJdbcUser(), ledger.getJdbcPassword());
        conn.setAutoCommit(true);
    }

    @Override
    public void invoke(DlqRecord d, Context context) throws Exception {
        DlqEventWriter.writeUpsert(conn, d.topic, d.partitionNo, d.kafkaOffset, d.eventId, d.reasonCode,
                d.reasonDetail, d.payloadHash, d.rawPayload, ledger.getRunId());
        ledger.addCounts(0, 0, 0, 0, 1);
    }

    @Override
    public void close() throws Exception {
        if (conn != null) { try { conn.close(); } catch (Exception ignored) {} }
        super.close();
    }
}
