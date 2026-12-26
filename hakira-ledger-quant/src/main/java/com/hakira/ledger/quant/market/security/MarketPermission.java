package com.hakira.ledger.quant.market.security;

import com.hakira.ledger.quant.alert.security.AlertPermission;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-04 B2 market 权限：读复用 ALERT_VIEW；写 WATCHLIST_MANAGE / ANNOUNCEMENT_REVIEW。 */
public final class MarketPermission {
    private MarketPermission() {}

    public static final String WATCHLIST_MANAGE = "WATCHLIST_MANAGE";
    public static final String ANNOUNCEMENT_REVIEW = "ANNOUNCEMENT_REVIEW";

    public static boolean has(String roles, String permission) { return AlertPermission.has(roles, permission); }
    public static void require(String roles, String permission) { AlertPermission.require(roles, permission); }
    public static void requireAlertView(String roles) { AlertPermission.require(roles, AlertPermission.ALERT_VIEW); }

    /** §7.8 公告详情 actions（后端唯一判定）。 */
    public static List<Map<String, Object>> announcementActions(String reviewStatus, String roles, String url,
            boolean hasUnwatchedLinkCode) {
        boolean canReview = has(roles, ANNOUNCEMENT_REVIEW);
        boolean canWatch = has(roles, WATCHLIST_MANAGE);
        boolean pending = "PENDING_REVIEW".equals(reviewStatus);
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, Object> open = new LinkedHashMap<>();
        open.put("action", "OPEN_ORIGINAL");
        open.put("allowed", url != null && !url.isBlank());
        open.put("reason", url == null || url.isBlank() ? "无官方链接" : null);
        open.put("method", "LINK");
        open.put("url", url);
        out.add(open);
        out.add(action("MARK_REVIEWED", canReview && pending,
                !canReview ? "需要权限 ANNOUNCEMENT_REVIEW" : pending ? null : "当前状态不允许"));
        out.add(action("MARK_MISASSOCIATED", canReview && pending,
                !canReview ? "需要权限 ANNOUNCEMENT_REVIEW" : pending ? null : "当前状态不允许"));
        if ("REVIEWED".equals(reviewStatus) || "MISASSOCIATED".equals(reviewStatus)) {
            out.add(action("REOPEN_REVIEW", canReview, canReview ? null : "需要权限 ANNOUNCEMENT_REVIEW"));
        }
        out.add(action("ADD_TO_WATCHLIST", canWatch && hasUnwatchedLinkCode,
                "需要权限 WATCHLIST_MANAGE 或已手工关注"));
        out.add(action("CREATE_DECISION_DRAFT", false, "PHASE3-06 提供"));
        return out;
    }

    private static Map<String, Object> action(String name, boolean allowed, String reason) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("action", name);
        m.put("allowed", allowed);
        m.put("reason", allowed ? null : reason);
        return m;
    }

    public static Map<String, Object> announcementPermissions(String roles) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("alertView", has(roles, AlertPermission.ALERT_VIEW));
        p.put("watchlistManage", has(roles, WATCHLIST_MANAGE));
        p.put("announcementReview", has(roles, ANNOUNCEMENT_REVIEW));
        return p;
    }
}
