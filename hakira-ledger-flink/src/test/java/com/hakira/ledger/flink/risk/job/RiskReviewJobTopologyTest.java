package com.hakira.ledger.flink.risk.job;

import com.hakira.ledger.flink.job.KafkaOffsets;
import com.hakira.ledger.flink.model.RawKafkaRecord;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;
import com.hakira.ledger.flink.risk.source.ReplayDrainSource;
import com.hakira.ledger.flink.source.KafkaRecordDeserialization;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.apache.flink.connector.kafka.source.KafkaSource;
import org.apache.flink.connector.kafka.source.enumerator.initializer.OffsetsInitializer;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-03 B1: 作业拓扑构建（算子 uid/名称、函数可序列化、算子间类型提取）无 Flink 集群。 */
class RiskReviewJobTopologyTest {
    private RecordingJdbc.State db;

    @BeforeEach
    void setUp() { db = RecordingJdbc.install(); }

    @AfterEach
    void tearDown() { if (db != null) db.close(); }

    @Test
    void liveTopologyBuildsAndSerializesWithAllB1OperatorsAndUids() throws Exception {
        RiskReviewOptions opts = RiskReviewOptions.parse(new String[0]);
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        KafkaSource<RawKafkaRecord> source = KafkaSource.<RawKafkaRecord>builder()
                .setBootstrapServers("localhost:9092")
                .setTopics(KafkaOffsets.TOPICS)
                .setGroupId(opts.groupId)
                .setDeserializer(new KafkaRecordDeserialization())
                .setStartingOffsets(OffsetsInitializer.latest())
                .build();
        RiskRunLedger ledger = RiskTestSupport.ledger(db, "SJR-TOPOLOGY", "LIVE");
        RiskReviewJob.buildTopology(env, ledger, opts, source, false);
        String plan = env.getExecutionPlan();
        assertNotNull(plan);
        for (String token : new String[]{
                "b1-kafka-source", "b1-parse", "b1-watermarks", "b1-event-rules", "b1-voucher-gate",
                "b1-fill-grace", "b1-duplicate-fill-window", "b1-account-window", "b1-multi-reversal-window",
                "b1-high-risk-ops-window", "b1-alert-sink", "b1-eval-skip-sink"}) {
            assertTrue(plan.contains(token), "execution plan missing operator: " + token);
        }
    }

    @Test
    void replayTopologyAlsoBuilds() throws Exception {
        RiskReviewOptions opts = RiskReviewOptions.parse(new String[]{
                "--mode", "REPLAY", "--replayKey", "rk-topology",
                "--startOffsets", "{\"trade-events\":[{\"partition\":0,\"offset\":0}],\"audit-events\":[{\"partition\":0,\"offset\":0}]}",
                "--endOffsets", "{\"trade-events\":[{\"partition\":0,\"offset\":10}],\"audit-events\":[{\"partition\":0,\"offset\":10}]}"});
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        KafkaSource<RawKafkaRecord> source = KafkaSource.<RawKafkaRecord>builder()
                .setBootstrapServers("localhost:9092")
                .setTopics(KafkaOffsets.TOPICS)
                .setGroupId(opts.groupId)
                .setDeserializer(new KafkaRecordDeserialization())
                .setStartingOffsets(OffsetsInitializer.offsets(KafkaOffsets.parseOffsets(opts.startOffsets)))
                .setBounded(OffsetsInitializer.offsets(KafkaOffsets.parseOffsets(opts.endOffsets)))
                .build();
        RiskRunLedger ledger = RiskTestSupport.ledger(db, "SJR-TOPOLOGY-REPLAY", "REPLAY");
        RiskReviewJob.buildTopology(env, ledger, opts, new ReplayDrainSource(source, opts.replayDrainMs), true);
        String plan = env.getExecutionPlan();
        assertTrue(plan.contains("b1-alert-sink"));
        assertTrue(plan.contains("b1-voucher-gate"));
    }

    @Test
    void catalogValidationRejectsMismatchWithStartedLedger() {
        org.junit.jupiter.api.Assertions.assertThrows(
                com.hakira.ledger.flink.risk.rule.RuleCatalogMismatchException.class,
                () -> com.hakira.ledger.flink.risk.rule.RiskRuleCatalog.validateEnabledRules(java.util.List.of()));
    }
}