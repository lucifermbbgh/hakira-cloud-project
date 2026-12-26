package com.hakira.ledger.flink.risk.job;

import com.hakira.ledger.flink.job.FlinkTime;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** PHASE3-03 B1 RiskReviewJob 参数（--k v / --k=v 解析；未知参数报错）。 */
public class RiskReviewOptions implements Serializable {
    private static final long serialVersionUID = 1L;
    public static final String LIVE_GROUP = "flink-b1-risk-review-live";
    public static final String REPLAY_GROUP = "flink-b1-risk-review-replay";
    public static final String DEFAULT_NAME = "b1-stream-risk-review";
    public static final String REPLAY_NAME = "b1-stream-risk-review-replay";

    public String mode = "LIVE";
    public String startPolicy = "latest";
    public String name;
    public String groupId;
    public boolean groupIdExplicit;
    public String replayKey;
    public String startOffsets;
    public String endOffsets;
    public long watermarkOutOfOrderMs = 30000L;
    public long watermarkEmitIntervalMs = 1000L;
    public long checkpointIntervalMs = 30000L;
    /** REPLAY：bounded 输入结束后保活时长（≥ 120s grace + gate 3s+[2,5,10]s + 余量）。 */
    public long replayDrainMs = 125000L;
    public int parallelism = 1;
    public int maxPayloadBytes = 1048576;
    public long maxFutureSkewMs = 60000L;
    public String jobVersion = "phase3-03-v1.0.0";
    public String triggeredBy = defaultUser();

    public boolean isReplay() { return "REPLAY".equals(mode); }

    private static String defaultUser() {
        String u = System.getenv("USER");
        if (u == null || u.isBlank()) u = System.getenv("SUDO_USER");
        return u == null || u.isBlank() ? "ops" : u;
    }

    /** 仅 LIVE 有效：默认 latest（committedOffsets(LATEST)，fresh group 不回填历史）；earliest 仅显式受控使用。 */
    public String offsetResetStrategy() {
        return "earliest".equals(startPolicy) ? "EARLIEST" : "LATEST";
    }

    public String logicalRunKey() {
        return isReplay() ? "STREAM_RISK_REVIEW:REPLAY:" + replayKey : "STREAM_RISK_REVIEW:LIVE";
    }

    public static RiskReviewOptions parse(String[] args) {
        RiskReviewOptions o = new RiskReviewOptions();
        boolean nameExplicit = false;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a == null || !a.startsWith("--")) throw new IllegalArgumentException("Unexpected argument: " + a);
            String key;
            String val;
            int eq = a.indexOf('=');
            if (eq > 0) {
                key = a.substring(2, eq);
                val = a.substring(eq + 1);
            } else {
                key = a.substring(2);
                if (i + 1 >= args.length) throw new IllegalArgumentException("Missing value for --" + key);
                val = args[++i];
            }
            switch (key) {
                case "mode": o.mode = val.trim().toUpperCase(Locale.ROOT); break;
                case "startPolicy": o.startPolicy = val.trim().toLowerCase(Locale.ROOT); break;
                case "name": o.name = val; nameExplicit = true; break;
                case "group-id": case "groupId": o.groupId = val; o.groupIdExplicit = true; break;
                case "replayKey": o.replayKey = val; break;
                case "startOffsets": o.startOffsets = val; break;
                case "endOffsets": o.endOffsets = val; break;
                case "watermarkOutOfOrderMs": o.watermarkOutOfOrderMs = Long.parseLong(val); break;
                case "watermarkEmitIntervalMs": o.watermarkEmitIntervalMs = Long.parseLong(val); break;
                case "checkpointIntervalMs": o.checkpointIntervalMs = Long.parseLong(val); break;
                case "replayDrainMs": o.replayDrainMs = Long.parseLong(val); break;
                case "parallelism": o.parallelism = Integer.parseInt(val); break;
                case "maxPayloadBytes": o.maxPayloadBytes = Integer.parseInt(val); break;
                case "maxFutureSkewMs": o.maxFutureSkewMs = Long.parseLong(val); break;
                case "jobVersion": o.jobVersion = val; break;
                case "triggeredBy": o.triggeredBy = val; break;
                default: throw new IllegalArgumentException("Unknown option: --" + key);
            }
        }
        if (!"LIVE".equals(o.mode) && !"REPLAY".equals(o.mode)) {
            throw new IllegalArgumentException("--mode must be LIVE or REPLAY, got: " + o.mode);
        }
        if (!"latest".equals(o.startPolicy) && !"earliest".equals(o.startPolicy)) {
            throw new IllegalArgumentException("--startPolicy must be latest or earliest, got: " + o.startPolicy);
        }
        if (o.parallelism != 1) throw new IllegalArgumentException("--parallelism must be 1 (single alert writer / window ownership)");
        if (o.watermarkOutOfOrderMs <= 0) throw new IllegalArgumentException("--watermarkOutOfOrderMs must be > 0");
        if (o.watermarkEmitIntervalMs <= 0) throw new IllegalArgumentException("--watermarkEmitIntervalMs must be > 0");
        if (o.checkpointIntervalMs <= 0) throw new IllegalArgumentException("--checkpointIntervalMs must be > 0");
        if (o.replayDrainMs <= 0) throw new IllegalArgumentException("--replayDrainMs must be > 0");
        if (o.maxPayloadBytes <= 0) throw new IllegalArgumentException("--maxPayloadBytes must be > 0");
        if (o.maxFutureSkewMs <= 0) throw new IllegalArgumentException("--maxFutureSkewMs must be > 0");
        if (o.isReplay()) {
            if (o.startOffsets == null || o.startOffsets.isBlank()) throw new IllegalArgumentException("REPLAY requires --startOffsets");
            if (o.endOffsets == null || o.endOffsets.isBlank()) throw new IllegalArgumentException("REPLAY requires --endOffsets");
            if (o.groupId == null || o.groupId.isBlank()) o.groupId = REPLAY_GROUP;
            if (o.replayKey == null || o.replayKey.isBlank()) {
                o.replayKey = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").format(LocalDateTime.now(FlinkTime.SHANGHAI));
            }
            if (!nameExplicit) o.name = REPLAY_NAME;
        } else {
            if (o.groupId == null || o.groupId.isBlank()) o.groupId = LIVE_GROUP;
            if (!nameExplicit) o.name = DEFAULT_NAME;
        }
        return o;
    }
}