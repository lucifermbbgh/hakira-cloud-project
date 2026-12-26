package com.hakira.ledger.flink.job;

import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class OptionsAndOffsetTest {
    @Test
    void liveDefaults() {
        StreamIngestOptions o = StreamIngestOptions.parse(new String[]{"--mode", "LIVE"});
        assertFalse(o.isReplay());
        assertEquals("flink-b0-stream-ingest-live", o.groupId);
        assertEquals("b0-stream-ingest-normalize", o.name);
        assertEquals(30000L, o.watermarkOutOfOrderMs);
    }

    @Test
    void replayForcesIndependentGroupAndRequiresOffsets() {
        StreamIngestOptions o = StreamIngestOptions.parse(new String[]{
                "--mode=REPLAY", "--startOffsets={\"trade-events\":[{\"partition\":0,\"offset\":1}]}",
                "--endOffsets={\"trade-events\":[{\"partition\":0,\"offset\":2}]}", "--replayKey=k1",
                "--group-id=flink-b0-stream-ingest-live"});
        assertTrue(o.isReplay());
        assertEquals("flink-b0-stream-ingest-replay", o.groupId);
        assertEquals("b0-stream-ingest-replay", o.name);
        assertEquals("k1", o.replayKey);
        assertThrows(IllegalArgumentException.class, () -> StreamIngestOptions.parse(new String[]{"--mode", "REPLAY"}));
        assertThrows(IllegalArgumentException.class, () -> StreamIngestOptions.parse(new String[]{"--nope", "x"}));
    }

    @Test
    void runIdIsNotACliOption() {
        // 账本 runId 由作业自动生成；不保留解析了却不使用的 --runId 死参数。
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> StreamIngestOptions.parse(new String[]{"--runId", "SJR-20261226-000000-test"}));
        assertTrue(e.getMessage().contains("runId"));
    }

    @Test
    void offsetsRoundTripAndRejectInvalid() {
        Map<TopicPartition, Long> m = new LinkedHashMap<>();
        m.put(new TopicPartition("trade-events", 0), 100L);
        m.put(new TopicPartition("audit-events", 1), 5L);
        String json = KafkaOffsets.toOffsetJson(m);
        Map<TopicPartition, Long> parsed = KafkaOffsets.parseOffsets(json);
        assertEquals(m, parsed);
        assertThrows(IllegalArgumentException.class, () -> KafkaOffsets.parseOffsets("{bad"));
        assertThrows(IllegalArgumentException.class,
                () -> KafkaOffsets.parseOffsets("{\"t\":[{\"partition\":0,\"offset\":-1}]}"));
    }

    @Test
    void cancellationDetectionAndLateBoundary() {
        assertTrue(StreamIngestJob.isCancellation(new RuntimeException("Job was cancelled by user")));
        assertTrue(StreamIngestJob.isCancellation(new java.util.concurrent.CancellationException("x")));
        assertTrue(StreamIngestJob.isCancellation(new InterruptedException()));
        assertFalse(StreamIngestJob.isCancellation(new RuntimeException("boom")));
        assertTrue(com.hakira.ledger.flink.function.LateMarkFunction.isLate(1000L, 999L));
        assertFalse(com.hakira.ledger.flink.function.LateMarkFunction.isLate(1000L, 1000L));
        assertFalse(com.hakira.ledger.flink.function.LateMarkFunction.isLate(Long.MIN_VALUE, 1L));
        assertFalse(com.hakira.ledger.flink.function.LateMarkFunction.isLate(Long.MAX_VALUE, 1L));
    }
}
