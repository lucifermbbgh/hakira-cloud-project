package com.hakira.ledger.flink.market.job;

import com.hakira.ledger.flink.contract.EventEnvelopeNormalizer;
import com.hakira.ledger.flink.job.KafkaOffsets;
import com.hakira.ledger.flink.market.function.AnnouncementLinkFunction;
import com.hakira.ledger.flink.market.function.MarketIngestFunction;
import com.hakira.ledger.flink.market.function.MarketNoopSink;
import com.hakira.ledger.flink.market.function.QuoteEvaluateFunction;
import com.hakira.ledger.flink.market.metrics.MarketMetrics;
import com.hakira.ledger.flink.market.rule.MarketRuleCatalog;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.model.RawKafkaRecord;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.rule.RuleCatalogMismatchException;
import com.hakira.ledger.flink.risk.sink.AlertJdbcSink;
import com.hakira.ledger.flink.risk.util.RiskJdbc;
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

import java.sql.Connection;
import java.util.List;
import java.util.Map;

/**
 * PHASE3-04 B2 Flink 作业 STREAM_MARKET_REVIEW（Flink job name: b2-stream-market-review）。
 * Kafka(market-quote, announcement-events) → MarketIngestFunction(canonical/DLQ) →
 * QuoteEvaluateFunction(B2 6 规则 + skip) → AlertJdbcSink（B1 复用，RuleLookup=MarketRuleCatalog::get）；
 * AnnouncementLinkFunction(公告/修订/link/review_status)。
 * LIVE：flink run -d，只写 RUNNING，终态由 market-reconcile-runs 回写；REPLAY：attached，main 写终态。
 */
public class MarketReviewJob {
    private static final Logger LOG = LoggerFactory.getLogger(MarketReviewJob.class);
    public static final String JOB_CODE = "STREAM_MARKET_REVIEW";

    public static void main(String[] args) throws Exception {
        MarketReviewOptions opts = MarketReviewOptions.parse(args);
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

        RiskRunLedger ledger = RiskRunLedger.newRun(JOB_CODE, replay ? "REPLAY" : "LIVE", opts.logicalRunKey(),
                opts.jobVersion, opts.triggeredBy, null);
        LOG.info("B2 market review start runId={} mode={} group={} jobName={} ruleCatalogVersion={} startPolicy={}",
                ledger.getRunId(), opts.mode, opts.groupId, opts.name, MarketRuleCatalog.CATALOG_VERSION, opts.startPolicy);

        try {
            validateRuleCatalog(ledger);

            boolean freshStart = false;
            if (!replay) {
                try {
                    MarketKafkaProbe.LiveStart lo = MarketKafkaProbe.probeLive(bootstrap, opts.groupId, opts.startPolicy);
                    committedJson = lo.committedJson;
                    inputFromJson = lo.startJson;
                    freshStart = lo.freshStart;
                } catch (Exception e) {
                    LOG.warn("B2 probeLive failed, ledger offsets stay null (source still uses committedOffsets({})): {}",
                            opts.offsetResetStrategy(), e.getMessage());
                }
                ledger.mergeMetrics("{\"startPolicy\":\"" + opts.startPolicy + "\",\"freshStart\":" + freshStart
                        + ",\"ruleCatalogVersion\":\"" + MarketRuleCatalog.CATALOG_VERSION + "\"}");
            } else {
                ledger.mergeMetrics("{\"ruleCatalogVersion\":\"" + MarketRuleCatalog.CATALOG_VERSION
                        + "\",\"replayKey\":\"" + opts.replayKey + "\"}");
            }

            StreamExecutionEnvironment env = buildEnv(opts);
            KafkaSource<RawKafkaRecord> source = buildSource(opts, bootstrap, replay, startMap, endMap);
            buildTopology(env, ledger, opts, source);

            JobClient client = env.executeAsync(opts.name);
            ledger.markRunning(client.getJobID().toHexString(), inputFromJson, inputToJson, committedJson);
            LOG.info("B2 market review submitted runId={} flinkJobId={} mode={}",
                    ledger.getRunId(), client.getJobID().toHexString(), opts.mode);
            if (replay) {
                client.getJobExecutionResult().get();
                ledger.finishSuccess();
                LOG.info("B2 REPLAY finished SUCCESS runId={}", ledger.getRunId());
            }
        } catch (Throwable t) {
            try {
                if (isCancellation(t)) ledger.finishCancelled(shortMsg(t));
                else ledger.finishFailed("FLINK_JOB_FAILED", shortMsg(t));
            } catch (Exception ledgerEx) {
                LOG.error("failed to write terminal ledger state for runId={}: {}", ledger.getRunId(), ledgerEx.getMessage());
            }
            if (t instanceof Error) throw (Error) t;
            if (t instanceof Exception) throw (Exception) t;
            throw new RuntimeException(t);
        }
    }

