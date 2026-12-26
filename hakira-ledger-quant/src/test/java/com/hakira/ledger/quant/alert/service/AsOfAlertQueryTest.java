package com.hakira.ledger.quant.alert.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.alert.AlertFixtures;
import com.hakira.ledger.quant.alert.mapper.AlertLegacyMapper;
import com.hakira.ledger.quant.alert.mapper.AlertMapper;
import com.hakira.ledger.quant.alert.support.AlertAsOf;
import com.hakira.ledger.quant.alert.support.AlertTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** PHASE3-03 B1 as-of：最新 seq 的 state_after_json 回放（create→ack→close→reopen）、未来 asOf 拒绝、allowedActions=[]。 */
class AsOfAlertQueryTest extends SurefireWarmupBase {

    private static final String ID = "ALT-20261226100000-abcdef";
    private final ObjectMapper om = new ObjectMapper();
    private AlertMapper alertMapper;
    private RealtimeAlertService service;

    @BeforeEach
    void setUp() {
        alertMapper = mock(AlertMapper.class);
        AlertLegacyMapper legacyMapper = mock(AlertLegacyMapper.class);
        AlertLegacyViewService legacyService = new AlertLegacyViewService(legacyMapper, om);
        service = new RealtimeAlertService(alertMapper, legacyService, om);
        when(legacyMapper.supersededRuleCodes()).thenReturn(List.of());
        when(legacyMapper.listAuditFindings()).thenReturn(List.of());
        when(legacyMapper.listRiskAlerts()).thenReturn(List.of());
    }

    private String snap(String status, String owner, boolean escalated, int reopenCount, Map<String, Object> closed) throws Exception {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("status", status);
        s.put("owner", owner);
        s.put("dueAt", "2026-12-26T14:00:00.000+08:00");
        s.put("escalated", escalated);
        s.put("escalatedAt", escalated ? "2026-12-26T10:30:00.000+08:00" : null);
        s.put("reopenCount", reopenCount);
        s.put("pendingReview", null);
        s.put("closed", closed);
        s.put("suppressedUntil", null);
        return om.writeValueAsString(s);
    }

    @Test
    void stateAtReplaysCreateAckCloseReopenSnapshotsAtEachPoint() throws Exception {
        LocalDateTime t0 = LocalDateTime.of(2026, 12, 26, 10, 0);
        LocalDateTime t1 = t0.plusMinutes(1);
        LocalDateTime t2 = t0.plusMinutes(2);
        LocalDateTime t3 = t0.plusMinutes(3);
        Map<String, Object> closed = new LinkedHashMap<>();
        closed.put("result", "RESOLVED");
        Map<String, Object> alert = AlertFixtures.alert(ID, "BIG_AMOUNT", "MEDIUM", "OPEN");
        alert.put("createdAt", t0);
        List<Map<String, Object>> ds = new ArrayList<>();
        ds.add(AlertFixtures.disposition(1, "ADP-1", "CREATED", null, "OPEN", snap("OPEN", null, false, 0, null), t0));
        ds.add(AlertFixtures.disposition(2, "ADP-2", "ACKNOWLEDGE", "OPEN", "ACKNOWLEDGED", snap("ACKNOWLEDGED", null, false, 0, null), t1));
        ds.add(AlertFixtures.disposition(3, "ADP-3", "REVIEW_CLOSE", "PENDING_REVIEW", "RESOLVED", snap("RESOLVED", "alice", false, 0, closed), t2));
        ds.add(AlertFixtures.disposition(4, "ADP-4", "REOPENED", "RESOLVED", "OPEN", snap("OPEN", null, false, 1, null), t3));

        Map<String, Object> at0 = AlertAsOf.stateAt(alert, ds, t0, om);
        assertEquals("OPEN", at0.get("status"));
        Map<String, Object> at1 = AlertAsOf.stateAt(alert, ds, t1, om);
        assertEquals("ACKNOWLEDGED", at1.get("status"));
        Map<String, Object> at2 = AlertAsOf.stateAt(alert, ds, t2, om);
        assertEquals("RESOLVED", at2.get("status"));
        assertEquals(true, at2.get("closed") instanceof Map);
        Map<String, Object> at3 = AlertAsOf.stateAt(alert, ds, t3, om);
        assertEquals("OPEN", at3.get("status"));
        assertEquals(false, at3.get("escalated"));
        assertNull(at3.get("closed"));
        assertNull(at3.get("owner"));
        assertEquals(1, ((Number) at3.get("reopenCount")).intValue());
    }

