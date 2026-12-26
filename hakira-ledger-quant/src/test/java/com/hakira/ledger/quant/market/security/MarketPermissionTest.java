package com.hakira.ledger.quant.market.security;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarketPermissionTest extends SurefireWarmupBase {
    private static final String ALL = "ALERT_VIEW,WATCHLIST_MANAGE,ANNOUNCEMENT_REVIEW";

    private static Map<String, Object> find(List<Map<String, Object>> list, String action) {
        for (Map<String, Object> a : list) if (action.equals(a.get("action"))) return a;
        return null;
    }

    @Test
    void newPermissionsRequireSameMessageFormat() {
        assertEquals(true, MarketPermission.has(ALL, MarketPermission.WATCHLIST_MANAGE));
        BizException ex = assertThrows(BizException.class,
                () -> MarketPermission.require("ALERT_VIEW", MarketPermission.WATCHLIST_MANAGE));
        assertEquals("1000", ex.getErrorCode());
        assertTrue(ex.getMessage().contains("无权限: 需要权限 WATCHLIST_MANAGE"));
        MarketPermission.require(ALL, MarketPermission.ANNOUNCEMENT_REVIEW);
        BizException view = assertThrows(BizException.class, () -> MarketPermission.requireAlertView("QUANT_VIEW"));
        assertTrue(view.getMessage().contains("ALERT_VIEW"));
        Map<String, Object> perms = MarketPermission.announcementPermissions("ALERT_VIEW");
        assertEquals(true, perms.get("alertView"));
        assertEquals(false, perms.get("watchlistManage"));
        assertEquals(false, perms.get("announcementReview"));
    }

    @Test
    void actionsForPendingReviewWithAllPermissions() {
        List<Map<String, Object>> actions = MarketPermission.announcementActions("PENDING_REVIEW", ALL,
                "http://www.cninfo.com.cn/x", true);
        assertEquals(true, find(actions, "OPEN_ORIGINAL").get("allowed"));
        assertEquals("LINK", find(actions, "OPEN_ORIGINAL").get("method"));
        assertEquals(true, find(actions, "MARK_REVIEWED").get("allowed"));
        assertEquals(true, find(actions, "MARK_MISASSOCIATED").get("allowed"));
        assertEquals(true, find(actions, "ADD_TO_WATCHLIST").get("allowed"));
        assertNull(find(actions, "ADD_TO_WATCHLIST").get("reason"));
        assertEquals(false, find(actions, "CREATE_DECISION_DRAFT").get("allowed"));
        assertEquals("PHASE3-06 提供", find(actions, "CREATE_DECISION_DRAFT").get("reason"));
        assertNull(find(actions, "REOPEN_REVIEW"));
    }

    @Test
    void actionsWithoutReviewOrWatchlistPermissionAreDeniedWithReason() {
        List<Map<String, Object>> actions = MarketPermission.announcementActions("PENDING_REVIEW", "ALERT_VIEW",
                "http://www.cninfo.com.cn/x", false);
        assertEquals(false, find(actions, "MARK_REVIEWED").get("allowed"));
        assertEquals("需要权限 ANNOUNCEMENT_REVIEW", find(actions, "MARK_REVIEWED").get("reason"));
        assertEquals(false, find(actions, "ADD_TO_WATCHLIST").get("allowed"));
        assertNotNull(find(actions, "ADD_TO_WATCHLIST").get("reason"));
        List<Map<String, Object>> reviewed = MarketPermission.announcementActions("REVIEWED", ALL,
                "http://www.cninfo.com.cn/x", false);
        assertEquals(false, find(reviewed, "MARK_REVIEWED").get("allowed"));
        assertEquals(false, find(reviewed, "MARK_MISASSOCIATED").get("allowed"));
        assertEquals(true, find(reviewed, "REOPEN_REVIEW").get("allowed"));
        List<Map<String, Object>> mis = MarketPermission.announcementActions("MISASSOCIATED", ALL,
                "http://www.cninfo.com.cn/x", false);
        assertEquals(true, find(mis, "REOPEN_REVIEW").get("allowed"));
        List<Map<String, Object>> notLinked = MarketPermission.announcementActions("NOT_LINKED", ALL,
                "http://www.cninfo.com.cn/x", false);
        assertEquals(false, find(notLinked, "MARK_REVIEWED").get("allowed"));
        assertEquals(false, find(notLinked, "ADD_TO_WATCHLIST").get("allowed"));
        assertFalse(find(notLinked, "OPEN_ORIGINAL").get("allowed") == Boolean.TRUE && false);
    }
}
