package com.hakira.ledger.quant.alert.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.alert.AlertFixtures;
import com.hakira.ledger.quant.alert.mapper.AlertLegacyMapper;
import com.hakira.ledger.quant.alert.mapper.AlertMapper;
import com.hakira.ledger.quant.alert.support.AlertTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** PHASE3-03 B1 统一告警视图：三源映射、superseded、has_live_occurrence 可见性、排序、真实 total、asOf。 */
class UnifiedAlertViewTest extends SurefireWarmupBase {

    private AlertMapper alertMapper;
    private AlertLegacyMapper legacyMapper;
    private RealtimeAlertService service;
    private final ObjectMapper om = new ObjectMapper();

    @BeforeEach
    void setUp() {
        alertMapper = mock(AlertMapper.class);
        legacyMapper = mock(AlertLegacyMapper.class);
        service = new RealtimeAlertService(alertMapper, new AlertLegacyViewService(legacyMapper, om), om);
        when(alertMapper.listRules()).thenReturn(List.of());
        when(alertMapper.listRealtimeAlerts(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(List.of());
        when(legacyMapper.supersededRuleCodes()).thenReturn(List.of());
        when(legacyMapper.listAuditFindings()).thenReturn(List.of());
        when(legacyMapper.listRiskAlerts()).thenReturn(List.of());
        when(legacyMapper.countAuditFindingsOpen(any(), any())).thenReturn(0L);
        when(legacyMapper.countRiskAlertsOpen(any())).thenReturn(0L);
        when(legacyMapper.countSupersededFindings(any(), any())).thenReturn(0L);
    }

    private static Map<String, String> params(String... kv) {
        Map<String, String> q = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) q.put(kv[i], kv[i + 1]);
        return q;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(Map<String, Object> data) {
        return (List<Map<String, Object>>) data.get("items");
    }

    private static List<Map<String, Object>> keys(List<Map<String, Object>> list, String key) {
        return list.stream().map(m -> { Map<String, Object> x = new LinkedHashMap<>(); x.put(key, m.get(key)); return x; }).toList();
    }

    private void stubThreeSources() {
        when(alertMapper.listRules()).thenReturn(List.of(AlertFixtures.rule("BIG_AMOUNT", "大额成交", "MEDIUM", 0)));
        Map<String, Object> rt = AlertFixtures.alert("ALT-1", "BIG_AMOUNT", "MEDIUM", "OPEN");
        rt.put("occurrenceCount", 2);
        rt.put("lastSeenAt", LocalDateTime.of(2026, 12, 26, 11, 0));
        rt.put("firstSeenAt", LocalDateTime.of(2026, 12, 26, 10, 0));
        when(alertMapper.listRealtimeAlerts(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(List.of(rt));
        when(legacyMapper.supersededRuleCodes()).thenReturn(List.of(AlertFixtures.row("legacyRuleCode", "STREAM-001")));
        LocalDateTime base = LocalDateTime.of(2026, 12, 26, 10, 0);
        Map<String, Object> st1 = AlertFixtures.row("findingId", "ST-1", "ruleCode", "STREAM-001",
                "ruleName", "高危操作实时审计", "severity", "HIGH", "entityType", "JOURNAL_ENTRY",
                "entityId", "E-1", "detail", "detail-1", "status", "OPEN", "firstSeen", base,
                "lastSeen", base.plusMinutes(5), "ackBy", null, "ackTime", null, "ackNote", null);
        Map<String, Object> st2 = AlertFixtures.row("findingId", "ST-2", "ruleCode", "CROSS_PERIOD",
                "ruleName", "成交与凭证跨期", "severity", "MEDIUM", "entityType", "TRADE_FILL",
                "entityId", "FILL-OLD-1", "detail", "跨期", "status", "ACK", "firstSeen", base.plusMinutes(10),
                "lastSeen", base.plusMinutes(20), "ackBy", "bob", "ackTime", base.plusMinutes(21), "ackNote", "已看");
        when(legacyMapper.listAuditFindings()).thenReturn(List.of(st1, st2));
        Map<String, Object> ra1 = AlertFixtures.row("alertId", "RA-1", "portfolioId", "PF-001",
                "accountId", "SIM-001", "code", "600000", "ruleType", "STOP_LOSS", "severity", "HIGH",
                "status", "OPEN", "message", "止损触发", "metricValue", new BigDecimal("0.05"),
                "limitValue", new BigDecimal("0.10"), "tradeDate", LocalDate.of(2026, 12, 26),
                "createdAt", base.plusMinutes(30), "ackedAt", null, "ackedBy", null);
        when(legacyMapper.listRiskAlerts()).thenReturn(List.of(ra1));
    }

    @Test
    void unifiedListMapsThreeSourcesSortsAndReturnsRealTotal() {
        stubThreeSources();
        Map<String, Object> data = service.list(params(), "ALERT_VIEW,ALERT_DISPOSE", "alice");
        assertEquals(3, data.get("total"));
        List<Map<String, Object>> its = items(data);
        assertEquals("LEGACY_RISK:RA-1", its.get(0).get("alertKey"));
        assertEquals("ALT-1", its.get(1).get("alertKey"));
        assertEquals("LEGACY_AUDIT:ST-2", its.get(2).get("alertKey"));
        Map<String, Object> rt = its.get(1);
        assertEquals("REALTIME", rt.get("source"));
        assertEquals("大额成交", rt.get("ruleName"));
        assertEquals("TRADE_FLOW", rt.get("family"));
        assertEquals("OPEN", rt.get("status"));
        assertEquals(2, rt.get("occurrenceCount"));
        assertEquals(1, rt.get("repeatCount"));
        assertTrue(((List<?>) rt.get("allowedActions")).contains("ACKNOWLEDGE"));
        assertEquals(false, rt.get("legacyReadOnly"));
        assertNull(rt.get("legacy"));
        Map<String, Object> audit = its.get(2);
        assertEquals("LEGACY_AUDIT_FINDING", audit.get("source"));
        assertEquals("ACKNOWLEDGED", audit.get("status"));
        assertEquals("ACK", audit.get("rawStatus"));
        assertEquals("FILL-OLD-1", audit.get("fillId"));
        assertNull(audit.get("occurrenceCount"));
        assertNull(audit.get("repeatCount"));
        assertNull(audit.get("owner"));
        assertNull(audit.get("dueAt"));
        assertNull(audit.get("lastEventAt"));
        assertEquals(true, audit.get("legacyReadOnly"));
        assertEquals(true, ((List<?>) audit.get("allowedActions")).isEmpty());
        Map<String, Object> risk = its.get(0);
        assertEquals("LEGACY_RISK_ALERT", risk.get("source"));
        assertEquals("止损：600000", risk.get("title"));
        assertEquals("PORTFOLIO", risk.get("subjectType"));
        assertEquals("PF-001", risk.get("subjectId"));
        assertNull(risk.get("expected"));
        assertEquals("0.05", ((Map<?, ?>) risk.get("actual")).get("metricValue"));
        assertNull(risk.get("lastSeenAt"));
        assertEquals("2026-12-26T10:30:00.000+08:00", risk.get("firstSeenAt"));
        assertEquals(false, risk.get("legacyAsOfLimited"));

        Map<String, Object> withSup = service.list(params("includeSuperseded", "true"), "ALERT_VIEW", "alice");
        assertEquals(4, withSup.get("total"));
        Map<String, Object> st1 = items(withSup).stream().filter(m -> "LEGACY_AUDIT:ST-1".equals(m.get("alertKey"))).findFirst().orElseThrow();
        assertEquals(true, st1.get("superseded"));
    }

    @Test
    void sourceStatusSeverityTimeAndPagingFiltersApply() {
        stubThreeSources();
        assertEquals(2, service.list(params("source", "LEGACY_AUDIT_FINDING"), "ALERT_VIEW", "alice").get("total"));
        assertEquals(1, service.list(params("source", "LEGACY_RISK_ALERT"), "ALERT_VIEW", "alice").get("total"));
        assertEquals(1, service.list(params("status", "ACKNOWLEDGED"), "ALERT_VIEW", "alice").get("total"));
        assertEquals(0, service.list(params("severity", "LOW"), "ALERT_VIEW", "alice").get("total"));
        assertEquals(1, service.list(params("severity", "HIGH"), "ALERT_VIEW", "alice").get("total"));
        assertEquals(1, service.list(params("from", "2026-12-26T10:15:00+08:00"), "ALERT_VIEW", "alice").get("total"));
        assertEquals(2, service.list(params("to", "2026-12-26T10:15:00+08:00"), "ALERT_VIEW", "alice").get("total"));
        Map<String, Object> paged = service.list(params("limit", "1", "offset", "1"), "ALERT_VIEW", "alice");
        assertEquals(3, paged.get("total"));
        assertEquals(1, items(paged).size());
        assertEquals("ALT-1", items(paged).get(0).get("alertKey"));
        assertEquals(1, service.list(params("ruleCode", "CROSS_PERIOD"), "ALERT_VIEW", "alice").get("total"));
        assertThrows(BizException.class, () -> service.list(params("limit", "0"), "ALERT_VIEW", "alice"));
        assertThrows(BizException.class, () -> service.list(params("limit", "101"), "ALERT_VIEW", "alice"));
        assertThrows(BizException.class, () -> service.list(params("offset", "-1"), "ALERT_VIEW", "alice"));
        assertThrows(BizException.class, () -> service.list(params("source", "NOPE"), "ALERT_VIEW", "alice"));
        assertThrows(BizException.class, () -> service.list(params("status", "NOPE"), "ALERT_VIEW", "alice"));
        assertThrows(BizException.class, () -> service.list(params("overdue", "maybe"), "ALERT_VIEW", "alice"));
    }

    @Test
    void defaultVisibilityUsesHasLiveOccurrenceNotOrigin() {
        Map<String, Object> a = AlertFixtures.alert("ALT-A", "BIG_AMOUNT", "MEDIUM", "OPEN");
        a.put("origin", "REPLAY"); a.put("hasLiveOccurrence", 1);
        Map<String, Object> b = AlertFixtures.alert("ALT-B", "BIG_AMOUNT", "MEDIUM", "OPEN");
        b.put("origin", "REPLAY"); b.put("hasLiveOccurrence", 0);
        when(alertMapper.listRealtimeAlerts(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(List.of(a, b));
        Map<String, Object> def = service.list(params("source", "REALTIME"), "ALERT_VIEW", "alice");
        assertEquals(1, def.get("total"));
        assertEquals("ALT-A", items(def).get(0).get("alertId"));
        assertEquals(true, items(def).get(0).get("hasLiveOccurrence"));
        Map<String, Object> withReplay = service.list(params("source", "REALTIME", "includeReplay", "true"), "ALERT_VIEW", "alice");
        assertEquals(2, withReplay.get("total"));
        Map<String, Object> originFiltered = service.list(params("source", "REALTIME", "origin", "REPLAY", "includeReplay", "true"), "ALERT_VIEW", "alice");
        assertEquals(2, originFiltered.get("total"));
        Map<String, Object> originLive = service.list(params("source", "REALTIME", "origin", "LIVE"), "ALERT_VIEW", "alice");
        assertEquals(0, originLive.get("total"));
        Map<String, Object> replayOnly = service.list(params("source", "REALTIME", "origin", "REPLAY"), "ALERT_VIEW", "alice");
        assertEquals(1, replayOnly.get("total"));
        assertEquals("ALT-A", items(replayOnly).get(0).get("alertId"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void asOfListReplaysStateCountsOccurrencesByVisibleAtAndAppliesFiltersAfterReplay() {
        Map<String, Object> alert = AlertFixtures.alert("ALT-ASOF", "BIG_AMOUNT", "MEDIUM", "RESOLVED");
        alert.put("createdAt", LocalDateTime.of(2026, 12, 26, 10, 0));
        when(alertMapper.listRealtimeAlerts(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(List.of(alert));
        Map<String, Object> stateRow = new HashMap<>();
        stateRow.put("alertId", "ALT-ASOF");
        stateRow.put("stateAfterJson", "{\"status\":\"ACKNOWLEDGED\",\"owner\":\"alice\",\"dueAt\":\"2026-12-26T11:00:00.000+08:00\",\"escalated\":false,\"reopenCount\":0,\"pendingReview\":null,\"closed\":null,\"suppressedUntil\":null}");
        when(alertMapper.latestStatesAsOf(any())).thenReturn(List.of(stateRow));
        Map<String, Object> agg = new HashMap<>();
        agg.put("alertId", "ALT-ASOF"); agg.put("cnt", 2L);
        agg.put("lastSeenAt", LocalDateTime.of(2026, 12, 26, 11, 0));
        agg.put("maxDetectedAt", LocalDateTime.of(2026, 12, 26, 10, 59));
        when(alertMapper.occurrenceAggAsOf(any())).thenReturn(List.of(agg));
        when(alertMapper.liveAlertIdsAsOf(any())).thenReturn(List.of(AlertFixtures.row("alertId", "ALT-ASOF")));
        Map<String, Object> latestOcc = new HashMap<>();
        latestOcc.put("alertId", "ALT-ASOF");
        latestOcc.put("observedJson", "{\"expected\":{\"threshold\":\"1000000\"},\"actual\":{\"amount\":\"1200000.00\"}}");
        when(alertMapper.latestOccurrencesAsOf(any())).thenReturn(List.of(latestOcc));
        String asOf = "2026-12-26T12:00:00+08:00";
        Map<String, Object> data = service.list(params("source", "REALTIME", "asOf", asOf), "ALERT_VIEW,ALERT_DISPOSE", "alice");
        assertEquals(1, data.get("total"));
        Map<String, Object> item = items(data).get(0);
        assertEquals("ACKNOWLEDGED", item.get("status"));
        assertEquals("alice", item.get("owner"));
        assertEquals("2026-12-26T11:00:00.000+08:00", item.get("lastSeenAt"));
        assertEquals(2, item.get("occurrenceCount"));
        assertEquals(1, item.get("repeatCount"));
        assertEquals(true, item.get("overdue"));
        assertEquals(true, ((List<?>) item.get("allowedActions")).isEmpty());
        assertNull(item.get("summary"));
        assertNull(item.get("actualImpact"));
        assertEquals("2026-12-26T10:59:00.000+08:00", item.get("dataAsOf"));
        assertEquals("1200000.00", ((Map<?, ?>) item.get("actual")).get("amount"));
        assertEquals("1000000", ((Map<?, ?>) item.get("expected")).get("threshold"));
        assertEquals("2026-12-26T12:00:00.000+08:00", data.get("asOf"));
        assertEquals(0, service.list(params("source", "REALTIME", "asOf", asOf, "status", "OPEN"), "ALERT_VIEW", "alice").get("total"));
        assertEquals(1, service.list(params("source", "REALTIME", "asOf", asOf, "status", "ACKNOWLEDGED", "overdue", "true"), "ALERT_VIEW", "alice").get("total"));
        assertEquals(0, service.list(params("source", "REALTIME", "asOf", asOf, "overdue", "false"), "ALERT_VIEW", "alice").get("total"));
        when(alertMapper.liveAlertIdsAsOf(any())).thenReturn(List.of());
        assertEquals(0, service.list(params("source", "REALTIME", "asOf", asOf), "ALERT_VIEW", "alice").get("total"));
        assertEquals(1, service.list(params("source", "REALTIME", "asOf", asOf, "includeReplay", "true"), "ALERT_VIEW", "alice").get("total"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void summaryCountsActiveBySeverityReplayExcludedAndLegacy() {
        Map<String, Object> a = AlertFixtures.alert("ALT-A", "BIG_AMOUNT", "HIGH", "OPEN");
        a.put("dueAt", LocalDateTime.of(2020, 1, 1, 0, 0));
        a.put("firstSeenAt", LocalDateTime.of(2026, 12, 26, 9, 0));
        Map<String, Object> b = AlertFixtures.alert("ALT-B", "BIG_AMOUNT", "HIGH", "OPEN");
        b.put("hasLiveOccurrence", 0);
        Map<String, Object> c = AlertFixtures.alert("ALT-C", "BIG_AMOUNT", "MEDIUM", "RESOLVED");
        Map<String, Object> d = AlertFixtures.alert("ALT-D", "BIG_AMOUNT", "CRITICAL", "OVERRIDDEN");
        when(alertMapper.listRules()).thenReturn(List.of(AlertFixtures.rule("BIG_AMOUNT", "大额成交", "HIGH", 0)));
        when(alertMapper.listRealtimeAlerts(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(List.of(a, b, c, d));
        when(alertMapper.acknowledgedAlertIds(any())).thenReturn(List.of(AlertFixtures.row("alertId", "ALT-A")));
        when(legacyMapper.countAuditFindingsOpen(any(), any())).thenReturn(4L);
        when(legacyMapper.countRiskAlertsOpen(any())).thenReturn(2L);
        when(legacyMapper.countSupersededFindings(any(), any())).thenReturn(3L);
        Map<String, Object> data = service.summary(null, null);
        Map<String, Object> rt = (Map<String, Object>) data.get("realtime");
        assertEquals(1, rt.get("active"));
        assertEquals(1, rt.get("open"));
        assertEquals(0, rt.get("unacknowledged"));
        assertEquals(1, rt.get("overdue"));
        assertEquals(1, rt.get("resolved"));
        assertEquals(1, rt.get("overridden"));
        assertEquals(1, rt.get("replayExcluded"));
        Map<String, Object> sev = (Map<String, Object>) rt.get("bySeverity");
        assertEquals(1, sev.get("HIGH"));
        assertEquals(0, sev.get("MEDIUM"));
        assertEquals(4L, ((Map<String, Object>) data.get("legacy")).get("auditFindingOpen"));
        assertEquals(2L, ((Map<String, Object>) data.get("legacy")).get("riskAlertOpen"));
        assertEquals(3L, ((Map<String, Object>) data.get("legacy")).get("supersededExcluded"));
        List<Map<String, Object>> byRule = (List<Map<String, Object>>) data.get("byRule");
        assertEquals(1, byRule.size());
        assertEquals("BIG_AMOUNT", byRule.get(0).get("ruleCode"));
        assertEquals(1, byRule.get(0).get("active"));
        assertEquals(1, byRule.get(0).get("overdue"));
        List<Map<String, Object>> oldest = (List<Map<String, Object>>) data.get("oldestUnhandled");
        assertEquals(1, oldest.size());
        assertEquals("ALT-A", oldest.get(0).get("alertKey"));
        assertEquals(true, oldest.get(0).get("overdue"));
        assertNull(data.get("asOf"));

        Map<String, Object> withReplay = service.summary(null, "true");
        Map<String, Object> rt2 = (Map<String, Object>) withReplay.get("realtime");
        assertEquals(2, rt2.get("active"));
        assertEquals(1, rt2.get("unacknowledged"));
        assertEquals(1, rt2.get("replayExcluded"));
        assertEquals(2, ((Map<String, Object>) rt2.get("bySeverity")).get("HIGH"));
        assertThrows(BizException.class, () -> service.summary(null, "maybe"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void summaryAsOfUsesReplayedStateAndVisibleOccurrenceWindow() {
        Map<String, Object> a = AlertFixtures.alert("ALT-A", "BIG_AMOUNT", "HIGH", "RESOLVED");
        a.put("createdAt", LocalDateTime.of(2026, 12, 26, 10, 0));
        when(alertMapper.listRules()).thenReturn(List.of(AlertFixtures.rule("BIG_AMOUNT", "大额成交", "HIGH", 0)));
        when(alertMapper.listRealtimeAlerts(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(List.of(a));
        when(alertMapper.latestStatesAsOf(any())).thenReturn(List.of(AlertFixtures.row("alertId", "ALT-A",
                "stateAfterJson", "{\"status\":\"OPEN\",\"owner\":null,\"escalated\":false,\"reopenCount\":0}")));
        when(alertMapper.occurrenceAggAsOf(any())).thenReturn(List.of());
        when(alertMapper.liveAlertIdsAsOf(any())).thenReturn(List.of(AlertFixtures.row("alertId", "ALT-A")));
        when(alertMapper.acknowledgedAlertIds(any())).thenReturn(List.of());
        Map<String, Object> data = service.summary("2026-12-26T12:00:00+08:00", null);
        assertEquals("2026-12-26T12:00:00.000+08:00", data.get("asOf"));
        Map<String, Object> rt = (Map<String, Object>) data.get("realtime");
        assertEquals(1, rt.get("active"));
        assertEquals(1, rt.get("open"));
        assertEquals(1, rt.get("unacknowledged"));
        assertEquals(0, rt.get("resolved"));
        assertEquals(0, rt.get("escalated"));
    }

    @Test
    void replayAlertWhoseLiveDuplicateWasNotInsertedStaysHiddenByNewRule() {
        // B3 新口径：只有成功插入的 is_replay=0 occurrence 才计入 has_live_occurrence；
        // REPLAY 告警收到 LIVE duplicate-key（0 行）后 has_live_occurrence 仍为 0 → 默认视图与 asOf 均隐藏，includeReplay 可见。
        Map<String, Object> alert = AlertFixtures.alert("ALT-REPLAY", "BIG_AMOUNT", "MEDIUM", "OPEN");
        alert.put("origin", "REPLAY");
        alert.put("hasLiveOccurrence", 0);
        alert.put("createdAt", LocalDateTime.of(2026, 12, 26, 10, 0));
        when(alertMapper.listRealtimeAlerts(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(List.of(alert));
        assertEquals(0, service.list(params("source", "REALTIME"), "ALERT_VIEW", "alice").get("total"));
        assertEquals(1, service.list(params("source", "REALTIME", "includeReplay", "true"), "ALERT_VIEW", "alice").get("total"));

        when(alertMapper.latestStatesAsOf(any())).thenReturn(List.of());
        when(alertMapper.occurrenceAggAsOf(any())).thenReturn(List.of(AlertFixtures.row(
                "alertId", "ALT-REPLAY", "cnt", 1L,
                "lastSeenAt", LocalDateTime.of(2026, 12, 26, 10, 10),
                "maxDetectedAt", LocalDateTime.of(2026, 12, 26, 10, 10))));
        when(alertMapper.liveAlertIdsAsOf(any())).thenReturn(List.of());
        when(alertMapper.latestOccurrencesAsOf(any())).thenReturn(List.of());
        String asOf = "2026-12-26T12:00:00+08:00";
        assertEquals(0, service.list(params("source", "REALTIME", "asOf", asOf), "ALERT_VIEW", "alice").get("total"));
        Map<String, Object> withReplay = service.list(params("source", "REALTIME", "asOf", asOf, "includeReplay", "true"),
                "ALERT_VIEW", "alice");
        assertEquals(1, withReplay.get("total"));
        assertEquals(false, items(withReplay).get(0).get("hasLiveOccurrence"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void rulesAndEvalSkipsMapJsonAndBooleans() {
        when(alertMapper.listRules()).thenReturn(List.of(AlertFixtures.rule("BIG_AMOUNT", "大额成交", "MEDIUM", 0)));
        Map<String, Object> rules = service.rules();
        Map<String, Object> item = ((List<Map<String, Object>>) rules.get("items")).get(0);
        assertEquals("BIG_AMOUNT", item.get("ruleCode"));
        assertEquals(true, ((Map<?, ?>) item.get("params")).containsKey("amountGte"));
        assertNull(item.get("window"));
        assertEquals(false, item.get("closeRequiresSecondReview"));
        assertEquals(true, item.get("enabled"));
        assertEquals("2026-12-26T00:00:00.000+08:00", item.get("effectiveFrom"));
        assertNull(rules.get("asOf"));

        when(alertMapper.countEvalSkips("MULTI_REVERSAL_5M", "LATE_AFTER_WINDOW_CLOSED")).thenReturn(1L);
        Map<String, Object> skip = AlertFixtures.row("skipId", 9L, "ruleCode", "MULTI_REVERSAL_5M",
                "ruleVersion", "1.0", "eventId", "EVT-9", "eventType", "AUDIT.REVERSE_ENTRY",
                "reasonCode", "LATE_AFTER_WINDOW_CLOSED", "detail", "windowEnd=...", "occurredAt",
                LocalDateTime.of(2026, 12, 26, 9, 0), "windowStart", null, "windowEnd", null,
                "detectedAt", LocalDateTime.of(2026, 12, 26, 9, 5), "runId", "SJR-1", "isReplay", 1);
        when(alertMapper.listEvalSkips("MULTI_REVERSAL_5M", "LATE_AFTER_WINDOW_CLOSED", 20, 0)).thenReturn(List.of(skip));
        Map<String, Object> skips = service.evalSkips("multi_reversal_5m", "late_after_window_closed", null, null);
        assertEquals(1L, skips.get("total"));
        Map<String, Object> si = ((List<Map<String, Object>>) skips.get("items")).get(0);
        assertEquals(9L, si.get("skipId"));
        assertEquals(true, si.get("isReplay"));
        assertEquals("2026-12-26T09:00:00.000+08:00", si.get("occurredAt"));
        assertNull(si.get("windowStart"));
        assertThrows(BizException.class, () -> service.evalSkips(null, null, 0, 0));
        assertThrows(BizException.class, () -> service.evalSkips(null, null, 20, -1));
    }
}