    @Test
    void tieOnCreatedAtUsesSeqAsTieBreak() throws Exception {
        LocalDateTime t1 = LocalDateTime.of(2026, 12, 26, 10, 1);
        Map<String, Object> alert = AlertFixtures.alert(ID, "BIG_AMOUNT", "MEDIUM", "OPEN");
        alert.put("createdAt", t1.minusMinutes(1));
        List<Map<String, Object>> ds = List.of(
                AlertFixtures.disposition(10, "ADP-10", "ACKNOWLEDGE", "OPEN", "ACKNOWLEDGED", snap("ACKNOWLEDGED", null, false, 0, null), t1),
                AlertFixtures.disposition(11, "ADP-11", "REQUEST_CLOSE", "ACKNOWLEDGED", "RESOLVED", snap("RESOLVED", null, false, 0, null), t1));
        Map<String, Object> at = AlertAsOf.stateAt(alert, ds, t1, om);
        assertEquals("RESOLVED", at.get("status"));
    }

    @Test
    void alertCreatedAfterAsOfIsNotVisibleAndNoDispositionMeansOpen() {
        LocalDateTime created = LocalDateTime.of(2026, 12, 26, 10, 0);
        Map<String, Object> alert = AlertFixtures.alert(ID, "BIG_AMOUNT", "MEDIUM", "RESOLVED");
        alert.put("createdAt", created);
        assertNull(AlertAsOf.stateAt(alert, List.of(), created.minusSeconds(1), om));
        Map<String, Object> open = AlertAsOf.stateAt(alert, List.of(), created.plusSeconds(1), om);
        assertEquals("OPEN", open.get("status"));
    }

    @Test
    void overdueComparesWithGivenTimeAndTerminalIsNeverOverdue() {
        LocalDateTime due = LocalDateTime.of(2026, 12, 26, 12, 0);
        assertEquals(false, AlertAsOf.overdue("OPEN", due, due));
        assertEquals(true, AlertAsOf.overdue("OPEN", due, due.plusSeconds(1)));
        assertEquals(false, AlertAsOf.overdue("RESOLVED", due, due.plusHours(1)));
        assertEquals(false, AlertAsOf.overdue("OPEN", null, due.plusHours(1)));
    }

    @Test
    void futureAsOfBeyond60SecondsIsRejected() {
        LocalDateTime now = AlertTime.now();
        LocalDateTime ok = AlertTime.parseAsOf(AlertTime.iso(now.plusSeconds(50)), now);
        assertEquals(true, ok != null && !ok.isAfter(now.plusSeconds(60)));
        BizException ex = assertThrows(BizException.class, () -> AlertTime.parseAsOf(AlertTime.iso(now.plusSeconds(61)), now));
        assertTrue(ex.getMessage().contains("asOf 不能晚于当前时间 + 60s"));
        assertEquals("1000", ex.getErrorCode());
        assertThrows(BizException.class, () -> AlertTime.parseAsOf("not-a-date", now));
        LocalDateTime space = AlertTime.parseAsOf("2026-12-26 12:00:00", now);
        assertEquals(LocalDateTime.of(2026, 12, 26, 12, 0), space);
    }

