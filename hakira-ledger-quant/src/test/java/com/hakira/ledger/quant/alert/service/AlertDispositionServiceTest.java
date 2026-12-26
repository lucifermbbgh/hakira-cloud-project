package com.hakira.ledger.quant.alert.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.alert.dto.DispositionRequest;
import com.hakira.ledger.quant.alert.mapper.AlertDispositionMapper;
import com.hakira.ledger.quant.alert.mapper.AlertMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** PHASE3-03 B1 AlertDispositionService：状态机全迁移、权限、复核、覆盖、抑制、幂等。 */
class AlertDispositionServiceTest extends SurefireWarmupBase {

    private static final String ID = "ALT-20261226140000-abcdef";
    private static final String ROLES = "ALERT_VIEW,ALERT_DISPOSE";
    private static final String ROLES_REVIEW = "ALERT_VIEW,ALERT_DISPOSE,ALERT_CLOSE_REVIEW";
    private static final String ROLES_ALL = "ALERT_VIEW,ALERT_DISPOSE,ALERT_CLOSE_REVIEW,RISK_OVERRIDE";

    private AlertMapper alertMapper;
    private AlertDispositionMapper dm;
    private AlertDispositionService svc;
    private final ObjectMapper om = new ObjectMapper();

    @BeforeEach
    void setUp() {
        alertMapper = mock(AlertMapper.class);
        dm = mock(AlertDispositionMapper.class);
        svc = new AlertDispositionService(alertMapper, dm, om);
        when(dm.insertDisposition(anyMap())).thenReturn(101L);
        when(dm.selectByRequestId(anyString(), anyString())).thenReturn(null);
    }

