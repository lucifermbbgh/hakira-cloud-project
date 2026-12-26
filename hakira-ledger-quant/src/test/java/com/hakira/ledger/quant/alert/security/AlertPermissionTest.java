package com.hakira.ledger.quant.alert.security;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AlertPermissionTest extends SurefireWarmupBase {

    private static final String ALL = "ALERT_VIEW,ALERT_DISPOSE,ALERT_CLOSE_REVIEW,RISK_OVERRIDE";

    @Test
    void requireMessagesAndErrorCode() {
        assertDoesNotThrow(() -> AlertPermission.require(ALL, AlertPermission.ALERT_VIEW));
        BizException ex = assertThrows(BizException.class, () -> AlertPermission.require("QUANT_VIEW", AlertPermission.ALERT_VIEW));
        assertEquals("1000", ex.getErrorCode());
        assertTrue(ex.getMessage().contains("无权限: 需要权限 ALERT_VIEW（请重新登录以刷新权限）"));
        assertFalse(AlertPermission.has(null, "ALERT_VIEW"));
        assertFalse(AlertPermission.has(" ALERT_VIEWX , XALERT_VIEW", "ALERT_VIEW"));
        assertTrue(AlertPermission.has(" QUANT_VIEW , ALERT_VIEW ", "ALERT_VIEW"));
    }

    @Test
    void permissionsMapHasFourBooleans() {
        Map<String, Object> p = AlertPermission.permissions("ALERT_VIEW,ALERT_CLOSE_REVIEW");
        assertEquals(true, p.get("alertView"));
        assertEquals(false, p.get("alertDispose"));
        assertEquals(true, p.get("alertCloseReview"));
        assertEquals(false, p.get("riskOverride"));
    }

    private static Map<String, Object> find(List<Map<String, Object>> list, String action) {
        for (Map<String, Object> m : list) if (action.equals(m.get("action"))) return m;
        throw new AssertionError("missing action " + action);
    }

    @Test
    void allowedActionsFollowStatusPermissionAndScope() {
        List<Map<String, Object>> actions = AlertPermission.allowedActions("OPEN", null, "alice", null,
                "ALERT_VIEW,ALERT_DISPOSE", "MEDIUM", false);
        for (String a : List.of("ACKNOWLEDGE", "CLAIM", "ASSIGN", "START", "COMMENT", "ESCALATE",
                "REQUEST_RECHECK", "REQUEST_CLOSE", "SUPPRESS")) {
            assertEquals(true, find(actions, a).get("allowed"), a);
            assertNull(find(actions, a).get("reason"));
        }
        assertEquals(false, find(actions, "REVIEW_CLOSE").get("allowed"));
        assertEquals(false, find(actions, "WITHDRAW_CLOSE_REQUEST").get("allowed"));
        assertEquals(false, find(actions, "REVOKE_SUPPRESSION").get("allowed"));
        assertEquals("无活跃抑制", find(actions, "REVOKE_SUPPRESSION").get("reason"));

        List<String> names = AlertPermission.allowedActionNames("OPEN", null, "alice", null,
                "ALERT_VIEW,ALERT_DISPOSE", "MEDIUM", false);
        assertTrue(names.contains("START"));
        assertFalse(names.contains("REVIEW_CLOSE"));
    }

    @Test
    void highRiskSuppressAndOverrideRequireSeparatePermission() {
        List<Map<String, Object>> high = AlertPermission.allowedActions("OPEN", null, "alice", null,
                "ALERT_DISPOSE", "HIGH", false);
        assertEquals(false, find(high, "SUPPRESS").get("allowed"));
        assertTrue(String.valueOf(find(high, "SUPPRESS").get("reason")).contains("RISK_OVERRIDE"));
        List<Map<String, Object>> withOverride = AlertPermission.allowedActions("OPEN", null, "alice", null,
                "ALERT_DISPOSE,RISK_OVERRIDE", "CRITICAL", true);
        assertEquals(true, find(withOverride, "SUPPRESS").get("allowed"));
        assertEquals(true, find(withOverride, "REVOKE_SUPPRESSION").get("allowed"));
    }

    @Test
    void pendingReviewAllowsOnlyAcknowledgeCommentEscalateRecheckAndReviewerActions() {
        List<Map<String, Object>> list = AlertPermission.allowedActions("PENDING_REVIEW", "bob", "alice", "bob",
                ALL, "HIGH", true);
        assertEquals(true, find(list, "ACKNOWLEDGE").get("allowed"));
        assertEquals(true, find(list, "COMMENT").get("allowed"));
        assertEquals(true, find(list, "ESCALATE").get("allowed"));
        assertEquals(true, find(list, "REQUEST_RECHECK").get("allowed"));
        assertEquals(false, find(list, "CLAIM").get("allowed"));
        assertEquals(false, find(list, "ASSIGN").get("allowed"));
        assertEquals(false, find(list, "START").get("allowed"));
        assertEquals(false, find(list, "REQUEST_CLOSE").get("allowed"));
        assertEquals(true, find(list, "REVIEW_CLOSE").get("allowed"));
        assertEquals(true, find(list, "WITHDRAW_CLOSE_REQUEST").get("allowed"));
        List<Map<String, Object>> samePerson = AlertPermission.allowedActions("PENDING_REVIEW", "bob", "bob", "bob",
                ALL, "HIGH", false);
        assertEquals(false, find(samePerson, "REVIEW_CLOSE").get("allowed"));
        assertEquals("复核人不能是申请人", find(samePerson, "REVIEW_CLOSE").get("reason"));
        List<Map<String, Object>> noOperator = AlertPermission.allowedActions("PENDING_REVIEW", "bob", null, "bob", ALL,
                "HIGH", false);
        assertEquals(false, find(noOperator, "REVIEW_CLOSE").get("allowed"));
        assertNotNull(find(noOperator, "REVIEW_CLOSE").get("reason"));
    }

    @Test
    void terminalAndOwnerRestrictions() {
        List<Map<String, Object>> terminal = AlertPermission.allowedActions("RESOLVED", "bob", "alice", null, ALL,
                "HIGH", false);
        assertFalse(Boolean.TRUE.equals(find(terminal, "ACKNOWLEDGE").get("allowed")));
        assertFalse(Boolean.TRUE.equals(find(terminal, "START").get("allowed")));
        assertFalse(Boolean.TRUE.equals(find(terminal, "REQUEST_CLOSE").get("allowed")));
        assertEquals(true, find(terminal, "COMMENT").get("allowed"));
        assertEquals(true, find(terminal, "SUPPRESS").get("allowed"));
        List<Map<String, Object>> claim = AlertPermission.allowedActions("OPEN", "bob", "alice", null,
                "ALERT_DISPOSE", "LOW", false);
        assertEquals(false, find(claim, "CLAIM").get("allowed"));
        assertNotNull(find(claim, "CLAIM").get("reason"));
        assertEquals(true, find(claim, "ASSIGN").get("allowed"));
        List<Map<String, Object>> noPerm = AlertPermission.allowedActions("OPEN", null, "alice", null,
                "ALERT_VIEW", "MEDIUM", false);
        assertEquals("需要权限 ALERT_DISPOSE", find(noPerm, "ACKNOWLEDGE").get("reason"));
    }
}
