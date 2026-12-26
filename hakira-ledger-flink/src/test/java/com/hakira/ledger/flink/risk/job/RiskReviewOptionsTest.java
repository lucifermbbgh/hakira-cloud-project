package com.hakira.ledger.flink.risk.job;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-03 B1: RiskReviewOptions 默认值/解析/校验/LIVE 首启 latest 策略（StartPolicyTest 合并）。 */
class RiskReviewOptionsTest {

    @Test
    void liveDefaultsUseLatestStartPolicyAndB1GroupAndJobName() {
        RiskReviewOptions o = RiskReviewOptions.parse(new String[0]);
        assertEquals("LIVE", o.mode);
        assertEquals("latest", o.startPolicy);
        assertEquals("LATEST", o.offsetResetStrategy());
        assertEquals(RiskReviewOptions.LIVE_GROUP, o.groupId);
        assertEquals("flink-b1-risk-review-live", o.groupId);
        assertEquals("b1-stream-risk-review", o.name);
        assertEquals(1, o.parallelism);
        assertEquals(30000L, o.watermarkOutOfOrderMs);
        assertEquals(1000L, o.watermarkEmitIntervalMs);
        assertEquals(30000L, o.checkpointIntervalMs);
        assertEquals(125000L, o.replayDrainMs);
        assertEquals(1048576, o.maxPayloadBytes);
        assertEquals(60000L, o.maxFutureSkewMs);
        assertEquals("phase3-03-v1.0.0", o.jobVersion);
        assertNotNull(o.triggeredBy);
        assertEquals("STREAM_RISK_REVIEW:LIVE", o.logicalRunKey());
    }

    @Test
    void bothSpaceAndEqualsOptionSyntaxAreAccepted() {
        RiskReviewOptions o = RiskReviewOptions.parse(new String[]{
                "--mode", "live", "--startPolicy=earliest", "--name=b1-custom", "--groupId=g1",
                "--watermarkOutOfOrderMs", "1000", "--watermarkEmitIntervalMs=250", "--checkpointIntervalMs=5000", "--replayDrainMs=1000",
                "--parallelism=1", "--maxPayloadBytes=2048", "--maxFutureSkewMs=1000",
                "--jobVersion", "v-test", "--triggeredBy=alice"
        });
        assertEquals("LIVE", o.mode);
        assertEquals("earliest", o.startPolicy);
        assertEquals("EARLIEST", o.offsetResetStrategy());
        assertEquals("b1-custom", o.name);
        assertEquals("g1", o.groupId);
        assertEquals(1000L, o.watermarkOutOfOrderMs);
        assertEquals(250L, o.watermarkEmitIntervalMs);
        assertEquals(5000L, o.checkpointIntervalMs);
        assertEquals(1000L, o.replayDrainMs);
        assertEquals(2048, o.maxPayloadBytes);
        assertEquals(1000L, o.maxFutureSkewMs);
        assertEquals("v-test", o.jobVersion);
        assertEquals("alice", o.triggeredBy);
    }

    @Test
    void replayRequiresOffsetsUsesReplayGroupAndGeneratesReplayKeyWhenMissing() {
        String from = "{\"trade-events\":[{\"partition\":0,\"offset\":1}]}";
        String to = "{\"trade-events\":[{\"partition\":0,\"offset\":2}]}";
        assertThrows(IllegalArgumentException.class, () -> RiskReviewOptions.parse(new String[]{"--mode", "REPLAY"}));
        assertThrows(IllegalArgumentException.class, () -> RiskReviewOptions.parse(new String[]{
                "--mode", "REPLAY", "--startOffsets", from}));
        assertThrows(IllegalArgumentException.class, () -> RiskReviewOptions.parse(new String[]{
                "--mode", "REPLAY", "--endOffsets", to}));

        RiskReviewOptions o = RiskReviewOptions.parse(new String[]{
                "--mode=REPLAY", "--startOffsets=" + from, "--endOffsets=" + to});
        assertTrue(o.isReplay());
        assertEquals(RiskReviewOptions.REPLAY_GROUP, o.groupId);
        assertEquals("flink-b1-risk-review-replay", o.groupId);
        assertEquals("b1-stream-risk-review-replay", o.name);
        assertNotNull(o.replayKey);
        assertTrue(o.replayKey.matches("\\d{14}"), "auto-generated replayKey is timestamp");
        assertEquals("STREAM_RISK_REVIEW:REPLAY:" + o.replayKey, o.logicalRunKey());
        assertEquals(from, o.startOffsets);
        assertEquals(to, o.endOffsets);
    }