    private static Map<String, Object> alert(String severity, String status) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("alertId", ID);
        a.put("dedupeKey", "STREAM-001@1.0|JOURNAL_ENTRY:E-1");
        a.put("ruleCode", "STREAM-001");
        a.put("ruleVersion", "1.0");
        a.put("severity", severity);
        a.put("status", status);
        a.put("subjectType", "JOURNAL_ENTRY");
        a.put("subjectId", "E-1");
        a.put("title", "title");
        a.put("occurrenceCount", 1);
        a.put("reopenCount", 0);
        a.put("escalated", 0);
        a.put("owner", null);
        a.put("dueAt", LocalDateTime.now().plusHours(4));
        a.put("statusChangedAt", LocalDateTime.now());
        a.put("createdAt", LocalDateTime.now());
        a.put("pendingReviewBy", null);
        a.put("pendingReviewAt", null);
        a.put("pendingReviewAction", null);
        a.put("pendingReviewResult", null);
        a.put("pendingReviewReason", null);
        a.put("pendingReviewBasis", null);
        a.put("pendingReviewDuplicateOf", null);
        a.put("pendingReviewFromStatus", null);
        a.put("reviewer", null);
        a.put("reviewedAt", null);
        a.put("reviewNote", null);
        a.put("closeResult", null);
        a.put("closeReason", null);
        a.put("closeBasis", null);
        a.put("closedBy", null);
        a.put("closedAt", null);
        a.put("suppressedUntil", null);
        return a;
    }

    private static Map<String, Object> rule(int secondReview) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("ruleCode", "STREAM-001");
        r.put("ruleVersion", "1.0");
        r.put("closeRequiresSecondReview", secondReview);
        r.put("dueMinutes", 240);
        return r;
    }

    private static DispositionRequest req(String action, String requestId) {
        DispositionRequest r = new DispositionRequest();
        r.setAction(action);
        r.setRequestId(requestId);
        return r;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> captureDisposition() {
        ArgumentCaptor<Map<String, Object>> cap = ArgumentCaptor.forClass(Map.class);
        verify(dm).insertDisposition(cap.capture());
        return cap.getValue();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> captureAlertUpdate() {
        ArgumentCaptor<Map<String, Object>> cap = ArgumentCaptor.forClass(Map.class);
        verify(dm).updateAlertState(cap.capture());
        return cap.getValue();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> lastUpdated() {
        ArgumentCaptor<Map<String, Object>> cap = ArgumentCaptor.forClass(Map.class);
        verify(dm, atLeastOnce()).updateAlertState(cap.capture());
        List<Map<String, Object>> all = cap.getAllValues();
        return all.get(all.size() - 1);
    }

    private Map<String, Object> pendingReviewAlert(String pendingResult) {
        Map<String, Object> a = alert("HIGH", "PENDING_REVIEW");
        a.put("pendingReviewBy", "alice");
        a.put("pendingReviewAt", LocalDateTime.now());
        a.put("pendingReviewAction", "OVERRIDDEN".equals(pendingResult) ? "OVERRIDE" : "REQUEST_CLOSE");
        a.put("pendingReviewResult", pendingResult);
        a.put("pendingReviewReason", "reason");
        a.put("pendingReviewBasis", "basis");
        a.put("pendingReviewFromStatus", "IN_PROGRESS");
        return a;
    }

    @Test
    void acknowledgeOpenMovesToAcknowledgedWithDispositionStateSnapshotOutboxAndAudit() {
        Map<String, Object> a = alert("HIGH", "OPEN");
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(a);
        Map<String, Object> res = svc.dispose(ID, req("ACKNOWLEDGE", "r1"), "alice", ROLES);
        assertEquals("ACKNOWLEDGED", res.get("status"));
        assertEquals(Boolean.FALSE, res.get("idempotent"));
        Map<String, Object> d = captureDisposition();
        assertEquals("ACKNOWLEDGE", d.get("action"));
        assertEquals("OPEN", d.get("fromStatus"));
        assertEquals("ACKNOWLEDGED", d.get("toStatus"));
        assertEquals("alice", d.get("operator"));
        assertEquals("r1", d.get("requestId"));
        assertEquals(101L, d.get("seq"));
        Map<String, Object> after = captureAlertUpdate();
        assertEquals("ACKNOWLEDGED", after.get("status"));
        String snapshot = String.valueOf(d.get("stateAfterJson"));
        assertTrue(snapshot.contains("\"status\":\"ACKNOWLEDGED\""), snapshot);
        assertTrue(snapshot.contains("\"owner\":null"));
        verify(dm).insertOutbox(eq("AEV:" + ID + ":DISP:" + d.get("dispositionId")), eq(ID),
                eq("ALERT.ACKED"), eq("STREAM-001@1.0|JOURNAL_ENTRY:E-1"), anyString());
        verify(dm).insertAuditLog(eq("ALERT_ACKNOWLEDGE"), eq("alice"), eq("REALTIME_ALERT"), eq(ID), anyString());
    }

    @Test
    void missingUserNameIsRejectedBeforeAnyDbAccess() {
        BizException ex = assertThrows(BizException.class, () -> svc.dispose(ID, req("ACKNOWLEDGE", "r1"), "   ", ROLES));
        assertTrue(ex.getMessage().contains("缺少 X-User-Name"));
        verifyNoInteractions(alertMapper, dm);
    }

    @Test
    void disposePermissionRequired() {
        BizException ex = assertThrows(BizException.class, () -> svc.dispose(ID, req("ACKNOWLEDGE", "r1"), "alice", "ALERT_VIEW"));
        assertTrue(ex.getMessage().contains("ALERT_DISPOSE"));
        assertEquals("1000", ex.getErrorCode());
        verifyNoInteractions(alertMapper, dm);
    }

    @Test
    void terminalAlertRejectsAcknowledgeAndDoesNotWrite() {
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(alert("HIGH", "RESOLVED"));
        BizException ex = assertThrows(BizException.class, () -> svc.dispose(ID, req("ACKNOWLEDGE", "r1"), "alice", ROLES));
        assertTrue(ex.getMessage().contains("当前状态 RESOLVED 不允许动作 ACKNOWLEDGE"));
        verify(dm, never()).insertDisposition(anyMap());
        verify(dm, never()).updateAlertState(anyMap());
    }

    @Test
    void requestIdIdempotentReturnsOriginalDispositionWithoutSideEffects() {
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(alert("HIGH", "ACKNOWLEDGED"));
        Map<String, Object> existing = new LinkedHashMap<>();
        existing.put("dispositionId", "ADP-OLD");
        existing.put("alertId", ID);
        existing.put("alertType", "REALTIME_ALERT");
        existing.put("action", "ACKNOWLEDGE");
        existing.put("toStatus", "ACKNOWLEDGED");
        existing.put("operator", "alice");
        existing.put("requestId", "r-same");
        existing.put("overrideFlag", 0);
        existing.put("seq", 7L);
        existing.put("createdAt", LocalDateTime.now());
        when(dm.selectByRequestId(ID, "r-same")).thenReturn(existing);
        Map<String, Object> res = svc.dispose(ID, req("ACKNOWLEDGE", "r-same"), "alice", ROLES);
        assertEquals(Boolean.TRUE, res.get("idempotent"));
        assertEquals("ACKNOWLEDGED", res.get("status"));
        assertEquals("ADP-OLD", ((Map<?, ?>) res.get("disposition")).get("dispositionId"));
        verify(dm, never()).insertDisposition(anyMap());
        verify(dm, never()).updateAlertState(anyMap());
        verify(dm, never()).insertOutbox(anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void claimAssignStartEscalateRecheckCommentFollowStateMatrix() {
        Map<String, Object> a = alert("MEDIUM", "OPEN");
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(a);
        svc.dispose(ID, req("CLAIM", "r-claim"), "alice", ROLES);
        Map<String, Object> cur = lastUpdated();
        assertEquals("alice", cur.get("owner"));
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(cur);
        DispositionRequest assign = req("ASSIGN", "r-assign");
        assign.setOwner("bob");
        svc.dispose(ID, assign, "alice", ROLES);
        cur = lastUpdated();
        assertEquals("bob", cur.get("owner"));
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(cur);
        svc.dispose(ID, req("START", "r-start"), "alice", ROLES);
        cur = lastUpdated();
        assertEquals("IN_PROGRESS", cur.get("status"));
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(cur);
        DispositionRequest esc = req("ESCALATE", "r-esc");
        esc.setReason("urgent");
        svc.dispose(ID, esc, "alice", ROLES);
        cur = lastUpdated();
        assertEquals(1, cur.get("escalated"));
        assertNotNull(cur.get("escalatedAt"));
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(cur);
        DispositionRequest recheck = req("REQUEST_RECHECK", "r-recheck");
        recheck.setNote("please check");
        svc.dispose(ID, recheck, "alice", ROLES);
        cur = lastUpdated();
        assertEquals("IN_PROGRESS", cur.get("status"));
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(cur);
        DispositionRequest comment = req("COMMENT", "r-comment");
        comment.setNote("note");
        svc.dispose(ID, comment, "alice", ROLES);
        verify(dm, atLeastOnce()).insertDisposition(anyMap());
    }

    @Test
    void commentDoesNotEmitOutbox() {
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(alert("HIGH", "OPEN"));
        DispositionRequest comment = req("COMMENT", "r-comment");
        comment.setNote("note");
        svc.dispose(ID, comment, "alice", ROLES);
        verify(dm, never()).insertOutbox(anyString(), anyString(), anyString(), anyString(), anyString());
        verify(dm).insertAuditLog(eq("ALERT_COMMENT"), eq("alice"), eq("REALTIME_ALERT"), eq(ID), anyString());
        ArgumentCaptor<Map<String, Object>> cap = ArgumentCaptor.forClass(Map.class);
        verify(dm).insertDisposition(cap.capture());
        assertEquals("OPEN", cap.getValue().get("toStatus"));
    }

    @Test
    void claimByAnotherUserIsRejected() {
        Map<String, Object> a = alert("HIGH", "OPEN");
        a.put("owner", "bob");
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(a);
        BizException ex = assertThrows(BizException.class, () -> svc.dispose(ID, req("CLAIM", "r1"), "alice", ROLES));
        assertTrue(ex.getMessage().contains("ASSIGN"));
    }

    @Test
    void requestCloseHighGoesPendingReviewAndRequiresAnotherReviewerWithPermission() {
        Map<String, Object> a = alert("HIGH", "OPEN");
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(a);
        when(alertMapper.selectRule("STREAM-001", "1.0")).thenReturn(rule(1));
        DispositionRequest r = req("REQUEST_CLOSE", "r-close");
        r.setCloseResult("RESOLVED"); r.setReason("done"); r.setBasis("basis");
        Map<String, Object> res = svc.dispose(ID, r, "alice", ROLES);
        assertEquals("PENDING_REVIEW", res.get("status"));
        Map<String, Object> upd = lastUpdated();
        assertEquals("alice", upd.get("pendingReviewBy"));
        assertEquals("RESOLVED", upd.get("pendingReviewResult"));
        assertEquals("OPEN", upd.get("pendingReviewFromStatus"));
        assertEquals("REQUEST_CLOSE", upd.get("pendingReviewAction"));
        Map<String, Object> d = captureDisposition();
        assertEquals("PENDING_REVIEW", d.get("toStatus"));
        assertEquals("RESOLVED", d.get("result"));
        verify(dm).insertOutbox(anyString(), eq(ID), eq("ALERT.DISPOSITIONED"), anyString(), anyString());
        verify(dm).insertAuditLog(eq("ALERT_REQUEST_CLOSE"), eq("alice"), eq("REALTIME_ALERT"), eq(ID), anyString());
    }

    @Test
    void requestCloseMissingBasisIsRejected() {
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(alert("HIGH", "OPEN"));
        when(alertMapper.selectRule("STREAM-001", "1.0")).thenReturn(rule(1));
        DispositionRequest r = req("REQUEST_CLOSE", "r-close");
        r.setCloseResult("RESOLVED"); r.setReason("done");
        BizException ex = assertThrows(BizException.class, () -> svc.dispose(ID, r, "alice", ROLES));
        assertTrue(ex.getMessage().contains("closeResult、reason、basis"));
        verify(dm, never()).insertDisposition(anyMap());
    }

    @Test
    void mediumRequestCloseClosesDirectly() {
        Map<String, Object> a = alert("MEDIUM", "OPEN");
        a.put("ruleCode", "BIG_AMOUNT");
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(a);
        when(alertMapper.selectRule("BIG_AMOUNT", "1.0")).thenReturn(rule(0));
        DispositionRequest r = req("REQUEST_CLOSE", "r-close");
        r.setCloseResult("RESOLVED"); r.setReason("done"); r.setBasis("basis");
        Map<String, Object> res = svc.dispose(ID, r, "alice", ROLES);
        assertEquals("RESOLVED", res.get("status"));
        Map<String, Object> upd = lastUpdated();
        assertEquals("alice", upd.get("closedBy"));
        assertEquals("RESOLVED", upd.get("closeResult"));
        verify(dm).insertOutbox(anyString(), eq(ID), eq("ALERT.CLOSED"), anyString(), anyString());
        verify(dm).insertAuditLog(eq("ALERT_REQUEST_CLOSE"), eq("alice"), eq("REALTIME_ALERT"), eq(ID), anyString());
    }

    @Test
    void reviewCloseRejectsSameAsRequester() {
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(pendingReviewAlert("RESOLVED"));
        DispositionRequest r = req("REVIEW_CLOSE", "r-review");
        r.setReviewDecision("APPROVE");
        BizException ex = assertThrows(BizException.class, () -> svc.dispose(ID, r, "alice", ROLES_REVIEW));
        assertTrue(ex.getMessage().contains("复核人不能是申请人"));
        verify(dm, never()).insertDisposition(anyMap());
    }

    @Test
    void reviewCloseRequiresCloseReviewPermission() {
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(pendingReviewAlert("RESOLVED"));
        DispositionRequest r = req("REVIEW_CLOSE", "r-review");
        r.setReviewDecision("APPROVE");
        BizException ex = assertThrows(BizException.class, () -> svc.dispose(ID, r, "bob", ROLES));
        assertTrue(ex.getMessage().contains("ALERT_CLOSE_REVIEW"));
        verifyNoInteractions(alertMapper);
    }

    @Test
    void reviewCloseApproveClosesWithReviewerFieldsAndAudit() {
        Map<String, Object> a = pendingReviewAlert("RESOLVED");
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(a);
        DispositionRequest r = req("REVIEW_CLOSE", "r-review");
        r.setReviewDecision("APPROVE"); r.setReviewNote("ok");
        Map<String, Object> res = svc.dispose(ID, r, "bob", ROLES_REVIEW);
        assertEquals("RESOLVED", res.get("status"));
        Map<String, Object> upd = lastUpdated();
        assertEquals("bob", upd.get("closedBy"));
        assertEquals("bob", upd.get("reviewer"));
        assertEquals("ok", upd.get("reviewNote"));
        assertNotNull(upd.get("closedAt"));
        assertNull(upd.get("pendingReviewBy"));
        assertNull(upd.get("pendingReviewResult"));
        Map<String, Object> d = captureDisposition();
        assertEquals("APPROVE", d.get("result"));
        assertEquals("RESOLVED", d.get("toStatus"));
        verify(dm).insertOutbox(anyString(), eq(ID), eq("ALERT.CLOSED"), anyString(), anyString());
        verify(dm).insertAuditLog(eq("ALERT_REVIEW_CLOSE"), eq("bob"), eq("REALTIME_ALERT"), eq(ID), anyString());
    }

    @Test
    void reviewCloseRejectRestoresPreviousStatusAndNeedsNote() {
        Map<String, Object> a = pendingReviewAlert("RESOLVED");
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(a);
        DispositionRequest r = req("REVIEW_CLOSE", "r-review");
        r.setReviewDecision("REJECT");
        BizException ex = assertThrows(BizException.class, () -> svc.dispose(ID, r, "bob", ROLES_REVIEW));
        assertTrue(ex.getMessage().contains("reviewNote"));
        r.setReviewNote("not enough");
        Map<String, Object> res = svc.dispose(ID, r, "bob", ROLES_REVIEW);
        assertEquals("IN_PROGRESS", res.get("status"));
        Map<String, Object> upd = lastUpdated();
        assertNull(upd.get("closedAt"));
        assertNull(upd.get("closeResult"));
        assertEquals("not enough", upd.get("reviewNote"));
        verify(dm).insertOutbox(anyString(), eq(ID), eq("ALERT.DISPOSITIONED"), anyString(), anyString());
    }

    @Test
    void withdrawCloseRequestRestoresPreviousStatus() {
        Map<String, Object> a = pendingReviewAlert("RESOLVED");
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(a);
        Map<String, Object> res = svc.dispose(ID, req("WITHDRAW_CLOSE_REQUEST", "r-w"), "bob", ROLES);
        assertEquals("IN_PROGRESS", res.get("status"));
        assertNull(lastUpdated().get("pendingReviewBy"));
        verify(dm).insertAuditLog(eq("ALERT_WITHDRAW_CLOSE_REQUEST"), eq("bob"), eq("REALTIME_ALERT"), eq(ID), anyString());
    }

    @Test
    void overriddenCloseNeedsRiskOverridePermissionAndAlwaysSecondReview() {
        Map<String, Object> a = alert("MEDIUM", "OPEN");
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(a);
        when(alertMapper.selectRule("STREAM-001", "1.0")).thenReturn(rule(0));
        DispositionRequest r = req("REQUEST_CLOSE", "r-ov");
        r.setCloseResult("OVERRIDDEN"); r.setReason("risk accepted"); r.setBasis("basis");
        BizException ex = assertThrows(BizException.class, () -> svc.dispose(ID, r, "alice", ROLES));
        assertTrue(ex.getMessage().contains("RISK_OVERRIDE"));
        verify(dm, never()).insertDisposition(anyMap());
        Map<String, Object> res = svc.dispose(ID, r, "alice", ROLES_ALL);
        assertEquals("PENDING_REVIEW", res.get("status"));
        Map<String, Object> upd = lastUpdated();
        assertEquals("OVERRIDE", upd.get("pendingReviewAction"));
        assertEquals("OVERRIDDEN", upd.get("pendingReviewResult"));
        Map<String, Object> d = captureDisposition();
        assertEquals(Boolean.TRUE, d.get("overrideFlag"));
        verify(dm).insertAuditLog(eq("ALERT_OVERRIDE"), eq("alice"), eq("REALTIME_ALERT"), eq(ID), anyString());
    }

    @Test
    void overriddenCloseApprovedBySecondReviewerBecomesOverriddenNotResolved() {
        Map<String, Object> a = pendingReviewAlert("OVERRIDDEN");
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(a);
        DispositionRequest r = req("REVIEW_CLOSE", "r-review");
        r.setReviewDecision("APPROVE");
        Map<String, Object> res = svc.dispose(ID, r, "bob", ROLES_ALL);
        assertEquals("OVERRIDDEN", res.get("status"));
        assertEquals(Boolean.TRUE, captureDisposition().get("overrideFlag"));
        verify(dm).insertOutbox(anyString(), eq(ID), eq("ALERT.CLOSED"), anyString(), anyString());
        verify(dm).insertAuditLog(eq("ALERT_OVERRIDE"), eq("bob"), eq("REALTIME_ALERT"), eq(ID), anyString());
    }

    @Test
    void highSeveritySuppressNeedsRiskOverrideAndRecordsOverrideFlag() {
        Map<String, Object> a = alert("HIGH", "OPEN");
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(a);
        DispositionRequest r = req("SUPPRESS", "r-sup");
        r.setReason("maintenance");
        r.setSuppressedUntil(LocalDateTime.now().plusHours(2).toString());
        BizException ex = assertThrows(BizException.class, () -> svc.dispose(ID, r, "alice", ROLES));
        assertTrue(ex.getMessage().contains("RISK_OVERRIDE"));
        verify(dm, never()).insertSuppression(anyMap());
        LocalDateTime until = LocalDateTime.now().plusHours(2);
        r.setSuppressedUntil(until.toString());
        when(dm.selectMaxActiveSuppressedUntil(anyString(), any())).thenReturn(until);
        Map<String, Object> res = svc.dispose(ID, r, "alice", ROLES_ALL);
        assertEquals("OPEN", res.get("status"));
        assertEquals(until, lastUpdated().get("suppressedUntil"));
        ArgumentCaptor<Map<String, Object>> supCap = ArgumentCaptor.forClass(Map.class);
        verify(dm).insertSuppression(supCap.capture());
        assertTrue(String.valueOf(supCap.getValue().get("suppressionId")).startsWith("ASP-"));
        assertEquals("STREAM-001@1.0|JOURNAL_ENTRY:E-1", supCap.getValue().get("dedupeKey"));
        Map<String, Object> d = captureDisposition();
        assertEquals(Boolean.TRUE, d.get("overrideFlag"));
        assertEquals(supCap.getValue().get("suppressionId"), d.get("suppressionId"));
        verify(dm).insertAuditLog(eq("ALERT_SUPPRESS_OVERRIDE"), eq("alice"), eq("REALTIME_ALERT"), eq(ID), anyString());
        verify(dm).insertOutbox(anyString(), eq(ID), eq("ALERT.DISPOSITIONED"), anyString(), anyString());
    }

    @Test
    void mediumSuppressAllowedWithDisposeAndRejectsOutOfRangeWindow() {
        Map<String, Object> a = alert("MEDIUM", "OPEN");
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(a);
        DispositionRequest r = req("SUPPRESS", "r-sup");
        r.setReason("maintenance");
        r.setSuppressedUntil(LocalDateTime.now().minusMinutes(1).toString());
        BizException ex = assertThrows(BizException.class, () -> svc.dispose(ID, r, "alice", ROLES));
        assertTrue(ex.getMessage().contains("72 小时"));
        r.setSuppressedUntil(LocalDateTime.now().plusHours(73).toString());
        assertThrows(BizException.class, () -> svc.dispose(ID, r, "alice", ROLES));
        r.setSuppressedUntil(LocalDateTime.now().plusHours(1).toString());
        svc.dispose(ID, r, "alice", ROLES);
        Map<String, Object> d = captureDisposition();
        assertEquals(Boolean.FALSE, d.get("overrideFlag"));
        verify(dm).insertAuditLog(eq("ALERT_SUPPRESS"), eq("alice"), eq("REALTIME_ALERT"), eq(ID), anyString());
    }

    @Test
    void revokeSuppressionRecomputesUntilAndUpdatesSuppressionRow() {
        Map<String, Object> a = alert("MEDIUM", "OPEN");
        a.put("suppressedUntil", LocalDateTime.now().plusHours(2));
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(a);
        when(dm.revokeSuppression(eq("ASP-1"), eq(ID), any(), eq("alice"), any())).thenReturn(1);
        when(dm.selectMaxActiveSuppressedUntil(anyString(), any())).thenReturn(null);
        DispositionRequest r = req("REVOKE_SUPPRESSION", "r-rev");
        r.setSuppressionId("ASP-1");
        Map<String, Object> res = svc.dispose(ID, r, "alice", ROLES);
        assertEquals("OPEN", res.get("status"));
        assertNull(lastUpdated().get("suppressedUntil"));
        assertEquals("ASP-1", captureDisposition().get("suppressionId"));
        verify(dm).insertAuditLog(eq("ALERT_REVOKE_SUPPRESSION"), eq("alice"), eq("REALTIME_ALERT"), eq(ID), anyString());
    }

    @Test
    void revokeSuppressionMissingOrAlreadyRevokedIsRejected() {
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(alert("MEDIUM", "OPEN"));
        when(dm.revokeSuppression(eq("ASP-x"), eq(ID), any(), eq("alice"), any())).thenReturn(0);
        DispositionRequest r = req("REVOKE_SUPPRESSION", "r-rev");
        r.setSuppressionId("ASP-x");
        BizException ex = assertThrows(BizException.class, () -> svc.dispose(ID, r, "alice", ROLES));
        assertTrue(ex.getMessage().contains("抑制记录不存在或已撤销"));
        verify(dm, never()).insertDisposition(anyMap());
    }

    @Test
    void duplicateCloseNeedsExistingDifferentTarget() {
        Map<String, Object> a = alert("MEDIUM", "OPEN");
        a.put("ruleCode", "BIG_AMOUNT");
        when(alertMapper.selectAlertForUpdate(ID)).thenReturn(a);
        when(alertMapper.selectRule("BIG_AMOUNT", "1.0")).thenReturn(rule(0));
        DispositionRequest r = req("REQUEST_CLOSE", "r-dup");
        r.setCloseResult("DUPLICATE"); r.setReason("dup"); r.setBasis("basis");
        BizException ex = assertThrows(BizException.class, () -> svc.dispose(ID, r, "alice", ROLES));
        assertTrue(ex.getMessage().contains("duplicateOfAlertId"));
        r.setDuplicateOfAlertId(ID);
        ex = assertThrows(BizException.class, () -> svc.dispose(ID, r, "alice", ROLES));
        assertTrue(ex.getMessage().contains("不能是当前告警"));
        r.setDuplicateOfAlertId("ALT-other");
        when(alertMapper.countAlert("ALT-other")).thenReturn(0);
        ex = assertThrows(BizException.class, () -> svc.dispose(ID, r, "alice", ROLES));
        assertTrue(ex.getMessage().contains("不存在"));
        when(alertMapper.countAlert("ALT-other")).thenReturn(1);
        Map<String, Object> res = svc.dispose(ID, r, "alice", ROLES);
        assertEquals("DUPLICATE", res.get("status"));
        assertEquals("ALT-other", captureDisposition().get("duplicateOfAlertId"));
    }

    @Test
    void legacyAlertKeyCannotBeDisposed() {
        BizException ex = assertThrows(BizException.class,
                () -> svc.dispose("LEGACY_AUDIT:ST-1", req("ACKNOWLEDGE", "r1"), "alice", ROLES));
        assertTrue(ex.getMessage().contains("旧表（只读）"));
        verifyNoInteractions(alertMapper, dm);
    }

    @Test
    void unknownAlertReturnsNotFound() {
        when(alertMapper.selectAlertForUpdate("ALT-missing")).thenReturn(null);
        BizException ex = assertThrows(BizException.class,
                () -> svc.dispose("ALT-missing", req("ACKNOWLEDGE", "r1"), "alice", ROLES));
        assertTrue(ex.getMessage().contains("告警不存在"));
    }
}
