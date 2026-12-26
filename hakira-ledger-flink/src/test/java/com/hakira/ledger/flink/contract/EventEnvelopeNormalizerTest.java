package com.hakira.ledger.flink.contract;

import com.hakira.ledger.flink.model.RawKafkaRecord;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class EventEnvelopeNormalizerTest {
    private static final long NOW = Instant.parse("2026-12-26T07:00:00Z").toEpochMilli();
    private final EventEnvelopeNormalizer n = new EventEnvelopeNormalizer();

    private RawKafkaRecord raw(String json) {
        return new RawKafkaRecord("trade-events", 0, 120L, 1766728262000L, json.getBytes(StandardCharsets.UTF_8));
    }

    private static final String TRADE = "{\"eventId\":\"EVT-1\",\"type\":\"ORDER_FILLED\",\"source\":\"trade-service\","
            + "\"occurredAt\":\"2026-12-26T14:31:02.123+08:00\",\"data\":{\"fillId\":\"FILL-1\",\"tradeDate\":\"2026-12-26\"}}";

    @Test
    void tradeEnvelopeWithoutSchemaVersionDefaultsTo10() {
        NormalizationResult r = n.normalize(raw(TRADE), NOW);
        assertTrue(r.isOk(), r.dlq == null ? "" : r.dlq.reasonCode + ":" + r.dlq.reasonDetail);
        assertEquals("EVT-1", r.event.eventId);
        assertEquals("ORDER_FILLED", r.event.eventType);
        assertEquals("1.0", r.event.schemaVersion);
        assertEquals("ENVELOPE", r.event.eventIdOrigin);
        assertEquals("2026-12-26 14:31:02.123", r.event.occurredAt);
        assertEquals("2026-12-26", r.event.tradeDate);
        assertEquals(120L, r.event.kafkaOffset);
        assertTrue(r.event.dataJson.contains("FILL-1"));
    }

    @Test
    void dataTradeDateTakesPriority() {
        String json = "{\"eventId\":\"EVT-2\",\"type\":\"T\",\"source\":\"s\","
                + "\"occurredAt\":\"2026-12-26T14:31:02+08:00\",\"data\":{\"tradeDate\":\"2026-12-25\"}}";
        NormalizationResult r = n.normalize(raw(json), NOW);
        assertTrue(r.isOk());
        assertEquals("2026-12-25", r.event.tradeDate);
    }

    @Test
    void unsupportedSchemaMajorIsRejected() {
        String json = TRADE.replace("\"eventId\":\"EVT-1\",", "\"eventId\":\"EVT-1\",\"schemaVersion\":\"2.0\",");
        NormalizationResult r = n.normalize(raw(json), NOW);
        assertFalse(r.isOk());
        assertEquals("SCHEMA_UNSUPPORTED", r.dlq.reasonCode);
    }

    @Test
    void missingEventIdIsEnvelopeInvalid() {
        String json = "{\"type\":\"ORDER_FILLED\",\"source\":\"trade-service\",\"occurredAt\":\"2026-12-26T14:31:02+08:00\",\"data\":{}}";
        assertEquals("ENVELOPE_INVALID", n.normalize(raw(json), NOW).dlq.reasonCode);
    }

    @Test
    void missingOrBadOccurredAtIsEventTimeInvalid() {
        String missing = "{\"eventId\":\"EVT-3\",\"type\":\"T\",\"source\":\"s\",\"data\":{}}";
        String bad = missing.replace("\"data\":{}", "\"occurredAt\":\"not-a-date\",\"data\":{}");
        assertEquals("EVENT_TIME_INVALID", n.normalize(raw(missing), NOW).dlq.reasonCode);
        assertEquals("EVENT_TIME_INVALID", n.normalize(raw(bad), NOW).dlq.reasonCode);
    }

    @Test
    void localDateTimeWithoutOffsetIsShanghai() {
        String json = "{\"eventId\":\"EVT-4\",\"type\":\"T\",\"source\":\"s\","
                + "\"occurredAt\":\"2026-12-26T14:31:02\",\"data\":{}}";
        NormalizationResult r = n.normalize(raw(json), NOW);
        assertTrue(r.isOk());
        assertEquals(Instant.parse("2026-12-26T06:31:02Z").toEpochMilli(), r.event.occurredAtEpochMs);
    }

    @Test
    void futureOccurredAtBeyondSkewIsDlq() {
        long exactlyNow = Instant.parse("2026-12-26T06:31:02.123Z").toEpochMilli() - 60000L;
        assertTrue(n.normalize(raw(TRADE), exactlyNow).isOk());
        NormalizationResult r = n.normalize(raw(TRADE), exactlyNow - 1L);
        assertFalse(r.isOk());
        assertEquals("EVENT_TIME_FUTURE", r.dlq.reasonCode);
    }

    @Test
    void legacyAuditMapsToEnvelopeAndDerivesStableEventId() {
        String json = "{\"operation\":\"REVERSE_ENTRY\",\"entityType\":\"JOURNAL_ENTRY\",\"entityId\":\"JE-1\","
                + "\"detail\":\"d\",\"operator\":\"alice\",\"occurredAt\":\"2026-12-26T14:31:02.123+08:00\"}";
        NormalizationResult r = n.normalize(raw(json), NOW);
        assertTrue(r.isOk(), r.dlq == null ? "" : r.dlq.reasonCode);
        assertEquals("AUDIT.REVERSE_ENTRY", r.event.eventType);
        assertEquals("entry-service", r.event.source);
        assertEquals("DERIVED_OFFSET", r.event.eventIdOrigin);
        assertTrue(r.event.eventId.startsWith("AUD-"));
        assertTrue(r.event.dataJson.contains("REVERSE_ENTRY"));
        NormalizationResult again = n.normalize(raw(json), NOW);
        assertEquals(r.event.eventId, again.event.eventId);
        RawKafkaRecord otherOffset = new RawKafkaRecord("trade-events", 0, 121L, 1766728262000L, json.getBytes(StandardCharsets.UTF_8));
        assertNotEquals(r.event.eventId, n.normalize(otherOffset, NOW).event.eventId);
    }

    @Test
    void invalidJsonAndNonObjectAreJsonInvalid() {
        assertEquals("JSON_INVALID", n.normalize(raw("{not json"), NOW).dlq.reasonCode);
        assertEquals("JSON_INVALID", n.normalize(raw("[1,2]"), NOW).dlq.reasonCode);
    }

    @Test
    void oversizedPayloadIsRejected() {
        EventEnvelopeNormalizer small = new EventEnvelopeNormalizer(10, 60000L);
        assertEquals("PAYLOAD_TOO_LARGE", small.normalize(raw(TRADE), NOW).dlq.reasonCode);
    }
}
