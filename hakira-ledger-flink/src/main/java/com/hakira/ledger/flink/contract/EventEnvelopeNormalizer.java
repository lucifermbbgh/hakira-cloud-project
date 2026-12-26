package com.hakira.ledger.flink.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.model.DlqRecord;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.model.RawKafkaRecord;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.regex.Pattern;

/**
 * PHASE3-02 B0 事件信封规范化（纯函数，不依赖 Flink）：
 * 信封路径 eventId/type/source/occurredAt/data/schemaVersion + legacy audit 映射 + 拒绝码。
 */
public class EventEnvelopeNormalizer implements Serializable {
    private static final long serialVersionUID = 1L;
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern VERSION = Pattern.compile("^[0-9]+\\.[0-9]+$");
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final int RAW_SAVE_LIMIT = 60000;

    private final int maxPayloadBytes;
    private final long maxFutureSkewMs;

    public EventEnvelopeNormalizer() {
        this(1048576, 60000L);
    }

    public EventEnvelopeNormalizer(int maxPayloadBytes, long maxFutureSkewMs) {
        this.maxPayloadBytes = maxPayloadBytes;
        this.maxFutureSkewMs = maxFutureSkewMs;
    }

    /** 返回规范化结果；不抛异常（未预期异常转 INTERNAL_ERROR DLQ）。 */
    public NormalizationResult normalize(RawKafkaRecord raw, long nowMs) {
        byte[] bytes = raw == null || raw.value == null ? new byte[0] : raw.value;
        String rawText = new String(bytes, StandardCharsets.UTF_8);
        String hash = sha256Hex(bytes);
        if (bytes.length > maxPayloadBytes) {
            return dlq(raw, null, "PAYLOAD_TOO_LARGE", "bytes=" + bytes.length + " max=" + maxPayloadBytes, hash, truncate(rawText));
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(rawText);
        } catch (Exception e) {
            return dlq(raw, null, "JSON_INVALID", e.getClass().getSimpleName() + ": " + e.getMessage(), hash, truncate(rawText));
        }
        if (root == null || !root.isObject()) {
            return dlq(raw, null, "JSON_INVALID", "top-level JSON is not an object", hash, truncate(rawText));
        }
        try {
            if (root.has("eventId") || (root.has("type") && root.has("data"))) {
                return envelope(raw, root, rawText, hash, nowMs);
            }
            if (root.has("operation") && root.has("occurredAt")) {
                return legacyAudit(raw, root, rawText, hash, nowMs);
            }
            return dlq(raw, null, "ENVELOPE_INVALID", "missing eventId/type/data or operation/occurredAt", hash, truncate(rawText));
        } catch (Exception e) {
            String eid = root.hasNonNull("eventId") ? root.get("eventId").asText() : null;
            return dlq(raw, eid, "INTERNAL_ERROR", e.getClass().getSimpleName() + ": " + e.getMessage(), hash, truncate(rawText));
        }
    }

