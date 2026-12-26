package com.hakira.ledger.quant.alert.service;

import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.alert.mapper.AlertDispositionMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** PHASE3-03 B1 AlertEventRelay：成功 SENT / 失败重试置 FAILED / 禁用时不投递 / 批次上限 50。 */
class AlertEventRelayTest extends SurefireWarmupBase {

    private AlertDispositionMapper dm;
    private KafkaTemplate<String, String> kafka;
    private AlertEventRelay relay;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        dm = mock(AlertDispositionMapper.class);
        kafka = mock(KafkaTemplate.class);
        relay = new AlertEventRelay(dm, kafka);
        ReflectionTestUtils.setField(relay, "enabled", true);
        ReflectionTestUtils.setField(relay, "topic", "alert-events");
        ReflectionTestUtils.setField(relay, "batchSize", 50);
        ReflectionTestUtils.setField(relay, "maxRetries", 3);
    }

    private static Map<String, Object> event(String id, int retry) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("eventId", id);
        e.put("dedupeKey", "BIG_AMOUNT@1.0|TRADE_FILL:FILL-1");
        e.put("eventType", "ALERT.RAISED");
        e.put("payload", "{\"eventId\":\"" + id + "\"}");
        e.put("retryCount", retry);
        return e;
    }

    @Test
    void successfulSendMarksSentAndUsesDedupeKeyAsKafkaKey() {
        when(dm.selectPendingOutbox(50)).thenReturn(List.of(event("AEV-1", 0), event("AEV-2", 0)));
        CompletableFuture<SendResult<String, String>> ok = CompletableFuture.completedFuture(null);
        when(kafka.send(eq("alert-events"), anyString(), anyString())).thenReturn(ok);
        Map<String, Object> summary = relay.relay();
        assertEquals(2, summary.get("scanned"));
        assertEquals(2, summary.get("sent"));
        assertEquals(0, summary.get("failed"));
        verify(dm).markOutboxSent("AEV-1");
        verify(dm).markOutboxSent("AEV-2");
        verify(kafka).send("alert-events", "BIG_AMOUNT@1.0|TRADE_FILL:FILL-1", "{\"eventId\":\"AEV-1\"}");
        verify(dm, never()).markOutboxAttempt(anyString(), org.mockito.ArgumentMatchers.anyInt(), anyString(), anyString());
    }

    @Test
    void failureIncrementsRetryAndMarksFailedAtMaxRetries() {
        when(dm.selectPendingOutbox(50)).thenReturn(List.of(event("AEV-1", 0), event("AEV-2", 2)));
        CompletableFuture<SendResult<String, String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(new RuntimeException("kafka down"));
        when(kafka.send(eq("alert-events"), anyString(), anyString())).thenReturn(failed);
        Map<String, Object> summary = relay.relay();
        assertEquals(0, summary.get("sent"));
        assertEquals(2, summary.get("failed"));
        verify(dm).markOutboxAttempt(eq("AEV-1"), eq(1), eq("NEW"), anyString());
        verify(dm).markOutboxAttempt(eq("AEV-2"), eq(3), eq("FAILED"), anyString());
        verify(dm, never()).markOutboxSent(anyString());
    }

    @Test
    void disabledRelayDoesNothing() {
        ReflectionTestUtils.setField(relay, "enabled", false);
        Map<String, Object> summary = relay.relay();
        assertEquals(Boolean.FALSE, summary.get("enabled"));
        verify(dm, never()).selectPendingOutbox(org.mockito.ArgumentMatchers.anyInt());
        verify(kafka, never()).send(anyString(), anyString(), anyString());
    }

    @Test
    void emptyBatchReturnsZeroCounts() {
        when(dm.selectPendingOutbox(50)).thenReturn(new ArrayList<>());
        Map<String, Object> summary = relay.relay();
        assertEquals(0, summary.get("scanned"));
        assertEquals(0, summary.get("sent"));
        assertEquals(0, summary.get("failed"));
    }
}
