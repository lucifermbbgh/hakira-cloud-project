package com.hakira.ledger.flink.risk.source;

import com.hakira.ledger.flink.model.RawKafkaRecord;
import org.apache.flink.api.common.typeinfo.TypeInformation;
import org.apache.flink.api.connector.source.Boundedness;
import org.apache.flink.api.connector.source.Source;
import org.apache.flink.api.connector.source.SourceReader;
import org.apache.flink.api.connector.source.SourceReaderContext;
import org.apache.flink.api.connector.source.SplitEnumerator;
import org.apache.flink.api.connector.source.SplitEnumeratorContext;
import org.apache.flink.api.java.typeutils.ResultTypeQueryable;
import org.apache.flink.connector.kafka.source.KafkaSource;
import org.apache.flink.connector.kafka.source.enumerator.KafkaSourceEnumState;
import org.apache.flink.connector.kafka.source.split.KafkaPartitionSplit;
import org.apache.flink.core.io.SimpleVersionedSerializer;

/**
 * REPLAY 专用 Source 包装：枚举/切分/位点行为完全委托给 KafkaSource（bounded end offsets，独立 group，
 * 不提交位点），仅把 SourceReader 换成 DrainSourceReader —— bounded 输入结束后保持任务存活 drainMs。
 * LIVE 不使用本包装（LIVE 本来就持续运行）。
 */
public class ReplayDrainSource implements Source<RawKafkaRecord, KafkaPartitionSplit, KafkaSourceEnumState>,
        ResultTypeQueryable<RawKafkaRecord> {
    private static final long serialVersionUID = 1L;
    private final KafkaSource<RawKafkaRecord> delegate;
    private final long drainMs;

    public ReplayDrainSource(KafkaSource<RawKafkaRecord> delegate, long drainMs) {
        this.delegate = delegate;
        this.drainMs = Math.max(0L, drainMs);
    }

    public long getDrainMs() { return drainMs; }

    @Override
    public Boundedness getBoundedness() { return delegate.getBoundedness(); }

    @Override
    public SourceReader<RawKafkaRecord, KafkaPartitionSplit> createReader(SourceReaderContext readerContext) throws Exception {
        SourceReader<RawKafkaRecord, KafkaPartitionSplit> real = delegate.createReader(readerContext);
        return new DrainSourceReader(real, drainMs, System::currentTimeMillis);
    }

    @Override
    public SplitEnumerator<KafkaPartitionSplit, KafkaSourceEnumState> createEnumerator(
            SplitEnumeratorContext<KafkaPartitionSplit> enumContext) {
        return delegate.createEnumerator(enumContext);
    }

    @Override
    public SplitEnumerator<KafkaPartitionSplit, KafkaSourceEnumState> restoreEnumerator(
            SplitEnumeratorContext<KafkaPartitionSplit> enumContext, KafkaSourceEnumState checkpoint) throws Exception {
        return delegate.restoreEnumerator(enumContext, checkpoint);
    }

    @Override
    public SimpleVersionedSerializer<KafkaPartitionSplit> getSplitSerializer() {
        return delegate.getSplitSerializer();
    }

    @Override
    public SimpleVersionedSerializer<KafkaSourceEnumState> getEnumeratorCheckpointSerializer() {
        return delegate.getEnumeratorCheckpointSerializer();
    }

    @Override
    public TypeInformation<RawKafkaRecord> getProducedType() {
        return delegate.getProducedType();
    }
}