    private NormalizationResult envelope(RawKafkaRecord raw, JsonNode root, String rawText, String hash, long nowMs) {
        String eventId = text(root, "eventId");
        if (eventId == null || eventId.isEmpty() || eventId.length() > 80) {
            return dlq(raw, eventId, "ENVELOPE_INVALID", "eventId missing/empty/too long (max 80)", hash, truncate(rawText));
        }
        String type = text(root, "type");
        if (type == null || type.isEmpty() || type.length() > 64) {
            return dlq(raw, eventId, "ENVELOPE_INVALID", "type missing/empty/too long (max 64)", hash, truncate(rawText));
        }
        String source = text(root, "source");
        if (source == null || source.isEmpty() || source.length() > 48) {
            return dlq(raw, eventId, "ENVELOPE_INVALID", "source missing/empty/too long (max 48)", hash, truncate(rawText));
        }
        JsonNode data = root.get("data");
        if (data == null || !data.isObject()) {
            return dlq(raw, eventId, "ENVELOPE_INVALID", "data must be a JSON object", hash, truncate(rawText));
        }
        String schemaVersion = text(root, "schemaVersion");
        if (schemaVersion == null || schemaVersion.isEmpty()) {
            schemaVersion = "1.0";
        } else {
            boolean shapeOk = VERSION.matcher(schemaVersion).matches() && schemaVersion.length() <= 16;
            if (!shapeOk || !schemaVersion.startsWith("1.")) {
                return dlq(raw, eventId, "SCHEMA_UNSUPPORTED", "schemaVersion=" + schemaVersion + " (supported major=1)", hash, truncate(rawText));
            }
        }
        String occText = text(root, "occurredAt");
        OffsetDateTime odt = parseDateTime(occText);
        if (odt == null) {
            return dlq(raw, eventId, "EVENT_TIME_INVALID", "occurredAt missing/unparseable: " + occText, hash, truncate(rawText));
        }
        long occurredEpochMs = odt.toInstant().toEpochMilli();
        if (occurredEpochMs > nowMs + maxFutureSkewMs) {
            return dlq(raw, eventId, "EVENT_TIME_FUTURE", "occurredAt=" + occText + " nowMs=" + nowMs + " maxFutureSkewMs=" + maxFutureSkewMs, hash, truncate(rawText));
        }
        String subject = text(root, "subject");
        if (subject != null && subject.length() > 100) {
            return dlq(raw, eventId, "ENVELOPE_INVALID", "subject too long (max 100)", hash, truncate(rawText));
        }
        String correlationId = text(root, "correlationId");
        if (correlationId != null && correlationId.length() > 64) {
            return dlq(raw, eventId, "ENVELOPE_INVALID", "correlationId too long (max 64)", hash, truncate(rawText));
        }
        String publishedAt = null;
        OffsetDateTime pub = parseDateTime(text(root, "publishedAt"));
        if (pub != null) publishedAt = FlinkTime.DB_FMT.format(pub.atZoneSameInstant(SHANGHAI).toLocalDateTime());

        NormalizedEvent e = base(raw, eventId, type, source, schemaVersion, "ENVELOPE", occurredEpochMs, odt);
        e.publishedAt = publishedAt;
        e.subject = subject;
        e.correlationId = correlationId;
        e.dataJson = data.toString();
        e.tradeDate = resolveTradeDate(data, odt);
        e.rawPayload = rawText;
        e.rawPayloadHash = hash;
        return NormalizationResult.ok(e);
    }

    private NormalizationResult legacyAudit(RawKafkaRecord raw, JsonNode root, String rawText, String hash, long nowMs) {
        String operation = text(root, "operation");
        if (operation == null || operation.isEmpty()) {
            return dlq(raw, null, "ENVELOPE_INVALID", "legacy audit operation missing", hash, truncate(rawText));
        }
        String type = "AUDIT." + operation;
        if (type.length() > 64) {
            return dlq(raw, null, "ENVELOPE_INVALID", "legacy audit type too long", hash, truncate(rawText));
        }
        OffsetDateTime odt = parseDateTime(text(root, "occurredAt"));
        if (odt == null) {
            return dlq(raw, null, "EVENT_TIME_INVALID", "occurredAt missing/unparseable", hash, truncate(rawText));
        }
        long occurredEpochMs = odt.toInstant().toEpochMilli();
        if (occurredEpochMs > nowMs + maxFutureSkewMs) {
            return dlq(raw, null, "EVENT_TIME_FUTURE", "occurredAt=" + text(root, "occurredAt") + " nowMs=" + nowMs, hash, truncate(rawText));
        }
        String derivedSeed = String.valueOf(raw.topic) + "|" + raw.partition + "|" + raw.offset;
        String eventId = "AUD-" + sha256Hex(derivedSeed.getBytes(StandardCharsets.UTF_8)).substring(0, 24);
        ObjectNode data = MAPPER.createObjectNode();
        putTextOrNull(data, "operation", operation);
        putTextOrNull(data, "entityType", text(root, "entityType"));
        putTextOrNull(data, "entityId", text(root, "entityId"));
        putTextOrNull(data, "detail", text(root, "detail"));
        putTextOrNull(data, "operator", text(root, "operator"));
        NormalizedEvent e = base(raw, eventId, type, "entry-service", "1.0", "DERIVED_OFFSET", occurredEpochMs, odt);
        String entityId = text(root, "entityId");
        e.subject = entityId == null ? null : (entityId.length() > 100 ? entityId.substring(0, 100) : entityId);
        e.dataJson = data.toString();
        e.tradeDate = FlinkTime.DB_FMT.format(odt.atZoneSameInstant(SHANGHAI).toLocalDateTime()).substring(0, 10);
        e.rawPayload = rawText;
        e.rawPayloadHash = hash;
        return NormalizationResult.ok(e);
    }

