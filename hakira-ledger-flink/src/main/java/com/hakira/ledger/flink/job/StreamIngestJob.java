package com.hakira.ledger.flink.job;

import com.hakira.ledger.flink.contract.EventEnvelopeNormalizer;
import com.hakira.ledger.flink.function.LateMarkFunction;
import com.hakira.ledger.flink.function.ParseValidateFunction;
import com.hakira.ledger.flink.ledger.StreamRunLedger;
import com.hakira.ledger.flink.model.DlqRecord;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.model.RawKafkaRecord;
import com.hakira.ledger.flink.sink.StreamDlqJdbcSink;
import com.hakira.ledger.flink.sink.StreamEventJdbcSink;
import com.hakira.ledger.flink.source.KafkaRecordDeserialization;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.restartstrategy.RestartStrategies;
import org.apache.flink.api.common.time.Time;
import org.apache.flink.connector.kafka.source.KafkaSource;
import org.apache.flink.connector.kafka.source.KafkaSourceBuilder;
import org.apache.flink.connector.kafka.source.enumerator.initializer.OffsetsInitializer;
import org.apache.flink.core.execution.JobClient;
import org.apache.flink.streaming.api.CheckpointingMode;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.CheckpointConfig;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.kafka.clients.consumer.OffsetResetStrategy;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Map;

/**
 * PHASE3-02 B0 Flink 作业 STREAM_INGEST_NORMALIZE：
 * Kafka(trade-events/audit-events) → 契约校验/规范化 → watermark/迟到 → 幂等 MySQL sink / DLQ / stream_job_run。
 * LIVE 用 flink run -d（main 返回不代表成功，终态由 reconcile-runs 读 Flink REST 回写）；
 * REPLAY 用前台 attached 运行并由 main 写 SUCCESS/FAILED/CANCELLED。
 */
public class StreamIngestJob {
    private static final Logger LOG = LoggerFactory.getLogger(StreamIngestJob.class);

