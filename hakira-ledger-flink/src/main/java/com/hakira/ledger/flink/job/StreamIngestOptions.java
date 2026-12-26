package com.hakira.ledger.flink.job;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** PHASE3-02 B0 StreamIngestJob 参数（--k v / --k=v）。 */
public class StreamIngestOptions implements Serializable {
    private static final long serialVersionUID = 1L;
    public static final String LIVE_GROUP = "flink-b0-stream-ingest-live";
    public static final String REPLAY_GROUP = "flink-b0-stream-ingest-replay";

    public String mode = "LIVE";
    public String startOffsets;
    public String endOffsets;
    public String replayKey;
    public String groupId = LIVE_GROUP;
    public long watermarkOutOfOrderMs = 30000L;
    public long idleMs = 60000L;
    public long checkpointIntervalMs = 30000L;
    public int parallelism = 1;
    public int maxPayloadBytes = 1048576;
    public long maxFutureSkewMs = 60000L;
    public String jobVersion = "phase3-02-v1.3.0";
    public String triggeredBy = "ops";
    public String runId;
    public String name;

    public boolean isReplay() { return "REPLAY".equals(mode); }

    public static StreamIngestOptions parse(String[] args) {
        StreamIngestOptions o = new StreamIngestOptions();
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
                case "startOffsets": o.startOffsets = val; break;
                case "endOffsets": o.endOffsets = val; break;
                case "replayKey": o.replayKey = val; break;
                case "group-id": case "groupId": o.groupId = val; break;
                case "watermarkOutOfOrderMs": o.watermarkOutOfOrderMs = Long.parseLong(val); break;
                case "idleMs": o.idleMs = Long.parseLong(val); break;
                case "checkpointIntervalMs": o.checkpointIntervalMs = Long.parseLong(val); break;
                case "parallelism": o.parallelism = Integer.parseInt(val); break;
                case "maxPayloadBytes": o.maxPayloadBytes = Integer.parseInt(val); break;
                case "maxFutureSkewMs": o.maxFutureSkewMs = Long.parseLong(val); break;
                case "jobVersion": o.jobVersion = val; break;
                case "triggeredBy": o.triggeredBy = val; break;
                case "runId": o.runId = val; break;
                case "name": o.name = val; break;
                default: throw new IllegalArgumentException("Unknown option: --" + key);
            }
        }
        if (!"LIVE".equals(o.mode) && !"REPLAY".equals(o.mode)) {
            throw new IllegalArgumentException("--mode must be LIVE or REPLAY, got: " + o.mode);
        }
        if (o.isReplay()) {
            if (o.startOffsets == null || o.startOffsets.isBlank()) throw new IllegalArgumentException("REPLAY requires --startOffsets");
            if (o.endOffsets == null || o.endOffsets.isBlank()) throw new IllegalArgumentException("REPLAY requires --endOffsets");
            o.groupId = REPLAY_GROUP;
            if (o.replayKey == null || o.replayKey.isBlank()) {
                o.replayKey = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").format(LocalDateTime.now(FlinkTime.SHANGHAI));
            }
            if (o.name == null || o.name.isBlank()) o.name = "b0-stream-ingest-replay";
        } else {
            if (o.name == null || o.name.isBlank()) o.name = "b0-stream-ingest-normalize";
            if (o.groupId == null || o.groupId.isBlank()) o.groupId = LIVE_GROUP;
        }
        if (o.parallelism < 1) throw new IllegalArgumentException("--parallelism must be >= 1");
        return o;
    }
}