    private NormalizedEvent base(RawKafkaRecord raw, String eventId, String type, String source, String schemaVersion,
                                 String origin, long occurredEpochMs, OffsetDateTime odt) {
        NormalizedEvent e = new NormalizedEvent();
        e.eventId = eventId;
        e.eventType = type;
        e.source = source;
        e.schemaVersion = schemaVersion;
        e.eventIdOrigin = origin;
        e.topic = raw.topic;
        e.partitionNo = raw.partition;
        e.kafkaOffset = raw.offset;
        e.occurredAtEpochMs = occurredEpochMs;
        e.occurredAt = FlinkTime.DB_FMT.format(odt.atZoneSameInstant(SHANGHAI).toLocalDateTime());
        e.receivedAt = raw.recordTimestamp > 0 ? FlinkTime.formatEpochMs(raw.recordTimestamp) : FlinkTime.nowDb();
        return e;
    }

    private static String resolveTradeDate(JsonNode data, OffsetDateTime odt) {
        String fallback = FlinkTime.DB_FMT.format(odt.atZoneSameInstant(SHANGHAI).toLocalDateTime()).substring(0, 10);
        JsonNode td = data.get("tradeDate");
        if (td != null && td.isTextual()) {
            String s = td.asText().trim();
            if (s.matches("\\d{4}-\\d{2}-\\d{2}")) {
                try {
                    LocalDate d = LocalDate.parse(s);
                    return d.toString();
                } catch (Exception ignored) {
                    // fall through to occurredAt date
                }
            }
        }
        return fallback;
    }

    private static void putTextOrNull(ObjectNode node, String field, String value) {
        if (value == null) node.putNull(field); else node.put(field, value);
    }

    private static String text(JsonNode root, String field) {
        JsonNode n = root.get(field);
        if (n == null || n.isNull() || !n.isValueNode()) return null;
        return n.asText().trim();
    }

    /** ISO-8601 带偏移；无偏移按 Asia/Shanghai 解释。 */
    public static OffsetDateTime parseDateTime(String s) {
        if (s == null || s.trim().isEmpty()) return null;
        String v = s.trim();
        try {
            return OffsetDateTime.parse(v);
        } catch (Exception ignored) {
            try {
                return LocalDateTime.parse(v).atZone(SHANGHAI).toOffsetDateTime();
            } catch (Exception e2) {
                return null;
            }
        }
    }

    private static NormalizationResult dlq(RawKafkaRecord raw, String eventId, String code, String detail,
                                            String hash, String rawText) {
        String d = detail == null ? null : (detail.length() > 900 ? detail.substring(0, 900) : detail);
        return NormalizationResult.dlq(DlqRecord.of(raw, eventId, code, d, hash, rawText));
    }

    private static String truncate(String s) {
        if (s == null) return null;
        return s.length() > RAW_SAVE_LIMIT ? s.substring(0, RAW_SAVE_LIMIT) : s;
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(data == null ? new byte[0] : data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
