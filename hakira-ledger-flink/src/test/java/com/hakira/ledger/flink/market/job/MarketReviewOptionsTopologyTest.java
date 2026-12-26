package com.hakira.ledger.flink.market.job;

import com.hakira.ledger.flink.model.RawKafkaRecord;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;
import com.hakira.ledger.flink.source.KafkaRecordDeserialization;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.apache.flink.connector.kafka.source.KafkaSource;
import org.apache.flink.connector.kafka.source.enumerator.initializer.OffsetsInitializer;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** B2 MarketReviewOptions（LIVE/REPLAY 默认值、logical_run_key、校验）+ 拓扑算子/uid 序列化构建。 */
class MarketReviewOptionsTopologyTest {
    private RecordingJdbc.State db;

    @BeforeEach
    void setUp() { db = RecordingJdbc.install(); }

    @AfterEach
    void tearDown() { if (db != null) db.close(); }

    @Test
    void liveDefaultsAndReplayDefaults() {
        MarketReviewOptions o = MarketReviewOptions.parse(new String[0]);
        assertEquals("LIVE", o.mode);
        assertEquals("latest", o.startPolicy);
        assertEquals("LATEST", o.offsetResetStrategy());
        assertEquals("flink-b2-market-review-live", o.groupId);
        assertEquals("b2-stream-market-review", o.name);
        assertEquals("STREAM_MARKET_REVIEW:LIVE", o.logicalRunKey());
        assertEquals("phase3-04-v1.0.0", o.jobVersion);
        assertEquals(1, o.parallelism);
        assertEquals(30000L, o.checkpointIntervalMs);

        String from = "{\"market-quote\":[{\"partition\":0,\"offset\":0}]}";
        String to = "{\"market-quote\":[{\"partition\":0,\"offset\":5}]}";
        MarketReviewOptions r = MarketReviewOptions.parse(new String[]{
                "--mode=REPLAY", "--startOffsets=" + from, "--endOffsets=" + to, "--replayKey=rk-9",
                "--startPolicy", "earliest", "--triggeredBy=alice"});
        assertTrue(r.isReplay());
        assertEquals("flink-b2-market-review-replay", r.groupId);
        assertEquals("b2-stream-market-review-replay", r.name);
        assertEquals("STREAM_MARKET_REVIEW:REPLAY:rk-9", r.logicalRunKey());
        assertEquals("alice", r.triggeredBy);
        assertEquals(from, r.startOffsets);
    }

    @Test
    void invalidOptionsRejected() {
        assertThrows(IllegalArgumentException.class, () -> MarketReviewOptions.parse(new String[]{"--mode", "X"}));
        assertThrows(IllegalArgumentException.class, () -> MarketReviewOptions.parse(new String[]{"--startPolicy", "oldest"}));
        assertThrows(IllegalArgumentException.class, () -> MarketReviewOptions.parse(new String[]{"--parallelism", "2"}));
        assertThrows(IllegalArgumentException.class, () -> MarketReviewOptions.parse(new String[]{"--checkpointIntervalMs", "0"}));
        assertThrows(IllegalArgumentException.class, () -> MarketReviewOptions.parse(new String[]{"--unknown", "x"}));
        assertThrows(IllegalArgumentException.class, () -> MarketReviewOptions.parse(new String[]{"--mode", "REPLAY"}));
        MarketReviewOptions r = MarketReviewOptions.parse(new String[]{
                "--mode", "REPLAY", "--startOffsets", "{\"market-quote\":[{\"partition\":0,\"offset\":0}]}",
                "--endOffsets", "{\"market-quote\":[{\"partition\":0,\"offset\":1}]}"});
        assertNotNull(r.replayKey);
        assertEquals("STREAM_MARKET_REVIEW:REPLAY:" + r.replayKey, r.logicalRunKey());
    }

    @Test
    void topologyBuildsAndSerializesWithAllB2Operators() throws Exception {
        MarketReviewOptions opts = MarketReviewOptions.parse(new String[0]);
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        KafkaSource<RawKafkaRecord> source = KafkaSource.<RawKafkaRecord>builder()
                .setBootstrapServers("localhost:9092").setTopics(MarketTopics.TOPICS).setGroupId(opts.groupId)
                .setDeserializer(new KafkaRecordDeserialization())
                .setStartingOffsets(OffsetsInitializer.latest()).build();
        RiskRunLedger ledger = RiskTestSupport.ledger(db, "SJR-B2-TOPOLOGY", "LIVE");
        MarketReviewJob.buildTopology(env, ledger, opts, source);
        String plan = env.getExecutionPlan();
        for (String token : new String[]{"b2-kafka-source", "b2-ingest", "b2-quote-evaluate", "b2-announcement-link",
                "b2-announcement-discard", "b2-alert-sink"}) {
            assertTrue(plan.contains(token), "plan missing " + token);
        }
        assertTrue(plan.contains("b2-stream-market-review") || plan.contains("b2-kafka-source"));
        env.getStreamGraph().getJobGraph();
    }
}
