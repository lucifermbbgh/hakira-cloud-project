package com.hakira.ledger.quant.market.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.market.dto.AnnouncementReviewRequest;
import com.hakira.ledger.quant.market.mapper.MarketAnnouncementMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** PHASE3-04 B2 公告复核：状态机/缺字段/行锁消费/幂等不重校验/REOPEN 仅恢复 in-scope MISASSOCIATED/audit_log。 */
class MarketAnnouncementReviewServiceTest extends SurefireWarmupBase {
    private static final String KEY = "ANN-abc";
    private static final String ROLES = "ALERT_VIEW,ANNOUNCEMENT_REVIEW";
    private MarketAnnouncementMapper mapper;
    private MarketWatchlistService watchlistService;
    private MarketAnnouncementReviewService service;
    private final ObjectMapper om = new ObjectMapper();
    private final LocalDateTime now = LocalDateTime.of(2026, 12, 27, 10, 0, 0);

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static Map<String, Object> ann(String status) {
        return row("announcementKey", KEY, "source", "CNINFO", "reviewStatus", status, "url", "http://www.cninfo.com.cn/x",
                "reviewedBy", null, "reviewedAt", null, "reviewNote", null, "pendingSince", null);
    }

    private static Map<String, Object> link(String code, String status) {
        return row("code", code, "linkStatus", status, "linkRole", "HOLDING", "holdingsJson", "[]",
                "watchJson", null, "why", "why", "linkedAt", LocalDateTime.of(2026, 12, 26, 9, 0));
    }

    private static AnnouncementReviewRequest req(String action, String rid) {
        AnnouncementReviewRequest r = new AnnouncementReviewRequest();
        r.setAction(action); r.setRequestId(rid); return r;
    }

