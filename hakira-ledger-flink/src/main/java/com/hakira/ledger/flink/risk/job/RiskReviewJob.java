package com.hakira.ledger.flink.risk.job;

import com.hakira.ledger.flink.contract.EventEnvelopeNormalizer;
import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.job.KafkaOffsets;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.model.RawKafkaRecord;
import com.hakira.ledger.flink.risk.function.AccountWindowFunction;
import com.hakira.ledger.flink.risk.function.CommitVisibilityGateFunction;
import com.hakira.ledger.flink.risk.function.DuplicateFillWindowFunction;
import com.hakira.ledger.flink.risk.function.EventRuleFunction;
import com.hakira.ledger.flink.risk.function.FillGraceFunction;
import com.hakira.ledger.flink.risk.function.HighRiskOpsWindowFunction;
import com.hakira.ledger.flink.risk.function.MultiReversalWindowFunction;
import com.hakira.ledger.flink.risk.function.RiskLateMarkFunction;
import com.hakira.ledger.flink.risk.function.RiskParseFunction;
import com.hakira.ledger.flink.risk.function.RiskTags;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.model.EvalSkip;
import com.hakira.ledger.flink.risk.rule.EventFields;
import com.hakira.ledger.flink.risk.rule.RiskRuleCatalog;
import com.hakira.ledger.flink.risk.rule.RuleCatalogMismatchException;
import com.hakira.ledger.flink.risk.sink.AlertJdbcSink;
import com.hakira.ledger.flink.risk.sink.EvalSkipJdbcSink;
import com.hakira.ledger.flink.risk.source.ReplayDrainSource;
import com.hakira.ledger.flink.risk.util.RiskJson;
import com.hakira.ledger.flink.risk.watermark.RiskWatermarkStrategy;
import com.hakira.ledger.flink.source.KafkaRecordDeserialization;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.restartstrategy.RestartStrategies;
import org.apache.flink.api.common.time.Time;
import org.apache.flink.api.connector.source.Source;
import org.apache.flink.connector.kafka.source.KafkaSource;
import org.apache.flink.connector.kafka.source.KafkaSourceBuilder;
import org.apache.flink.connector.kafka.source.enumerator.initializer.OffsetsInitializer;
import org.apache.flink.core.execution.JobClient;
import org.apache.flink.streaming.api.CheckpointingMode;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.datastream.KeyedStream;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.CheckpointConfig;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.kafka.clients.consumer.OffsetResetStrategy;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;

/**
 * PHASE3-03 B1 实时账簿风控作业 STREAM_RISK_REVIEW（Flink job name: b1-stream-risk-review）。
 * LIVE：flink run -d；main 只建账本 PENDING→RUNNING，终态由 realtime-ops.sh risk-reconcile-runs 读 Flink REST 回写。
 * REPLAY：前台 attached 有界（startOffsets..endOffsets exclusive，独立 group、不提交位点）；main 写 SUCCESS/FAILED/CANCELLED。
 */
public class RiskReviewJob {
    private static final Logger LOG = LoggerFactory.getLogger(RiskReviewJob.class);

