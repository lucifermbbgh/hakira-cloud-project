package com.hakira.ledger.flink.model;

import java.io.Serializable;

/** 规范化事件（字段与 stream_event_record 一一对应；时间用 DB 格式字符串避免序列化问题）。 */
public class NormalizedEvent implements Serializable {
    private static final long serialVersionUID = 1L;
    public String eventId;
    public String eventType;
    public String source;
    public String schemaVersion;
    public String eventIdOrigin;
    public String topic;
    public int partitionNo;
    public long kafkaOffset;
    public long occurredAtEpochMs;
    public String occurredAt;
    public String publishedAt;
    public String receivedAt;
    public String tradeDate;
    public boolean lateArrival;
    public boolean replay;
    public String subject;
    public String correlationId;
    public String rawPayloadHash;
    public String rawPayload;
    public String dataJson;
    public String ingestRunId;

    public NormalizedEvent() {}
}