    @BeforeEach
    void setUp() {
        mapper = mock(MarketAnnouncementMapper.class);
        watchlistService = mock(MarketWatchlistService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-27T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new MarketAnnouncementReviewService(mapper, watchlistService, om, clock);
        when(mapper.insertReviewAction(anyMap())).thenReturn(101L);
        when(mapper.selectReviewActionByRequestId(anyString(), anyString())).thenReturn(null);
    }

    @Test
    void markReviewedUpdatesStateSnapshotInsertActionAudit() {
        when(mapper.selectAnnouncementForUpdate(KEY)).thenReturn(ann("PENDING_REVIEW"));
        when(mapper.selectAnnouncementForUpdate("ANN-missing")).thenReturn(null);
        when(mapper.listLinks(KEY)).thenReturn(List.of(link("600000", "ACTIVE")));
        Map<String, Object> upd = ann("REVIEWED"); upd.put("reviewedBy", "alice"); upd.put("reviewedAt", now); upd.put("reviewNote", "ok");
        when(mapper.selectAnnouncement(KEY)).thenReturn(upd);
        AnnouncementReviewRequest r = req("MARK_REVIEWED", "r1"); r.setNote("ok");
        Map<String, Object> resp = service.act(KEY, r, "alice", ROLES);
        assertEquals("REVIEWED", resp.get("reviewStatus"));
        assertEquals(Boolean.FALSE, resp.get("idempotent"));
        assertEquals(101L, resp.get("seq"));
        verify(mapper).updateEventReviewed(KEY, "REVIEWED", "alice", now, "ok");
        verify(mapper).insertAuditLog(eq("ANNOUNCEMENT_MARK_REVIEWED"), eq("alice"), eq("ANNOUNCEMENT"), eq(KEY), anyString());
        ArgumentCaptor<Map<String, Object>> cap = ArgumentCaptor.forClass(Map.class);
        verify(mapper).insertReviewAction(cap.capture());
        Map<String, Object> a = cap.getValue();
        assertEquals("MARK_REVIEWED", a.get("action"));
        assertEquals("PENDING_REVIEW", a.get("fromStatus"));
        assertEquals("REVIEWED", a.get("toStatus"));
        assertNull(a.get("code"));
        assertTrue(String.valueOf(a.get("stateAfterJson")).contains("\"reviewStatus\":\"REVIEWED\""));
        assertTrue(String.valueOf(a.get("stateAfterJson")).contains("\"600000\":\"ACTIVE\""));
    }

    @Test
    void requestIdIdempotencyReturnsStoredActionEvenWithDifferentBody() {
        when(mapper.selectAnnouncementForUpdate(KEY)).thenReturn(ann("REVIEWED"));
        Map<String, Object> existing = row("seq", 7L, "actionId", "ANR-1", "announcementKey", KEY,
                "action", "MARK_REVIEWED", "code", null, "toStatus", "REVIEWED",
                "stateAfterJson", "{\"reviewStatus\":\"REVIEWED\",\"reviewedBy\":\"alice\",\"linkStatuses\":{\"600000\":\"ACTIVE\"}}");
        when(mapper.selectReviewActionByRequestId(KEY, "r1")).thenReturn(existing);
        AnnouncementReviewRequest r = req("GARBAGE", "r1");
        Map<String, Object> resp = service.act(KEY, r, "bob", ROLES);
        assertEquals(Boolean.TRUE, resp.get("idempotent"));
        assertEquals("ANR-1", resp.get("actionId"));
        assertEquals(7L, resp.get("seq"));
        assertEquals("REVIEWED", resp.get("reviewStatus"));
        verify(mapper, never()).insertReviewAction(anyMap());
        verify(mapper, never()).insertAuditLog(anyString(), anyString(), anyString(), anyString(), anyString());
        verify(mapper, never()).updateEventReviewed(anyString(), anyString(), anyString(), any(), any());
    }

    @Test
    void invalidStateMissingFieldsAndPermissionsAreRejected() {
        when(mapper.selectAnnouncementForUpdate(KEY)).thenReturn(ann("REVIEWED"));
        BizException st = assertThrows(BizException.class, () -> service.act(KEY, req("MARK_REVIEWED", "r1"), "alice", ROLES));
        assertTrue(st.getMessage().contains("当前状态 REVIEWED 不允许动作 MARK_REVIEWED"));
        assertThrows(BizException.class, () -> service.act(KEY, req("MARK_REVIEWED", "r1"), "alice", "ALERT_VIEW"));
        assertThrows(BizException.class, () -> service.act(KEY, req("MARK_REVIEWED", "r1"), null, ROLES));
        AnnouncementReviewRequest noRid = req("MARK_REVIEWED", null);
        assertThrows(BizException.class, () -> service.act(KEY, noRid, "alice", ROLES));
        assertThrows(BizException.class, () -> service.act("ANN-missing", req("MARK_REVIEWED", "r1"), "alice", ROLES));

        when(mapper.selectAnnouncementForUpdate(KEY)).thenReturn(ann("NOT_LINKED"));
        BizException nl = assertThrows(BizException.class, () -> service.act(KEY, req("MARK_REVIEWED", "r1"), "alice", ROLES));
        assertTrue(nl.getMessage().contains("公告未关联任何持仓/关注，不能复核"));

        when(mapper.selectAnnouncementForUpdate(KEY)).thenReturn(ann("PENDING_REVIEW"));
        when(mapper.listLinks(KEY)).thenReturn(List.of(link("600000", "ACTIVE")));
        AnnouncementReviewRequest mm = req("MARK_MISASSOCIATED", "r1");
        BizException noCode = assertThrows(BizException.class, () -> service.act(KEY, mm, "alice", ROLES));
        assertTrue(noCode.getMessage().contains("MARK_MISASSOCIATED 必须填写 code"));
        mm.setCode("600000");
        BizException noReason = assertThrows(BizException.class, () -> service.act(KEY, mm, "alice", ROLES));
        assertTrue(noReason.getMessage().contains("MARK_MISASSOCIATED 必须填写 reason"));
        mm.setReason("wrong code"); mm.setCode("000001");
        BizException wrongCode = assertThrows(BizException.class, () -> service.act(KEY, mm, "alice", ROLES));
        assertTrue(wrongCode.getMessage().contains("公告未关联该代码: 000001"));
    }

    @Test
    void markMisassociatedUpdatesLinkAndResponseCarriesLinkStatus() {
        when(mapper.selectAnnouncementForUpdate(KEY)).thenReturn(ann("PENDING_REVIEW"));
        when(mapper.listLinks(KEY)).thenReturn(List.of(link("600000", "ACTIVE")), List.of(link("600000", "MISASSOCIATED")));
        when(mapper.markLinkMisassociated(eq(KEY), eq("600000"), eq("alice"), eq(now), eq("wrong link"))).thenReturn(1);
        Map<String, Object> upd = ann("MISASSOCIATED"); upd.put("reviewedBy", "alice"); upd.put("reviewedAt", now);
        when(mapper.selectAnnouncement(KEY)).thenReturn(upd);
        AnnouncementReviewRequest r = req("MARK_MISASSOCIATED", "r-mm");
        r.setCode("600000"); r.setReason("wrong link");
        Map<String, Object> resp = service.act(KEY, r, "alice", ROLES);
        assertEquals("MISASSOCIATED", resp.get("reviewStatus"));
        assertEquals("600000", resp.get("code"));
        assertEquals("MISASSOCIATED", resp.get("linkStatus"));
        verify(mapper).updateEventReviewed(KEY, "MISASSOCIATED", "alice", now, null);
        verify(mapper).insertAuditLog(eq("ANNOUNCEMENT_MARK_MISASSOCIATED"), eq("alice"), eq("ANNOUNCEMENT"), eq(KEY), anyString());
    }

    @Test
    void reopenRestoresOnlyInScopeMisassociatedLinksAndClearsReviewedFields() {
        Map<String, Object> row = ann("MISASSOCIATED"); row.put("reviewedBy", "alice"); row.put("reviewedAt", now); row.put("reviewNote", "x");
        when(mapper.selectAnnouncementForUpdate(KEY)).thenReturn(row);
        when(mapper.listLinks(KEY)).thenReturn(
                List.of(link("000001", "MISASSOCIATED"), link("600000", "ACTIVE"), link("510300", "MISASSOCIATED")),
                List.of(link("000001", "MISASSOCIATED"), link("600000", "ACTIVE"), link("510300", "ACTIVE")));
        when(watchlistService.effectiveCodes()).thenReturn(Set.of("600000", "510300"));
        Map<String, Object> upd = ann("PENDING_REVIEW"); upd.put("pendingSince", now);
        when(mapper.selectAnnouncement(KEY)).thenReturn(upd);
        AnnouncementReviewRequest r = req("REOPEN_REVIEW", "r-reopen"); r.setReason("redelivered");
        Map<String, Object> resp = service.act(KEY, r, "bob", ROLES);
        assertEquals("PENDING_REVIEW", resp.get("reviewStatus"));
        verify(mapper).restoreMisassociatedLinks(KEY, List.of("510300"));
        verify(mapper).reopenEvent(KEY, now);
        assertEquals("2026-12-27T10:00:00.000+08:00", resp.get("pendingSince"));
        assertNull(resp.get("reviewedBy"));
        verify(mapper).insertAuditLog(eq("ANNOUNCEMENT_REOPEN_REVIEW"), eq("bob"), eq("ANNOUNCEMENT"), eq(KEY), anyString());
        when(mapper.selectAnnouncementForUpdate(KEY)).thenReturn(ann("PENDING_REVIEW"));
        assertThrows(BizException.class, () -> service.act(KEY, req("REOPEN_REVIEW", "r2"), "bob", ROLES));
    }
}