    @SuppressWarnings("unchecked")
    @Test
    void detailAsOfReconstructsStateAndReturnsEmptyAllowedActions() {
        LocalDateTime created = LocalDateTime.of(2026, 12, 26, 10, 0);
        LocalDateTime asOf = LocalDateTime.of(2026, 12, 26, 12, 0);
        Map<String, Object> alert = AlertFixtures.alert(ID, "BIG_AMOUNT", "MEDIUM", "RESOLVED");
        alert.put("createdAt", created);
        alert.put("statusChangedAt", created);
        alert.put("closeResult", "RESOLVED");
        alert.put("closedBy", "bob");
        alert.put("closedAt", created.plusMinutes(30));
        when(alertMapper.selectAlert(ID)).thenReturn(alert);
        when(alertMapper.selectRule("BIG_AMOUNT", "1.0")).thenReturn(AlertFixtures.rule("BIG_AMOUNT", "大额成交", "MEDIUM", 0));
        List<Map<String, Object>> ds = List.of(
                AlertFixtures.disposition(1, "ADP-1", "CREATED", null, "OPEN",
                        "{\"status\":\"OPEN\",\"owner\":null,\"escalated\":false,\"reopenCount\":0,\"pendingReview\":null,\"closed\":null,\"suppressedUntil\":null}", created),
                AlertFixtures.disposition(2, "ADP-2", "ACKNOWLEDGE", "OPEN", "ACKNOWLEDGED",
                        "{\"status\":\"ACKNOWLEDGED\",\"owner\":\"alice\",\"escalated\":false,\"reopenCount\":0,\"pendingReview\":null,\"closed\":null,\"suppressedUntil\":null}", created.plusMinutes(10)));
        when(alertMapper.listDispositions(eq(ID), any())).thenReturn(ds);
        when(alertMapper.listSuppressions(eq(ID), any())).thenReturn(List.of());
        LocalDateTime visible = created.plusMinutes(10);
        when(alertMapper.listOccurrences(eq(ID), anyInt(), any())).thenReturn(List.of(AlertFixtures.occurrence("AOC-1", "EVT-1", visible)));
        Map<String, Object> agg = new LinkedHashMap<>();
        agg.put("cnt", 1L);
        agg.put("lastSeenAt", visible);
        agg.put("maxDetectedAt", visible.minusNanos(100_000_000L));
        when(alertMapper.occurrenceAgg(eq(ID), any())).thenReturn(agg);
        when(alertMapper.countLiveOccurrences(eq(ID), any())).thenReturn(1);

        Map<String, Object> data = service.detail(ID, AlertTime.iso(asOf), 20, "ALERT_VIEW,ALERT_DISPOSE", "alice");
        assertEquals("ACKNOWLEDGED", data.get("status"));
        assertEquals("alice", data.get("owner"));
        assertEquals(false, data.get("escalated"));
        assertNull(data.get("closed"));
        assertNull(data.get("pendingReview"));
        assertEquals(0, data.get("reopenCount"));
        assertEquals(true, ((List<?>) data.get("allowedActions")).isEmpty());
        assertEquals(true, ((Map<String, Object>) data.get("permissions")).get("alertDispose"));
        List<Map<String, Object>> occs = (List<Map<String, Object>>) data.get("occurrences");
        assertEquals(1, occs.size());
        assertTrue(occs.get(0).get("publishedAt") != null);
        assertTrue(occs.get(0).get("receivedAt") != null);
        assertTrue(occs.get(0).get("occurredAt") != null);
        assertTrue(occs.get(0).get("visibleAt") != null);
        assertTrue(data.get("firstPublishedAt") != null);
        assertTrue(data.get("firstReceivedAt") != null);
        assertTrue(data.get("dataAsOf") != null);
        assertEquals(1, data.get("occurrenceCount"));
    }