    public static void main(String[] args) throws Exception {
        RiskReviewOptions opts = RiskReviewOptions.parse(args);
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

        RiskRunLedger ledger = RiskRunLedger.newRun(replay ? "REPLAY" : "LIVE", opts.logicalRunKey(),
                opts.jobVersion, opts.triggeredBy, null);
        LOG.info("B1 risk review start runId={} mode={} group={} jobName={} ruleCatalogVersion={} startPolicy={}",
                ledger.getRunId(), opts.mode, opts.groupId, opts.name, RiskRuleCatalog.CATALOG_VERSION, opts.startPolicy);

        try {
            validateRuleCatalog(ledger);

            boolean freshStart = false;
            if (!replay) {
                try {
                    RiskKafkaProbe.LiveStart lo = RiskKafkaProbe.probeLive(bootstrap, opts.groupId, opts.startPolicy);
                    committedJson = lo.committedJson;
                    inputFromJson = lo.startJson;
                    freshStart = lo.freshStart;
                } catch (Exception e) {
                    LOG.warn("B1 probeLive failed, ledger offsets stay null (source still uses committedOffsets({})): {}",
                            opts.offsetResetStrategy(), e.getMessage());
                }
                ledger.mergeMetrics("{\"startPolicy\":\"" + opts.startPolicy + "\",\"freshStart\":" + freshStart
                        + ",\"ruleCatalogVersion\":\"" + RiskRuleCatalog.CATALOG_VERSION + "\"}");
            } else {
                ledger.mergeMetrics("{\"ruleCatalogVersion\":\"" + RiskRuleCatalog.CATALOG_VERSION
                        + "\",\"replayKey\":\"" + opts.replayKey + "\",\"replayDrainMs\":" + opts.replayDrainMs + "}");
            }

            StreamExecutionEnvironment env = buildEnv(opts);
            KafkaSource<RawKafkaRecord> kafkaSource = buildSource(opts, bootstrap, replay, startMap, endMap);
            Source<RawKafkaRecord, ?, ?> source = replay
                    ? new ReplayDrainSource(kafkaSource, opts.replayDrainMs) : kafkaSource;
            buildTopology(env, ledger, opts, source, replay);

            JobClient client = env.executeAsync(opts.name);
            ledger.markRunning(client.getJobID().toHexString(), inputFromJson, inputToJson, committedJson);
            LOG.info("B1 risk review submitted runId={} flinkJobId={} mode={}",
                    ledger.getRunId(), client.getJobID().toHexString(), opts.mode);
            if (replay) {
                client.getJobExecutionResult().get();
                ledger.finishSuccess();
                LOG.info("B1 REPLAY finished SUCCESS runId={}", ledger.getRunId());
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
        try (Connection c = com.hakira.ledger.flink.risk.util.RiskJdbc.connect(ledger.getJdbcUrl(), ledger.getJdbcUser(), ledger.getJdbcPassword())) {
            List<AlertRuleSpec> rows = RuleCatalogLoader.loadEnabled(c);
            try {
                RiskRuleCatalog.validateEnabledRules(rows);
            } catch (RuleCatalogMismatchException e) {
                ledger.finishFailed("RULE_CATALOG_MISMATCH", e.getMessage());
                throw e;
            }
        }
        LOG.info("B1 alert_rule catalog validated against RiskRuleCatalog {}", RiskRuleCatalog.CATALOG_VERSION);
    }

    private static StreamExecutionEnvironment buildEnv(RiskReviewOptions opts) {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(opts.parallelism);
        env.getConfig().setAutoWatermarkInterval(opts.watermarkEmitIntervalMs);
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

    private static KafkaSource<RawKafkaRecord> buildSource(RiskReviewOptions opts, String bootstrap, boolean replay,
                                                             Map<TopicPartition, Long> startMap, Map<TopicPartition, Long> endMap) {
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
            OffsetResetStrategy reset = "EARLIEST".equals(opts.offsetResetStrategy())
                    ? OffsetResetStrategy.EARLIEST : OffsetResetStrategy.LATEST;
            builder.setStartingOffsets(OffsetsInitializer.committedOffsets(reset));
        }
        return builder.build();
    }

    static void buildTopology(StreamExecutionEnvironment env, RiskRunLedger ledger, RiskReviewOptions opts,
                              Source<RawKafkaRecord, ?, ?> source, boolean replay) {
        RiskMetrics parseMetrics = new RiskMetrics();
        RiskMetrics wmMetrics = new RiskMetrics();
        RiskMetrics lateMetrics = new RiskMetrics();
        RiskMetrics eventMetrics = new RiskMetrics();
        RiskMetrics gateMetrics = new RiskMetrics();
        RiskMetrics graceMetrics = new RiskMetrics();
        RiskMetrics accountMetrics = new RiskMetrics();
        RiskMetrics dupMetrics = new RiskMetrics();
        RiskMetrics multiMetrics = new RiskMetrics();
        RiskMetrics opsMetrics = new RiskMetrics();
        RiskMetrics sinkMetrics = new RiskMetrics();
        RiskMetrics skipMetrics = new RiskMetrics();

        EventEnvelopeNormalizer normalizer = new EventEnvelopeNormalizer(opts.maxPayloadBytes, opts.maxFutureSkewMs);
        SingleOutputStreamOperator<NormalizedEvent> parsed = env
                .fromSource(source, WatermarkStrategy.noWatermarks(), "b1-kafka-source")
                .uid("b1-kafka-source")
                .process(new RiskParseFunction(ledger, normalizer, parseMetrics))
                .name("b1-parse")
                .uid("b1-parse");

        DataStream<NormalizedEvent> timed = parsed.assignTimestampsAndWatermarks(
                RiskWatermarkStrategy.create(opts.watermarkOutOfOrderMs, !replay, wmMetrics, ledger));
        DataStream<NormalizedEvent> marked = timed
                .process(new RiskLateMarkFunction(ledger, lateMetrics))
                .name("b1-watermarks")
                .uid("b1-watermarks");

        // 逐事件规则（STREAM-001/002, BIG_AMOUNT, NEGATIVE_CASH, ORDER_FILL_CHAIN_INVALID）+ 字段校验
        SingleOutputStreamOperator<AlertHit> eventHits = marked
                .process(new EventRuleFunction(ledger, eventMetrics))
                .name("b1-event-rules")
                .uid("b1-event-rules");
        DataStream<EvalSkip> eventSkips = eventHits.getSideOutput(RiskTags.SKIP_TAG);

        DataStream<NormalizedEvent> orderFilled = marked.filter(e -> "ORDER_FILLED".equals(e.eventType));
        DataStream<NormalizedEvent> auditEvents = marked.filter(e -> e.eventType != null && e.eventType.startsWith("AUDIT."));

        // AUDIT.TRADE_BOOKED → CommitVisibilityGate → VOUCHER_BOOKING_MISMATCH (keyed by entryId)
        DataStream<NormalizedEvent> tradeBooked = auditEvents.filter(e -> {
            if (!"AUDIT.TRADE_BOOKED".equals(e.eventType)) return false;
            Map<String, Object> d = RiskJson.parseData(e.dataJson);
            return EventFields.text(d, "entityId") != null;
        });
        KeyedStream<NormalizedEvent, String> gateKeyed = tradeBooked.keyBy(e -> {
            Map<String, Object> d = RiskJson.parseData(e.dataJson);
            return EventFields.text(d, "entityId");
        });
        SingleOutputStreamOperator<AlertHit> gateHits = gateKeyed
                .process(new CommitVisibilityGateFunction(ledger, gateMetrics))
                .name("b1-voucher-gate")
                .uid("b1-voucher-gate");
        DataStream<EvalSkip> gateSkips = gateHits.getSideOutput(RiskTags.SKIP_TAG);

        // ORDER_FILLED keyed by fillId: FillGraceFunction + DuplicateFillWindowFunction
        KeyedStream<NormalizedEvent, String> fillKeyed = orderFilled
                .filter(e -> {
                    Map<String, Object> d = RiskJson.parseData(e.dataJson);
                    return EventFields.text(d, "fillId") != null;
                })
                .keyBy(e -> {
                    Map<String, Object> d = RiskJson.parseData(e.dataJson);
                    return EventFields.text(d, "fillId");
                });
        SingleOutputStreamOperator<AlertHit> graceHits = fillKeyed
                .process(new FillGraceFunction(ledger, graceMetrics))
                .name("b1-fill-grace")
                .uid("b1-fill-grace");
        DataStream<EvalSkip> graceSkips = graceHits.getSideOutput(RiskTags.SKIP_TAG);
        SingleOutputStreamOperator<AlertHit> dupHits = fillKeyed
                .process(new DuplicateFillWindowFunction(ledger, dupMetrics))
                .name("b1-duplicate-fill-window")
                .uid("b1-duplicate-fill-window");
        DataStream<EvalSkip> dupSkips = dupHits.getSideOutput(RiskTags.SKIP_TAG);

        // ORDER_FILLED keyed by accountId: TRADE_BURST_1M + ACCOUNT_DAILY_AMOUNT
        KeyedStream<NormalizedEvent, String> accountKeyed = orderFilled
                .filter(e -> {
                    Map<String, Object> d = RiskJson.parseData(e.dataJson);
                    return EventFields.text(d, "accountId") != null;
                })
                .keyBy(e -> {
                    Map<String, Object> d = RiskJson.parseData(e.dataJson);
                    return EventFields.text(d, "accountId");
                });
        SingleOutputStreamOperator<AlertHit> accountHits = accountKeyed
                .process(new AccountWindowFunction(ledger, accountMetrics))
                .name("b1-account-window")
                .uid("b1-account-window");
        DataStream<EvalSkip> accountSkips = accountHits.getSideOutput(RiskTags.SKIP_TAG);

        // AUDIT.REVERSE_ENTRY keyed by entryId(entityId): MULTI_REVERSAL_5M
        DataStream<NormalizedEvent> reversals = auditEvents.filter(e -> {
            Map<String, Object> d = RiskJson.parseData(e.dataJson);
            return "REVERSE_ENTRY".equals(EventFields.auditOperation(e, d)) && EventFields.text(d, "entityId") != null;
        });
        KeyedStream<NormalizedEvent, String> reversalKeyed = reversals.keyBy(e -> {
            Map<String, Object> d = RiskJson.parseData(e.dataJson);
            return EventFields.text(d, "entityId");
        });
        SingleOutputStreamOperator<AlertHit> multiHits = reversalKeyed
                .process(new MultiReversalWindowFunction(ledger, multiMetrics))
                .name("b1-multi-reversal-window")
                .uid("b1-multi-reversal-window");
        DataStream<EvalSkip> multiSkips = multiHits.getSideOutput(RiskTags.SKIP_TAG);

        // 高危 AUDIT.* keyed by operator: HIGH_RISK_OPS_5M
        DataStream<NormalizedEvent> highRiskOps = auditEvents.filter(e -> {
            Map<String, Object> d = RiskJson.parseData(e.dataJson);
            return RiskRuleCatalog.isHighRiskOperation(EventFields.auditOperation(e, d));
        });
        KeyedStream<NormalizedEvent, String> opsKeyed = highRiskOps.keyBy(e -> {
            Map<String, Object> d = RiskJson.parseData(e.dataJson);
            return EventFields.operator(d);
        });
        SingleOutputStreamOperator<AlertHit> opsHits = opsKeyed
                .process(new HighRiskOpsWindowFunction(ledger, opsMetrics))
                .name("b1-high-risk-ops-window")
                .uid("b1-high-risk-ops-window");
        DataStream<EvalSkip> opsSkips = opsHits.getSideOutput(RiskTags.SKIP_TAG);

        DataStream<AlertHit> allHits = eventHits.union(gateHits, graceHits, accountHits, dupHits, multiHits, opsHits);
        allHits.addSink(new AlertJdbcSink(ledger, sinkMetrics))
                .name("b1-alert-sink").uid("b1-alert-sink").setParallelism(1);

        DataStream<EvalSkip> allSkips = eventSkips.union(gateSkips, graceSkips, accountSkips, dupSkips, multiSkips, opsSkips);
        allSkips.addSink(new EvalSkipJdbcSink(ledger, skipMetrics))
                .name("b1-eval-skip-sink").uid("b1-eval-skip-sink").setParallelism(1);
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