    public static void main(String[] args) throws Exception {
        StreamIngestOptions opts = StreamIngestOptions.parse(args);
        boolean replay = opts.isReplay();
        String bootstrap = envOr("KAFKA_BOOTSTRAP_SERVERS", "kafka:9092");

        Map<TopicPartition, Long> startMap = null;
        Map<TopicPartition, Long> endMap = null;
        String inputFromJson = null;
        String inputToJson = null;
        String committedJson = null;
        if (replay) {
            startMap = KafkaOffsets.parseOffsets(opts.startOffsets);
            endMap = KafkaOffsets.parseOffsets(opts.endOffsets);
            inputFromJson = KafkaOffsets.toOffsetJson(startMap);
            inputToJson = KafkaOffsets.toOffsetJson(endMap);
        }

        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(opts.parallelism);
        env.enableCheckpointing(opts.checkpointIntervalMs, CheckpointingMode.EXACTLY_ONCE);
        CheckpointConfig cc = env.getCheckpointConfig();
        cc.setMinPauseBetweenCheckpoints(10000L);
        cc.setCheckpointTimeout(120000L);
        cc.setMaxConcurrentCheckpoints(1);
        cc.setExternalizedCheckpointCleanup(CheckpointConfig.ExternalizedCheckpointCleanup.RETAIN_ON_CANCELLATION);
        cc.setCheckpointStorage(envOr("CHECKPOINT_DIR", "file:///flink/checkpoint"));
        env.setRestartStrategy(RestartStrategies.fixedDelayRestart(3, Time.seconds(10)));

        String logicalRunKey = replay
                ? "STREAM_INGEST_NORMALIZE:REPLAY:" + opts.replayKey
                : "STREAM_INGEST_NORMALIZE:LIVE";
        StreamRunLedger ledger = StreamRunLedger.newRun(replay ? "REPLAY" : "LIVE", logicalRunKey,
                opts.jobVersion, opts.triggeredBy, null);
        LOG.info("B0 stream ingest start runId={} mode={} group={} jobName={}",
                ledger.getRunId(), opts.mode, opts.groupId, opts.name);

        if (!replay) {
            try {
                KafkaOffsets.LiveOffsets lo = KafkaOffsets.probeLive(bootstrap, opts.groupId);
                committedJson = lo.committedJson;
                inputFromJson = lo.startJson;
            } catch (Exception e) {
                LOG.warn("probeLive failed, ledger offsets stay null (source still uses committedOffsets(EARLIEST)): {}", e.getMessage());
            }
        }

        KafkaSourceBuilder<RawKafkaRecord> builder = KafkaSource.<RawKafkaRecord>builder()
                .setBootstrapServers(bootstrap)
                .setTopics(KafkaOffsets.TOPICS)
                .setGroupId(opts.groupId)
                .setDeserializer(new KafkaRecordDeserialization())
                .setProperty("commit.offsets.on.checkpoint", replay ? "false" : "true");
        if (replay) {
            builder.setStartingOffsets(OffsetsInitializer.offsets(startMap));
            builder.setBounded(OffsetsInitializer.offsets(endMap));
        } else {
            builder.setStartingOffsets(OffsetsInitializer.committedOffsets(OffsetResetStrategy.EARLIEST));
        }
        KafkaSource<RawKafkaRecord> source = builder.build();

        EventEnvelopeNormalizer normalizer = new EventEnvelopeNormalizer(opts.maxPayloadBytes, opts.maxFutureSkewMs);
        SingleOutputStreamOperator<NormalizedEvent> parsed = env
                .fromSource(source, WatermarkStrategy.noWatermarks(), "kafka-b0-source")
                .process(new ParseValidateFunction(ledger, normalizer))
                .name("parse-validate");
        DataStream<DlqRecord> dlqStream = parsed.getSideOutput(ParseValidateFunction.DLQ_TAG);
        DataStream<NormalizedEvent> timed = parsed.assignTimestampsAndWatermarks(
                WatermarkStrategy.<NormalizedEvent>forBoundedOutOfOrderness(Duration.ofMillis(opts.watermarkOutOfOrderMs))
                        .withTimestampAssigner((e, ts) -> e.occurredAtEpochMs)
                        .withIdleness(Duration.ofMillis(opts.idleMs)));
        DataStream<NormalizedEvent> marked = timed.process(new LateMarkFunction(ledger)).name("late-mark");
        marked.addSink(new StreamEventJdbcSink(ledger)).name("stream-event-sink");
        dlqStream.addSink(new StreamDlqJdbcSink(ledger)).name("stream-dlq-sink");

        try {
            JobClient client = env.executeAsync(opts.name);
            ledger.markRunning(client.getJobID().toHexString(), inputFromJson, inputToJson, committedJson);
            LOG.info("B0 stream ingest submitted runId={} flinkJobId={} mode={}",
                    ledger.getRunId(), client.getJobID().toHexString(), opts.mode);
            if (replay) {
                client.getJobExecutionResult().get();
                ledger.finishSuccess();
                LOG.info("B0 REPLAY finished SUCCESS runId={}", ledger.getRunId());
            }
        } catch (Throwable t) {
            try {
                if (isCancellation(t)) {
                    ledger.finishCancelled(shortMsg(t));
                } else {
                    ledger.finishFailed("FLINK_JOB_FAILED", shortMsg(t));
                }
            } catch (Exception ledgerEx) {
                LOG.error("failed to write terminal ledger state for runId={}: {}", ledger.getRunId(), ledgerEx.getMessage());
            }
            if (t instanceof Error) throw (Error) t;
            if (t instanceof Exception) throw (Exception) t;
            throw new RuntimeException(t);
        }
    }

    static boolean isCancellation(Throwable t) {
        Throwable cur = t;
        int depth = 0;
        while (cur != null && depth++ < 10) {
            if (cur instanceof InterruptedException) return true;
            String name = cur.getClass().getSimpleName();
            if (name.contains("Cancellation") || name.equals("JobCancellationException")) return true;
            String msg = cur.getMessage();
            if (msg != null && msg.toLowerCase().contains("cancel")) return true;
            cur = cur.getCause();
        }
        return false;
    }

    static String shortMsg(Throwable t) {
        Throwable cur = t;
        int depth = 0;
        while (cur.getCause() != null && cur.getCause() != cur && depth++ < 8) cur = cur.getCause();
        String s = cur.getClass().getName() + ": " + cur.getMessage();
        return s.length() > 900 ? s.substring(0, 900) : s;
    }

    private static String envOr(String key, String def) {
        String v = System.getenv(key);
        return v == null || v.isBlank() ? def : v;
    }
}