    static void validateRuleCatalog(RiskRunLedger ledger) throws Exception {
        try (Connection c = RiskJdbc.connect(ledger.getJdbcUrl(), ledger.getJdbcUser(), ledger.getJdbcPassword())) {
            List<AlertRuleSpec> rows = MarketRuleCatalogLoader.loadEnabled(c);
            try {
                MarketRuleCatalog.validateEnabledRules(rows);
            } catch (RuleCatalogMismatchException e) {
                ledger.finishFailed("RULE_CATALOG_MISMATCH", e.getMessage());
                throw e;
            }
        }
        LOG.info("B2 alert_rule (MARKET_QUOTE) validated against MarketRuleCatalog {}", MarketRuleCatalog.CATALOG_VERSION);
    }

    private static StreamExecutionEnvironment buildEnv(MarketReviewOptions opts) {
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
        return env;
    }

    private static KafkaSource<RawKafkaRecord> buildSource(MarketReviewOptions opts, String bootstrap, boolean replay,
                                                             Map<TopicPartition, Long> startMap, Map<TopicPartition, Long> endMap) {
        KafkaSourceBuilder<RawKafkaRecord> builder = KafkaSource.<RawKafkaRecord>builder()
                .setBootstrapServers(bootstrap)
                .setTopics(MarketTopics.TOPICS)
                .setGroupId(opts.groupId)
                .setDeserializer(new KafkaRecordDeserialization())
                .setProperty("commit.offsets.on.checkpoint", replay ? "false" : "true");
        if (replay) {
            builder.setStartingOffsets(OffsetsInitializer.offsets(startMap));
            builder.setBounded(OffsetsInitializer.offsets(endMap));
        } else {
            OffsetResetStrategy reset = "EARLIEST".equals(opts.offsetResetStrategy())
                    ? OffsetResetStrategy.EARLIEST : OffsetResetStrategy.LATEST;
            builder.setStartingOffsets(OffsetsInitializer.committedOffsets(reset));
        }
        return builder.build();
    }

    static void buildTopology(StreamExecutionEnvironment env, RiskRunLedger ledger, MarketReviewOptions opts,
                              KafkaSource<RawKafkaRecord> source) {
        MarketMetrics ingestMetrics = new MarketMetrics();
        MarketMetrics quoteMetrics = new MarketMetrics();
        MarketMetrics announcementMetrics = new MarketMetrics();
        RiskMetrics sinkMetrics = new RiskMetrics();

        EventEnvelopeNormalizer normalizer = new EventEnvelopeNormalizer(opts.maxPayloadBytes, opts.maxFutureSkewMs);
        SingleOutputStreamOperator<NormalizedEvent> ingested = env
                .fromSource(source, WatermarkStrategy.noWatermarks(), "b2-kafka-source")
                .uid("b2-kafka-source")
                .process(new MarketIngestFunction(ledger, normalizer, ingestMetrics))
                .name("b2-ingest")
                .uid("b2-ingest");

        SingleOutputStreamOperator<AlertHit> quoteHits = ingested
                .filter(e -> MarketTopics.QUOTE.equals(e.eventType))
                .process(new QuoteEvaluateFunction(ledger, quoteMetrics))
                .name("b2-quote-evaluate")
                .uid("b2-quote-evaluate");

        DataStream<NormalizedEvent> announcementOut = ingested
                .filter(e -> MarketTopics.ANNOUNCEMENT.equals(e.eventType))
                .process(new AnnouncementLinkFunction(ledger, announcementMetrics))
                .name("b2-announcement-link")
                .uid("b2-announcement-link");
        announcementOut.addSink(new MarketNoopSink<>())
                .name("b2-announcement-discard").uid("b2-announcement-discard").setParallelism(1);

        quoteHits.addSink(new AlertJdbcSink(ledger, sinkMetrics, MarketRuleCatalog::get))
                .name("b2-alert-sink").uid("b2-alert-sink").setParallelism(1);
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
