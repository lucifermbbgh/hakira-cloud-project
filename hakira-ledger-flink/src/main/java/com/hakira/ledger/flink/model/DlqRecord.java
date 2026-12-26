package com.hakira.ledger.flink.model;

import java.io.Serializable;

/** DLQ 坏事件（含原因与原始载荷）。 */
public class DlqRecord implements Serializable {
    private static final long serialVersionUID = 1L;
    public String topic;
    public int partitionNo;
    public long kafkaOffset;
    public String eventId;
    public String reasonCode;
    public String reasonDetail;
    public String payloadHash;
    public String rawPayload;

    public DlqRecord() {}

    public static DlqRecord of(RawKafkaRecord raw, String eventId, String reasonCode, String reasonDetail,
                               String payloadHash, String rawPayload) {
        DlqRecord d = new DlqRecord();
        d.topic = raw == null ? null : raw.topic;
        d.partitionNo = raw == null ? 0 : raw.partition;
        d.kafkaOffset = raw == null ? 0L : raw.offset;
        d.eventId = eventId;
        d.reasonCode = reasonCode;
        d.reasonDetail = reasonDetail == null ? null : (reasonDetail.length() > 1000 ? reasonDetail.substring(0, 1000) : reasonDetail);
        d.payloadHash = payloadHash;
        d.rawPayload = rawPayload;
        return d;
    }
}