    @Test
    void replayHonoursExplicitReplayKeyGroupAndName() {
        RiskReviewOptions o = RiskReviewOptions.parse(new String[]{
                "--mode", "REPLAY", "--replayKey", "rk-1",
                "--startOffsets", "{\"trade-events\":[{\"partition\":0,\"offset\":0}]}",
                "--endOffsets", "{\"trade-events\":[{\"partition\":0,\"offset\":5}]}",
                "--groupId", "custom-group", "--name", "custom-name", "--startPolicy", "earliest"});
        assertEquals("rk-1", o.replayKey);
        assertEquals("custom-group", o.groupId);
        assertEquals("custom-name", o.name);
        assertEquals("STREAM_RISK_REVIEW:REPLAY:rk-1", o.logicalRunKey());
    }

    @Test
    void invalidOptionsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> RiskReviewOptions.parse(new String[]{"--mode", "BOGUS"}));
        assertThrows(IllegalArgumentException.class, () -> RiskReviewOptions.parse(new String[]{"--startPolicy", "oldest"}));
        assertThrows(IllegalArgumentException.class, () -> RiskReviewOptions.parse(new String[]{"--parallelism", "2"}));
        assertThrows(IllegalArgumentException.class, () -> RiskReviewOptions.parse(new String[]{"--watermarkOutOfOrderMs", "0"}));
        assertThrows(IllegalArgumentException.class, () -> RiskReviewOptions.parse(new String[]{"--watermarkEmitIntervalMs", "-1"}));
        assertThrows(IllegalArgumentException.class, () -> RiskReviewOptions.parse(new String[]{"--checkpointIntervalMs", "0"}));
        assertThrows(IllegalArgumentException.class, () -> RiskReviewOptions.parse(new String[]{"--replayDrainMs", "0"}));
        assertThrows(IllegalArgumentException.class, () -> RiskReviewOptions.parse(new String[]{"--maxPayloadBytes", "0"}));
        assertThrows(IllegalArgumentException.class, () -> RiskReviewOptions.parse(new String[]{"--maxFutureSkewMs", "0"}));
        assertThrows(IllegalArgumentException.class, () -> RiskReviewOptions.parse(new String[]{"--unknown", "x"}));
        assertThrows(IllegalArgumentException.class, () -> RiskReviewOptions.parse(new String[]{"positional"}));
        assertThrows(IllegalArgumentException.class, () -> RiskReviewOptions.parse(new String[]{"--name"}));
        assertThrows(NumberFormatException.class, () -> RiskReviewOptions.parse(new String[]{"--parallelism", "abc"}));
    }

    @Test
    void defaultGroupNameDoNotDependOnStartPolicyAndReplayIgnoresStartPolicyForSource() {
        RiskReviewOptions earliest = RiskReviewOptions.parse(new String[]{"--startPolicy", "earliest"});
        assertEquals(RiskReviewOptions.LIVE_GROUP, earliest.groupId);
        assertEquals("b1-stream-risk-review", earliest.name);
        assertNotEquals("latest", earliest.startPolicy);
        assertEquals("EARLIEST", earliest.offsetResetStrategy());

        // REPLAY's source is bounded 起点/终点 offsets (not offsetResetStrategy); default startPolicy stays latest
        RiskReviewOptions replay = RiskReviewOptions.parse(new String[]{
                "--mode", "REPLAY", "--startOffsets", "{\"trade-events\":[{\"partition\":0,\"offset\":0}]}",
                "--endOffsets", "{\"trade-events\":[{\"partition\":0,\"offset\":1}]}"});
        assertEquals("latest", replay.startPolicy);
        assertTrue(replay.isReplay());
    }
}