package com.hakira.ledger.quant.market.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.alert.mapper.AlertMapper;
import com.hakira.ledger.quant.market.mapper.MarketQuoteMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** PHASE3-04 B2 MarketAlertEvidenceService：asOf 不返回 current、quotes snapshot/canonical（visible_at≤asOf）、scopeAtEval。 */
class MarketAlertEvidenceServiceTest extends SurefireWarmupBase {
    private static final String ID = "ALT-MKT-1";
    private static final String ROLES = "ALERT_VIEW";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 27, 10, 0, 0);
    private AlertMapper alertMapper;
    private MarketQuoteMapper quoteMapper;
    private MarketWatchlistService watchlistService;
    private MarketAlertEvidenceService service;

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static Map<String, Object> alert() {
        return row("alertId", ID, "ruleCode", "QUOTE_DAILY_MOVE", "ruleVersion", "1.0", "ruleName", "x",
                "family", "MARKET_QUOTE", "severity", "MEDIUM", "code", "600000",
                "createdAt", LocalDateTime.of(2026, 12, 27, 9, 0),
                "dataCutoff", LocalDateTime.of(2026, 12, 27, 10, 0),
                "evidenceAsOf", LocalDateTime.of(2026, 12, 27, 10, 0));
    }

    private static Map<String, Object> rule(String family) {
        return row("ruleCode", "QUOTE_DAILY_MOVE", "ruleVersion", "1.0", "ruleName", "日内大幅波动",
                "family", family, "severity", "MEDIUM", "paramsJson", "{\"changePctAbsGte\":\"5.0\"}");
    }

    private static Map<String, Object> occ(String eventId, LocalDateTime visible) {
        return row("occurrenceId", "AOC-1", "alertId", ID, "ruleCode", "QUOTE_DAILY_MOVE", "ruleVersion", "1.0",
                "dedupeKey", "QUOTE_DAILY_MOVE@1.0|SECURITY:600000", "occurrenceKey", "QUOTE_DAILY_MOVE@1.0|QB:2026-12-27:600000",
                "eventId", eventId, "occurredAt", visible.minusMinutes(1), "publishedAt", visible.minusSeconds(2),
                "receivedAt", visible.minusSeconds(1), "detectedAt", visible.minusSeconds(1), "visibleAt", visible,
                "windowStart", null, "windowEnd", null, "isReplay", 0, "lateArrival", 0,
                "observedJson", "{\"quote\":{\"code\":\"600000\"},\"scope\":{\"inScope\":true},\"positions\":[{\"accountId\":\"SIM-001\",\"qtyTotal\":600}],\"threshold\":{\"changePctAbsGte\":\"5.0\"}}");
    }

    private static Map<String, Object> snapshot() {
        return row("eventId", "MQ-1", "code", "600000", "tradeDate", LocalDate.of(2026, 12, 27),
                "price", new BigDecimal("10.9000"), "prevClose", new BigDecimal("10.8100"),
                "changePct", new BigDecimal("0.8300"), "volume", 100L, "amount", new BigDecimal("100.00"),
                "high", new BigDecimal("11.00"), "low", new BigDecimal("10.81"), "limitUp", new BigDecimal("11.89"),
                "limitDown", new BigDecimal("9.73"), "halted", null, "quoteTime", LocalDateTime.of(2026, 12, 27, 9, 40),
                "fetchedAt", LocalDateTime.of(2026, 12, 27, 9, 40, 1), "source", "EASTMONEY_PUSH2", "isPoc", 1,
                "stale", 0, "staleReason", null, "receivedAt", LocalDateTime.of(2026, 12, 27, 9, 40, 1),
                "visibleAt", LocalDateTime.of(2026, 12, 27, 9, 40, 2), "isReplay", 0);
    }

    private static Map<String, Object> canonical(LocalDateTime visibleAt) {
        return row("eventId", "MQ-1", "eventType", "MARKET.QUOTE_SNAPSHOT", "source", "market-collector",
                "occurredAt", visibleAt.minusSeconds(1), "receivedAt", visibleAt, "visibleAt", visibleAt,
                "topic", "market-quote", "partitionNo", 0, "kafkaOffset", 9L);
    }

    @BeforeEach
    void setUp() {
        alertMapper = mock(AlertMapper.class);
        quoteMapper = mock(MarketQuoteMapper.class);
        watchlistService = mock(MarketWatchlistService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-27T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new MarketAlertEvidenceService(alertMapper, quoteMapper, watchlistService, new ObjectMapper(), clock);
        when(alertMapper.selectAlert(ID)).thenReturn(alert());
        when(alertMapper.selectRule("QUOTE_DAILY_MOVE", "1.0")).thenReturn(rule("MARKET_QUOTE"));
        when(alertMapper.listDispositions(eq(ID), any())).thenReturn(List.of());
        when(alertMapper.listSuppressions(eq(ID), any())).thenReturn(List.of());
    }

    @SuppressWarnings("unchecked")
    @Test
    void asOfDoesNotLeakCurrentAndTreatsCanonicalVisibleAfterAsOfAsMissing() {
        LocalDateTime asOf = LocalDateTime.of(2026, 12, 27, 9, 30, 0);
        when(alertMapper.listOccurrences(eq(ID), anyInt(), eq(asOf)))
                .thenReturn(List.of(occ("MQ-1", LocalDateTime.of(2026, 12, 27, 9, 21, 0))));
        when(quoteMapper.selectSnapshotByEventId("MQ-1", asOf)).thenReturn(null);
        when(quoteMapper.selectCanonicalEvent("MQ-1")).thenReturn(canonical(LocalDateTime.of(2026, 12, 27, 9, 40, 2)));
        when(alertMapper.occurrenceAgg(ID, asOf)).thenReturn(row("maxDetectedAt", LocalDateTime.of(2026, 12, 27, 9, 20, 59)));

        Map<String, Object> data = service.evidence(ID, "2026-12-27T09:30:00+08:00", 20, ROLES);
        assertNull(data.get("current"));
        verify(watchlistService, never()).currentContext(any());
        assertEquals("2026-12-27T09:20:59.000+08:00", data.get("dataAsOf"));
        assertEquals("2026-12-27T09:20:59.000+08:00", data.get("evidenceAsOf"));
        assertEquals("2026-12-27T09:30:00.000+08:00", data.get("asOf"));
        assertEquals("MARKET_QUOTE", data.get("family"));
        assertEquals(false, data.get("shared"));
        assertNotNull(data.get("scopeAtEval"));
        assertEquals(1, ((List<?>) data.get("positionsAtEval")).size());
        List<Map<String, Object>> quotes = (List<Map<String, Object>>) data.get("quotes");
        assertEquals(1, quotes.size());
        assertNull(quotes.get(0).get("snapshot"));
        assertNull(quotes.get(0).get("canonical"));
        assertEquals(true, quotes.get(0).get("canonicalMissing"));
        assertTrue(((List<String>) quotes.get(0).get("missing")).containsAll(List.of("snapshot", "canonical")));
        List<String> missing = (List<String>) data.get("missing");
        assertTrue(missing.contains("snapshot"));
        assertTrue(missing.contains("canonical"));
        List<Map<String, Object>> occs = (List<Map<String, Object>>) data.get("occurrences");
        assertEquals(1, occs.size());
        assertNotNull(occs.get(0).get("observed"));
        assertEquals("2026-12-27T09:21:00.000+08:00", occs.get(0).get("visibleAt"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void currentEvidenceIncludesSnapshotCanonicalAndCurrentContext() {
        when(alertMapper.listOccurrences(eq(ID), anyInt(), eq(null)))
                .thenReturn(List.of(occ("MQ-1", LocalDateTime.of(2026, 12, 27, 9, 40, 3))));
        when(quoteMapper.selectSnapshotByEventId("MQ-1", null)).thenReturn(snapshot());
        when(quoteMapper.selectCanonicalEvent("MQ-1")).thenReturn(canonical(LocalDateTime.of(2026, 12, 27, 9, 40, 2)));
        when(watchlistService.currentContext("600000")).thenReturn(row("holdings", List.of(), "manual", null,
                "thresholds", row("changePctAbsGte", "5.0")));
        Map<String, Object> data = service.evidence(ID, null, 20, ROLES);
        assertNotNull(data.get("current"));
        assertEquals("2026-12-27T10:00:00.000+08:00", data.get("dataAsOf"));
        Map<String, Object> q = ((List<Map<String, Object>>) data.get("quotes")).get(0);
        assertEquals("10.9000", ((Map<?, ?>) q.get("snapshot")).get("price"));
        assertEquals(false, q.get("canonicalMissing"));
        Map<String, Object> c = (Map<String, Object>) q.get("canonical");
        assertEquals("MARKET.QUOTE_SNAPSHOT", c.get("type"));
        assertEquals(9L, c.get("offset"));
        assertTrue(((List<String>) q.get("missing")).isEmpty());
        assertEquals("日内大幅波动", ((Map<?, ?>) data.get("rule")).get("ruleName"));
    }

    @Test
    void nonMarketRuleOrMissingAlertOrMissingPermissionIsRejected() {
        when(alertMapper.selectRule("QUOTE_DAILY_MOVE", "1.0")).thenReturn(rule("TRADE_FLOW"));
        BizException wrong = assertThrows(BizException.class, () -> service.evidence(ID, null, 20, ROLES));
        assertTrue(wrong.getMessage().contains("该告警不是行情异动告警"));
        when(alertMapper.selectAlert("ALT-none")).thenReturn(null);
        BizException nf = assertThrows(BizException.class, () -> service.evidence("ALT-none", null, 20, ROLES));
        assertTrue(nf.getMessage().contains("告警不存在: ALT-none"));
        when(alertMapper.selectRule("QUOTE_DAILY_MOVE", "1.0")).thenReturn(rule("MARKET_QUOTE"));
        assertThrows(BizException.class, () -> service.evidence(ID, null, 20, "QUANT_VIEW"));
        assertThrows(BizException.class, () -> service.evidence(ID, null, 0, ROLES));
        assertThrows(BizException.class, () -> service.evidence(ID, "2099-01-01T00:00:00+08:00", 20, ROLES));
    }
}
