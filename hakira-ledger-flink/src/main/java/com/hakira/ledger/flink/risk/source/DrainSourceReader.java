package com.hakira.ledger.flink.risk.source;

import com.hakira.ledger.flink.model.RawKafkaRecord;
import org.apache.flink.api.connector.source.ReaderOutput;
import org.apache.flink.api.connector.source.SourceEvent;
import org.apache.flink.api.connector.source.SourceReader;
import org.apache.flink.connector.kafka.source.split.KafkaPartitionSplit;
import org.apache.flink.core.io.InputStatus;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * PHASE3-03 B1 REPLAY drain：包装 KafkaSourceReader，delegate 返回 END_OF_INPUT 后不立即结束，
 * 而是返回 NOTHING_AVAILABLE 并保持任务存活 drainMs（默认 ≥ 120s grace + gate 20s 重试窗口），
 * 让 FillGraceFunction 的 processing-time timer 与 CommitVisibilityGateFunction 的 grace/重试到期；
 * 到期后下一次 pollNext 才返回 END_OF_INPUT 结束 REPLAY 作业。
 */
public class DrainSourceReader implements SourceReader<RawKafkaRecord, KafkaPartitionSplit> {
    public static final long POLL_TICK_MS = 100L;

    private final SourceReader<RawKafkaRecord, KafkaPartitionSplit> delegate;
    private final long drainMs;
    private final LongSupplier clock;
    private boolean inputEnded = false;
    private long drainDeadlineMs = -1L;

    public DrainSourceReader(SourceReader<RawKafkaRecord, KafkaPartitionSplit> delegate, long drainMs, LongSupplier clock) {
        this.delegate = delegate;
        this.drainMs = Math.max(0L, drainMs);
        this.clock = clock;
    }

    public boolean inputEnded() { return inputEnded; }

    public long drainDeadlineMs() { return drainDeadlineMs; }

    @Override
    public void start() { delegate.start(); }

    @Override
    public InputStatus pollNext(ReaderOutput<RawKafkaRecord> output) throws Exception {
        if (inputEnded) {
            return clock.getAsLong() < drainDeadlineMs ? InputStatus.NOTHING_AVAILABLE : InputStatus.END_OF_INPUT;
        }
        InputStatus status = delegate.pollNext(output);
        if (status == InputStatus.END_OF_INPUT) {
            if (drainMs <= 0L) return InputStatus.END_OF_INPUT;
            inputEnded = true;
            drainDeadlineMs = clock.getAsLong() + drainMs;
            return InputStatus.NOTHING_AVAILABLE;
        }
        return status;
    }

    @Override
    public List<KafkaPartitionSplit> snapshotState(long checkpointId) {
        return delegate.snapshotState(checkpointId);
    }

    @Override
    public CompletableFuture<Void> isAvailable() {
        if (!inputEnded) return delegate.isAvailable();
        long remaining = drainDeadlineMs - clock.getAsLong();
        if (remaining <= 0L) return CompletableFuture.completedFuture(null);
        CompletableFuture<Void> future = new CompletableFuture<>();
        CompletableFuture.delayedExecutor(Math.min(POLL_TICK_MS, Math.max(1L, remaining)), TimeUnit.MILLISECONDS)
                .execute(() -> future.complete(null));
        return future;
    }

    @Override
    public void addSplits(List<KafkaPartitionSplit> splits) { delegate.addSplits(splits); }

    @Override
    public void notifyNoMoreSplits() { delegate.notifyNoMoreSplits(); }

    @Override
    public void handleSourceEvents(SourceEvent sourceEvent) { delegate.handleSourceEvents(sourceEvent); }

    @Override
    public void notifyCheckpointComplete(long checkpointId) throws Exception {
        delegate.notifyCheckpointComplete(checkpointId);
    }

    @Override
    public void pauseOrResumeSplits(Collection<String> splitsToPause, Collection<String> splitsToResume) {
        delegate.pauseOrResumeSplits(splitsToPause, splitsToResume);
    }

    @Override
    public void close() throws Exception { delegate.close(); }
}
