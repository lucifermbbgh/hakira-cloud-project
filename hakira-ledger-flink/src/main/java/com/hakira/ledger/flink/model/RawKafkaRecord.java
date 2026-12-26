package com.hakira.ledger.flink.model;

import java.io.Serializable;

/** Kafka 原始记录（保留 topic/partition/offset 血缘）。 */
public class RawKafkaRecord implements Serializable {
    private static final long serialVersionUID = 1L;
    public String topic;
    public int partition;
    public long offset;
    public long recordTimestamp;
    public byte[] value;

    public RawKafkaRecord() {}

    public RawKafkaRecord(String topic, int partition, long offset, long recordTimestamp, byte[] value) {
        this.topic = topic;
        this.partition = partition;
        this.offset = offset;
        this.recordTimestamp = recordTimestamp;
        this.value = value;
    }
}
