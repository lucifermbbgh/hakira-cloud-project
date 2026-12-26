package com.hakira.ledger.quant.alert.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.alert.AlertFixtures;
import com.hakira.ledger.quant.alert.mapper.AlertEvidenceMapper;
import com.hakira.ledger.quant.alert.mapper.AlertMapper;
import com.hakira.ledger.quant.alert.support.AlertTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** PHASE3-03 B1 AlertEvidenceService：observed vs current、asOf 排除 current、缺失不编造、四元组透传。 */
class AlertEvidenceServiceTest extends SurefireWarmupBase {

    private static final String ID = "ALT-20261226140000-abcdef";
    private final ObjectMapper om = new ObjectMapper();
    private AlertMapper alertMapper;
    private AlertEvidenceMapper evidenceMapper;
    private RealtimeAlertService realtimeAlertService;
    private AlertEvidenceService service;

    @BeforeEach
    void setUp() {
        alertMapper = mock(AlertMapper.class);
        evidenceMapper = mock(AlertEvidenceMapper.class);
        realtimeAlertService = mock(RealtimeAlertService.class);
        service = new AlertEvidenceService(alertMapper, evidenceMapper, realtimeAlertService, om);
    }

    private static Map<String, Object> maps(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    @Test
    @SuppressWarnings("unchecked")
    void currentEvidenceAssemblesObservedAndCurrentSectionsAndMissingNodes() {
        Map<String, Object> alert = AlertFixtures.alert(ID, "FILL_WITHOUT_VOUCHER", "HIGH", "OPEN");
        alert.put("expectedJson", "{\"voucherLink\":\"MISSING_AFTER_120000ms\"}");
        alert.put("actualJson", "{\"linkFound\":false}");
        alert.put("actualImpactJson", null);
        alert.put("potentialImpactJson", "{\"type\":\"UNBOOKED_AMOUNT\",\"amount\":\"120017.00\"}");
        LocalDateTime base = LocalDateTime.of(2026, 12, 26, 13, 0);
        Map<String, Object> occurrence = AlertFixtures.occurrence("AOC-1", "EVT-1", base);
        occurrence.put("observedJson", "{\"actual\":{\"linkFound\":false},\"lookups\":[{\"table\":\"trade_account\",\"key\":\"SIM-001\",\"observedAt\":\"2026-12-26T13:00:00.000+08:00\",\"values\":{\"cashTotal\":\"-12.00\",\"cashAvailable\":\"-12.00\"}}]}");
        when(realtimeAlertService.loadAlertForRead(eq(ID), any())).thenReturn(alert);
        when(alertMapper.selectRule("FILL_WITHOUT_VOUCHER", "1.0")).thenReturn(AlertFixtures.rule("FILL_WITHOUT_VOUCHER", "成交无凭证", "HIGH", 1));
        when(alertMapper.listOccurrencesAsc(eq(ID), any())).thenReturn(List.of(occurrence));
        when(alertMapper.listDispositions(eq(ID), any())).thenReturn(List.of(
                AlertFixtures.disposition(1, "ADP-1", "CREATED", null, "OPEN", "{\"status\":\"OPEN\"}", base)));
        when(evidenceMapper.selectSourceEvents(any())).thenReturn(List.of(maps(
                "eventId", "EVT-1", "eventType", "ORDER_FILLED", "source", "trade-service",
                "schemaVersion", "1.0", "occurredAt", base.minusSeconds(2),
                "publishedAt", base.minusNanos(500_000_000L), "receivedAt", base.minusNanos(300_000_000L),
                "visibleAt", base, "topic", "trade-events", "partitionNo", 0, "kafkaOffset", 123L,
                "tradeDate", LocalDate.of(2026, 12, 26), "rawPayloadHash", "hash",
                "rawPayload", "{\"eventId\":\"EVT-1\"}",
                "dataJson", "{\"fillId\":\"FILL-1\",\"orderId\":\"ORD-1\"}",
                "ingestRunId", "SJR-1", "eventIdOrigin", "ENVELOPE")));
        when(evidenceMapper.selectOrder("ORD-1")).thenReturn(maps("orderId", "ORD-1", "accountId", "SIM-001",
                "code", "600000", "side", "BUY", "orderType", "LIMIT", "price", new BigDecimal("100.0000"),
                "qty", 1200, "filledQty", 1200, "status", "FILLED", "rejectReason", null,
                "tradeDate", LocalDate.of(2026, 12, 26), "createTime", base.minusMinutes(1)));
        when(evidenceMapper.selectFill("FILL-1")).thenReturn(maps("fillId", "FILL-1", "orderId", "ORD-1",
                "accountId", "SIM-001", "code", "600000", "side", "BUY", "price", new BigDecimal("100.0000"),
                "qty", 1200, "amount", new BigDecimal("120000.00"), "costBasis", new BigDecimal("120000.00"),
                "commission", new BigDecimal("5.00"), "stampDuty", new BigDecimal("0.00"),
                "transferFee", new BigDecimal("12.00"), "tradeDate", LocalDate.of(2026, 12, 26),
                "tradeTime", base.minusMinutes(1)));
        when(evidenceMapper.selectVoucherLink("FILL-1")).thenReturn(null);
        when(evidenceMapper.selectAccountCurrent("SIM-001")).thenReturn(maps("accountId", "SIM-001",
                "cashTotal", new BigDecimal("-12.00"), "cashAvailable", new BigDecimal("-12.00"),
                "frozenCash", new BigDecimal("0.00"), "updateTime", base.minusMinutes(1)));
        when(evidenceMapper.selectConsumeLog("EVT-1", "FILL-1")).thenReturn(null);
        when(evidenceMapper.selectTradeOutbox("EVT-1")).thenReturn(null);
        when(evidenceMapper.selectTradeOpsLog(any())).thenReturn(List.of(maps("occurredAt", base.minusMinutes(1),
                "operator", "trader", "action", "ORDER_EXECUTED", "entityType", "TRADE_ORDER",
                "entityId", "ORD-1", "detail", "done")));
        when(evidenceMapper.selectAuditLog(any())).thenReturn(List.of());

        Map<String, Object> data = service.evidence(ID, null);
        assertEquals(ID, data.get("alertId"));
        assertNull(data.get("asOf"));
        assertEquals("成交无凭证", ((Map<?, ?>) data.get("rule")).get("ruleName"));
        assertEquals("TRADE_FILL", ((Map<?, ?>) data.get("subject")).get("type"));
        assertEquals("MISSING_AFTER_120000ms", ((Map<?, ?>) data.get("expected")).get("voucherLink"));
        assertNull(data.get("actualImpact"));
        assertNotNull(data.get("potentialImpact"));
        assertEquals("5.00", ((Map<?, ?>) data.get("fees")).get("commission"));
        assertEquals("17.00", ((Map<?, ?>) data.get("fees")).get("total"));
        assertNull(data.get("voucherLink"));
        assertNull(data.get("voucher"));
        Map<String, Object> account = (Map<String, Object>) data.get("account");
        assertEquals("-12.00", ((Map<?, ?>) account.get("observed")).get("cashTotal"));
        assertEquals("-12.00", ((Map<?, ?>) account.get("current")).get("cashTotal"));
        assertNotNull(((Map<?, ?>) account.get("current")).get("readAt"));
        assertEquals("120000.00", ((Map<?, ?>) data.get("fill")).get("amount"));
        assertEquals("100.0000", ((Map<?, ?>) data.get("order")).get("price"));

        List<Map<String, Object>> sourceEvents = (List<Map<String, Object>>) data.get("sourceEvents");
        assertEquals(1, sourceEvents.size());
        Map<String, Object> se = sourceEvents.get(0);
        assertEquals("2026-12-26T13:00:00.000+08:00", se.get("visibleAt"));
        assertNotNull(se.get("occurredAt"));
        assertNotNull(se.get("publishedAt"));
        assertNotNull(se.get("receivedAt"));
        assertEquals(false, se.get("canonicalMissing"));
        assertEquals("FILL-1", ((Map<?, ?>) se.get("data")).get("fillId"));
        assertEquals("{\"eventId\":\"EVT-1\"}", se.get("rawPayload"));
        List<Map<String, Object>> observations = (List<Map<String, Object>>) data.get("observations");
        assertEquals(1, observations.size());
        assertNotNull(observations.get(0).get("detectedAt"));
        assertNotNull(observations.get(0).get("visibleAt"));
        assertNotNull(observations.get(0).get("observed"));
        List<String> missing = (List<String>) data.get("missing");
        assertTrue(missing.contains("voucherLink"));
        assertTrue(missing.contains("consumeLog"));
        assertFalse(missing.contains("order"));
        assertFalse(missing.contains("fill"));
        assertEquals(1, ((List<?>) data.get("dispositions")).size());
        assertEquals(1, ((List<?>) data.get("tradeOpsLog")).size());
        assertEquals(1, ((List<?>) data.get("sourceEvents")).size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void evidenceAsOfHasNoCurrentValuesAndPassesAsOfToQueries() {
        Map<String, Object> alert = AlertFixtures.alert(ID, "NEGATIVE_CASH", "CRITICAL", "OPEN");
        alert.put("accountId", "SIM-001");
        alert.put("orderId", null); alert.put("fillId", null); alert.put("subjectType", "TRADE_ACCOUNT"); alert.put("subjectId", "SIM-001");
        LocalDateTime asOf = LocalDateTime.of(2026, 12, 26, 12, 0);
        Map<String, Object> occurrence = AlertFixtures.occurrence("AOC-1", "EVT-2", asOf.minusMinutes(10));
        occurrence.put("observedJson", "{\"lookups\":[{\"table\":\"trade_account\",\"key\":\"SIM-001\",\"observedAt\":\"2026-12-26T11:50:00.000+08:00\",\"values\":{\"cashTotal\":\"-1.00\"}}]}");
        when(realtimeAlertService.loadAlertForRead(eq(ID), any())).thenReturn(alert);
        when(alertMapper.selectRule("NEGATIVE_CASH", "1.0")).thenReturn(AlertFixtures.rule("NEGATIVE_CASH", "账户现金为负", "CRITICAL", 1));
        when(alertMapper.listOccurrencesAsc(eq(ID), eq(asOf))).thenReturn(List.of(occurrence));
        when(alertMapper.listDispositions(eq(ID), eq(asOf))).thenReturn(List.of());
        when(evidenceMapper.selectSourceEvents(any())).thenReturn(List.of());
        when(evidenceMapper.selectConsumeLog(anyString(), any())).thenReturn(null);
        when(evidenceMapper.selectTradeOutbox(anyString())).thenReturn(null);
        when(evidenceMapper.selectTradeOpsLog(any())).thenReturn(List.of());
        when(evidenceMapper.selectAuditLog(any())).thenReturn(List.of());

        Map<String, Object> data = service.evidence(ID, AlertTime.iso(asOf));
        assertEquals("2026-12-26T12:00:00.000+08:00", data.get("asOf"));
        Map<String, Object> account = (Map<String, Object>) data.get("account");
        assertNotNull(account.get("observed"));
        assertNull(account.get("current"));
        verify(evidenceMapper, never()).selectAccountCurrent(anyString());
        List<Map<String, Object>> sourceEvents = (List<Map<String, Object>>) data.get("sourceEvents");
        assertEquals(1, sourceEvents.size());
        assertEquals(true, sourceEvents.get(0).get("canonicalMissing"));
        assertNull(sourceEvents.get(0).get("publishedAt"));
        assertNull(sourceEvents.get(0).get("rawPayload"));
        assertTrue(((List<String>) data.get("missing")).contains("consumeLog"));
        verify(alertMapper).listOccurrencesAsc(ID, asOf);
        verify(alertMapper).listDispositions(ID, asOf);
    }

    @Test
    @SuppressWarnings("unchecked")
    void missingCanonicalEventIsNotFabricated() {
        Map<String, Object> alert = AlertFixtures.alert(ID, "BIG_AMOUNT", "MEDIUM", "OPEN");
        alert.put("orderId", null); alert.put("fillId", null); alert.put("accountId", null);
        Map<String, Object> occurrence = AlertFixtures.occurrence("AOC-1", "EVT-MISSING", LocalDateTime.of(2026, 12, 26, 13, 0));
        occurrence.put("sourceEventIds", null);
        when(realtimeAlertService.loadAlertForRead(eq(ID), any())).thenReturn(alert);
        when(alertMapper.selectRule("BIG_AMOUNT", "1.0")).thenReturn(AlertFixtures.rule("BIG_AMOUNT", "大额成交", "MEDIUM", 0));
        when(alertMapper.listOccurrencesAsc(eq(ID), any())).thenReturn(List.of(occurrence));
        when(alertMapper.listDispositions(eq(ID), any())).thenReturn(List.of());
        when(evidenceMapper.selectSourceEvents(any())).thenReturn(new ArrayList<>());
        when(evidenceMapper.selectConsumeLog(eq("EVT-MISSING"), any())).thenReturn(null);
        when(evidenceMapper.selectTradeOutbox("EVT-MISSING")).thenReturn(null);
        when(evidenceMapper.selectTradeOpsLog(any())).thenReturn(List.of());
        when(evidenceMapper.selectAuditLog(any())).thenReturn(List.of());
        Map<String, Object> data = service.evidence(ID, null);
        Map<String, Object> se = ((List<Map<String, Object>>) data.get("sourceEvents")).get(0);
        assertEquals("EVT-MISSING", se.get("eventId"));
        assertEquals(true, se.get("canonicalMissing"));
        assertNull(se.get("occurredAt"));
        assertNull(se.get("publishedAt"));
        assertNull(se.get("receivedAt"));
        assertNull(se.get("visibleAt"));
        assertNull(se.get("rawPayload"));
        assertNull(se.get("data"));
        assertTrue(((List<String>) data.get("missing")).contains("consumeLog"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void evidenceAsOfReturnsNoCurrentBusinessNodesAndUsesAsOfOccurrenceProjection() {
        Map<String, Object> alert = AlertFixtures.alert(ID, "ORDER_FILL_CHAIN_INVALID", "HIGH", "OPEN");
        alert.put("dataCutoff", LocalDateTime.of(2026, 12, 26, 23, 24, 40));
        alert.put("evidenceAsOf", LocalDateTime.of(2026, 12, 26, 23, 24, 40));
        alert.put("summary", "FUTURE");
        alert.put("expectedJson", "{\"future\":true}");
        alert.put("actualJson", "{\"futureActual\":true}");
        alert.put("actualImpactJson", "{\"amount\":\"999\"}");
        alert.put("potentialImpactJson", "{\"amount\":\"999\"}");
        LocalDateTime asOf = LocalDateTime.of(2026, 12, 26, 23, 20, 0);
        LocalDateTime detected = LocalDateTime.of(2026, 12, 26, 23, 19, 41, 50_000_000);
        LocalDateTime visible = LocalDateTime.of(2026, 12, 26, 23, 19, 41, 100_000_000);
        Map<String, Object> occ = AlertFixtures.occurrence("AOC-1", "EVT-1", visible);
        occ.put("detectedAt", detected);
        occ.put("occurredAt", LocalDateTime.of(2026, 12, 26, 23, 19, 40));
        occ.put("observedJson", "{\"expected\":null,\"actual\":{\"amount\":\"1200000.00\",\"reasonCodes\":[\"ORDER_NOT_FOUND\"]},\"lookups\":[{\"table\":\"trade_account\",\"key\":\"SIM-001\",\"observedAt\":\"2026-12-26T23:19:41.050+08:00\",\"values\":{\"cashTotal\":\"-12.00\"}}]}");
        when(realtimeAlertService.loadAlertForRead(eq(ID), eq(asOf))).thenReturn(alert);
        when(alertMapper.selectRule("ORDER_FILL_CHAIN_INVALID", "1.0"))
                .thenReturn(AlertFixtures.rule("ORDER_FILL_CHAIN_INVALID", "委托-成交链路不一致", "HIGH", 1));
        when(alertMapper.listOccurrencesAsc(ID, asOf)).thenReturn(List.of(occ));
        when(alertMapper.listDispositions(ID, asOf)).thenReturn(List.of());
        when(evidenceMapper.selectSourceEvents(any())).thenReturn(List.of(maps(
                "eventId", "EVT-1", "eventType", "ORDER_FILLED", "source", "trade-service",
                "schemaVersion", "1.0", "occurredAt", LocalDateTime.of(2026, 12, 26, 23, 19, 40),
                "publishedAt", detected, "receivedAt", visible, "visibleAt", visible,
                "topic", "trade-events", "partitionNo", 0, "kafkaOffset", 1L,
                "rawPayload", "{}",
                "dataJson", "{\"fillId\":\"FILL-1\",\"orderId\":\"ORD-1\",\"commission\":\"5.00\",\"stampDuty\":\"0.00\",\"transferFee\":\"12.00\"}")));

        Map<String, Object> data = service.evidence(ID, AlertTime.iso(asOf));
        assertNull(data.get("order"));
        assertNull(data.get("fill"));
        assertNull(data.get("voucherLink"));
        assertNull(data.get("voucher"));
        assertTrue(((List<?>) data.get("relatedEntries")).isEmpty());
        assertNull(data.get("consumeLog"));
        assertNull(data.get("outbox"));
        assertTrue(((List<?>) data.get("tradeOpsLog")).isEmpty());
        assertTrue(((List<?>) data.get("auditLog")).isEmpty());
        assertEquals("17.00", ((Map<?, ?>) data.get("fees")).get("total"));
        Map<String, Object> account = (Map<String, Object>) data.get("account");
        assertNotNull(account.get("observed"));
        assertNull(account.get("current"));
        assertEquals("2026-12-26T23:19:41.050+08:00", data.get("dataCutoff"));
        assertEquals("2026-12-26T23:19:41.050+08:00", data.get("evidenceAsOf"));
        assertNull(data.get("expected"));
        assertEquals("1200000.00", ((Map<?, ?>) data.get("actual")).get("amount"));
        assertNull(data.get("actualImpact"));
        assertNull(data.get("potentialImpact"));
        List<String> missing = (List<String>) data.get("missing");
        assertTrue(missing.contains("order"));
        assertTrue(missing.contains("fill"));
        assertTrue(missing.contains("voucherLink"));
        assertTrue(missing.contains("consumeLog"));

        verify(evidenceMapper, never()).selectOrder(anyString());
        verify(evidenceMapper, never()).selectFill(anyString());
        verify(evidenceMapper, never()).selectVoucherLink(anyString());
        verify(evidenceMapper, never()).selectVoucher(anyString());
        verify(evidenceMapper, never()).selectEntriesByVoucherNo(anyString(), any());
        verify(evidenceMapper, never()).selectAccountCurrent(anyString());
        verify(evidenceMapper, never()).selectConsumeLog(any(), any());
        verify(evidenceMapper, never()).selectTradeOutbox(anyString());
        verify(evidenceMapper, never()).selectTradeOpsLog(any());
        verify(evidenceMapper, never()).selectAuditLog(any());
    }
}
