package com.hakira.ledger.flink.risk.source;

import com.hakira.ledger.flink.model.RawKafkaRecord;
import com.hakira.ledger.flink.source.KafkaRecordDeserialization;
import org.apache.flink.api.common.eventtime.Watermark;
import org.apache.flink.api.connector.source.Boundedness;
import org.apache.flink.api.connector.source.ReaderOutput;
import org.apache.flink.api.connector.source.SourceOutput;
import org.apache.flink.connector.kafka.source.KafkaSource;
import org.apache.flink.connector.kafka.source.enumerator.initializer.OffsetsInitializer;
import org.apache.flink.connector.kafka.source.split.KafkaPartitionSplit;
import org.apache.flink.core.io.InputStatus;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-03 B1 REPLAY drain：bounded 输入结束后保持 Source 存活至 drainMs（processing-time timer 可到期）。 */
class ReplayDrainSourceTest {

    static class FakeReader implements org.apache.flink.api.connector.source.SourceReader<RawKafkaRecord, KafkaPartitionSplit> {
        final List<RawKafkaRecord> records;
        int idx = 0;
        int snapshotCalls = 0, closeCalls = 0, addSplitsCalls = 0, notifyNoMoreSplitsCalls = 0;
        CompletableFuture<Void> available = CompletableFuture.completedFuture(null);

        FakeReader(List<RawKafkaRecord> records) { this.records = records; }

        @Override public void start() {}
        @Override public InputStatus pollNext(ReaderOutput<RawKafkaRecord> output) {
            if (idx < records.size()) {
                output.collect(records.get(idx++));
                return InputStatus.MORE_AVAILABLE;
            }
            return InputStatus.END_OF_INPUT;
        }
        @Override public List<KafkaPartitionSplit> snapshotState(long checkpointId) {
            snapshotCalls++;
            return List.of();
        }
        @Override public CompletableFuture<Void> isAvailable() { return available; }
        @Override public void addSplits(List<KafkaPartitionSplit> splits) { addSplitsCalls++; }
        @Override public void notifyNoMoreSplits() { notifyNoMoreSplitsCalls++; }
        @Override public void close() { closeCalls++; }
    }

    static class CollectingOutput implements ReaderOutput<RawKafkaRecord> {
        final List<RawKafkaRecord> collected = new ArrayList<>();
        @Override public void collect(RawKafkaRecord record) { collected.add(record); }
        @Override public void collect(RawKafkaRecord record, long timestamp) { collected.add(record); }
        @Override public void emitWatermark(Watermark watermark) {}
        @Override public void markIdle() {}
        @Override public void markActive() {}
        @Override public SourceOutput<RawKafkaRecord> createOutputForSplit(String splitId) { return this; }
        @Override public void releaseOutputForSplit(String splitId) {}
    }

    @Test
    void afterDelegateEndKeepsReturningNothingAvailableUntilDrainMsElapsedThenEndOfInput() throws Exception {
        long[] now = {10_000L};
        FakeReader fake = new FakeReader(List.of(new RawKafkaRecord(), new RawKafkaRecord()));
        DrainSourceReader reader = new DrainSourceReader(fake, 1000L, () -> now[0]);
        reader.start();
        CollectingOutput out = new CollectingOutput();

        assertEquals(InputStatus.MORE_AVAILABLE, reader.pollNext(out));
        assertEquals(InputStatus.MORE_AVAILABLE, reader.pollNext(out));
        assertEquals(2, out.collected.size());
        assertFalse(reader.inputEnded());

        // delegate 首次 END_OF_INPUT → 不结束，进入 drain；deadline = now + 1000
        assertEquals(InputStatus.NOTHING_AVAILABLE, reader.pollNext(out));
        assertTrue(reader.inputEnded());
        assertEquals(11_000L, reader.drainDeadlineMs());

        now[0] = 10_999L;
        assertEquals(InputStatus.NOTHING_AVAILABLE, reader.pollNext(out), "still draining before deadline");
        now[0] = 11_000L;
        assertEquals(InputStatus.END_OF_INPUT, reader.pollNext(out), "deadline inclusive -> END");
        assertEquals(InputStatus.END_OF_INPUT, reader.pollNext(out));
        assertEquals(2, out.collected.size());
    }

    @Test
    void zeroDrainEndsImmediatelyLikePlainBoundedSource() throws Exception {
        FakeReader fake = new FakeReader(List.of());
        DrainSourceReader reader = new DrainSourceReader(fake, 0L, () -> 5L);
        assertEquals(InputStatus.END_OF_INPUT, reader.pollNext(new CollectingOutput()));
        assertFalse(reader.inputEnded(), "no drain phase entered for drainMs=0");
    }

    @Test
    void isAvailableDelegatesBeforeEndAndTicksDuringDrain() throws Exception {
        long[] now = {0L};
        FakeReader fake = new FakeReader(List.of());
        CompletableFuture<Void> pending = new CompletableFuture<>();
        fake.available = pending;
        DrainSourceReader reader = new DrainSourceReader(fake, 1000L, () -> now[0]);
        assertSame(pending, reader.isAvailable(), "before input end delegate availability is used verbatim");
        assertEquals(InputStatus.NOTHING_AVAILABLE, reader.pollNext(new CollectingOutput()));
        assertTrue(reader.inputEnded());
        CompletableFuture<Void> tick = reader.isAvailable();
        assertFalse(tick.isDone(), "drain availability should be a delayed tick");
        tick.get(2, TimeUnit.SECONDS);
        now[0] = 1000L;
        assertTrue(reader.isAvailable().isDone(), "after deadline availability completes immediately");
        assertEquals(InputStatus.END_OF_INPUT, reader.pollNext(new CollectingOutput()));
    }

    @Test
    void splitLifecycleAndSnapshotAreDelegatedToKafkaReader() throws Exception {
        FakeReader fake = new FakeReader(List.of());
        DrainSourceReader reader = new DrainSourceReader(fake, 10L, () -> 0L);
        reader.addSplits(List.of());
        reader.notifyNoMoreSplits();
        reader.snapshotState(7L);
        reader.close();
        assertEquals(1, fake.addSplitsCalls);
        assertEquals(1, fake.notifyNoMoreSplitsCalls);
        assertEquals(1, fake.snapshotCalls);
        assertEquals(1, fake.closeCalls);
    }

    @Test
    void replayDrainSourceDelegatesBoundednessTypeAndSerializerToKafkaSource() {
        KafkaSource<RawKafkaRecord> kafka = KafkaSource.<RawKafkaRecord>builder()
                .setBootstrapServers("localhost:9092")
                .setTopics("trade-events")
                .setGroupId("flink-b1-risk-review-replay")
                .setDeserializer(new KafkaRecordDeserialization())
                .setStartingOffsets(OffsetsInitializer.earliest())
                .setBounded(OffsetsInitializer.latest())
                .build();
        ReplayDrainSource wrapped = new ReplayDrainSource(kafka, 125000L);
        assertEquals(125000L, wrapped.getDrainMs());
        assertEquals(Boundedness.BOUNDED, wrapped.getBoundedness());
        assertEquals(kafka.getProducedType(), wrapped.getProducedType());
        assertNotNull(wrapped.getSplitSerializer());
        assertNotNull(wrapped.getEnumeratorCheckpointSerializer());
    }
}