    @Test
    void detailRejectsAsOfBeforeAlertCreation() {
        Map<String, Object> alert = AlertFixtures.alert(ID, "BIG_AMOUNT", "MEDIUM", "OPEN");
        alert.put("createdAt", LocalDateTime.of(2026, 12, 26, 10, 0));
        when(alertMapper.selectAlert(ID)).thenReturn(alert);
        BizException ex = assertThrows(BizException.class,
                () -> service.detail(ID, "2026-12-26T09:00:00+08:00", 20, "ALERT_VIEW", "alice"));
        assertTrue(ex.getMessage().contains("告警不存在或非实时告警"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void detailAsOfDoesNotLeakFutureDataCutoffExpectedActualSummary() {
        LocalDateTime created = LocalDateTime.of(2026, 12, 26, 23, 19, 41);
        LocalDateTime asOf = LocalDateTime.of(2026, 12, 26, 23, 20, 0);
        LocalDateTime firstDetected = LocalDateTime.of(2026, 12, 26, 23, 19, 41, 50_000_000);
        LocalDateTime firstVisible = LocalDateTime.of(2026, 12, 26, 23, 19, 41, 100_000_000);
        LocalDateTime firstOccurred = LocalDateTime.of(2026, 12, 26, 23, 19, 40);
        LocalDateTime future = LocalDateTime.of(2026, 12, 26, 23, 24, 40, 828_000_000);
        Map<String, Object> alert = AlertFixtures.alert(ID, "ORDER_FILL_CHAIN_INVALID", "HIGH", "OPEN");
        alert.put("createdAt", created);
        alert.put("statusChangedAt", created);
        alert.put("dataCutoff", future);
        alert.put("evidenceAsOf", future);
        alert.put("lastEventAt", LocalDateTime.of(2026, 12, 26, 23, 24, 40));
        alert.put("summary", "FUTURE SUMMARY");
        alert.put("expectedJson", "{\"future\":true}");
        alert.put("actualJson", "{\"futureActual\":true}");
        alert.put("actualImpactJson", "{\"amount\":\"999\"}");
        alert.put("potentialImpactJson", "{\"amount\":\"999\"}");
        alert.put("occurrenceCount", 2);
        when(alertMapper.selectAlert(ID)).thenReturn(alert);
        when(alertMapper.selectRule("ORDER_FILL_CHAIN_INVALID", "1.0"))
                .thenReturn(AlertFixtures.rule("ORDER_FILL_CHAIN_INVALID", "委托-成交链路不一致", "HIGH", 1));
        when(alertMapper.listDispositions(eq(ID), any())).thenReturn(List.of(
                AlertFixtures.disposition(1, "ADP-1", "CREATED", null, "OPEN",
                        "{\"status\":\"OPEN\",\"owner\":null,\"escalated\":false,\"reopenCount\":0,\"pendingReview\":null,\"closed\":null,\"suppressedUntil\":null}",
                        created)));
        when(alertMapper.listSuppressions(eq(ID), any())).thenReturn(List.of());
        Map<String, Object> occ = AlertFixtures.occurrence("AOC-1", "EVT-1", firstVisible);
        occ.put("detectedAt", firstDetected);
        occ.put("occurredAt", firstOccurred);
        occ.put("observedJson",
                "{\"expected\":null,\"actual\":{\"reasonCodes\":[\"ORDER_NOT_FOUND\"],\"amount\":\"1200000.00\"},\"lookups\":[],\"window\":null}");
        when(alertMapper.listOccurrences(eq(ID), anyInt(), any())).thenReturn(List.of(occ));
        Map<String, Object> agg = new LinkedHashMap<>();
        agg.put("cnt", 1L);
        agg.put("lastSeenAt", firstVisible);
        agg.put("maxDetectedAt", firstDetected);
        agg.put("lastEventAt", firstOccurred);
        when(alertMapper.occurrenceAgg(eq(ID), any())).thenReturn(agg);
        when(alertMapper.countLiveOccurrences(eq(ID), any())).thenReturn(1);

        Map<String, Object> data = service.detail(ID, AlertTime.iso(asOf), 20, "ALERT_VIEW", "alice");
        assertEquals("2026-12-26T23:19:41.050+08:00", data.get("dataCutoff"));
        assertEquals("2026-12-26T23:19:41.050+08:00", data.get("evidenceAsOf"));
        assertEquals("2026-12-26T23:19:41.050+08:00", data.get("dataAsOf"));
        assertEquals("2026-12-26T23:19:40.000+08:00", data.get("lastEventAt"));
        assertEquals("2026-12-26T23:19:41.100+08:00", data.get("lastSeenAt"));
        assertEquals(1, data.get("occurrenceCount"));
        assertNull(data.get("summary"));
        assertNull(data.get("expected"));
        assertNull(data.get("actualImpact"));
        assertNull(data.get("potentialImpact"));
        Map<String, Object> actual = (Map<String, Object>) data.get("actual");
        assertEquals("1200000.00", actual.get("amount"));
        assertEquals(true, ((List<?>) actual.get("reasonCodes")).contains("ORDER_NOT_FOUND"));
        assertEquals(true, ((List<?>) data.get("allowedActions")).isEmpty());
        assertEquals(1, ((List<?>) data.get("occurrences")).size());
        assertEquals("2026-12-26T23:19:41.100+08:00",
                ((Map<String, Object>) ((List<?>) data.get("occurrences")).get(0)).get("visibleAt"));

        // 当前视图仍返回 current 值（只有 asOf 才回放）
        Map<String, Object> cur = service.detail(ID, null, 20, "ALERT_VIEW", "alice");
        assertEquals("2026-12-26T23:24:40.828+08:00", cur.get("dataCutoff"));
        assertEquals("FUTURE SUMMARY", cur.get("summary"));
        assertEquals(true, ((Map<?, ?>) cur.get("expected")).containsKey("future"));
    }

    @Test
    void detailRejectsNonRealtimeIdAndBadOccurrenceLimit() {
        assertThrows(BizException.class, () -> service.detail("LEGACY_AUDIT:ST-1", null, 20, "ALERT_VIEW", "alice"));
        assertThrows(BizException.class, () -> service.detail(ID, null, 0, "ALERT_VIEW", "alice"));
        assertThrows(BizException.class, () -> service.detail(ID, null, 101, "ALERT_VIEW", "alice"));
    }
}
