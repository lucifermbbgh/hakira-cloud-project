package com.hakira.ledger.quant.market.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.alert.support.AlertStatus;
import com.hakira.ledger.quant.alert.support.AlertTime;
import com.hakira.ledger.quant.market.mapper.MarketAnnouncementMapper;
import com.hakira.ledger.quant.market.mapper.MarketSummaryMapper;
import com.hakira.ledger.quant.market.security.MarketPermission;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-04 B2 GET /quant/market/summary：关注/行情/来源健康/告警/公告摘要（当前，无 asOf）。 */
@Service
@RequiredArgsConstructor
public class MarketSummaryService {
    private final MarketWatchlistService watchlistService;
    private final MarketQuoteService quoteService;
    private final MarketSummaryMapper summaryMapper;
    private final MarketAnnouncementMapper announcementMapper;
    private final MarketSessionResolver sessionResolver;
    private final ObjectMapper objectMapper;
    private final Clock marketClock;

    public Map<String, Object> summary(String roles) {
        MarketPermission.requireAlertView(roles);
        LocalDateTime now = MarketSupport.now(marketClock);
        Map<String, Object> session = sessionResolver.resolve(now);
        List<Map<String, Object>> eff = watchlistService.effectiveItems();
        List<Map<String, Object>> items = quoteService.itemsForRef(now, null);

        int holdingCodes = 0, manualCodes = 0;
        for (Map<String, Object> it : eff) {
            if (!((List<?>) it.get("holdings")).isEmpty()) holdingCodes++;
            if (it.get("manual") != null) manualCodes++;
        }
        int withSnapshot = 0, stale = 0, noSnapshotToday = 0, noData = 0;
        for (Map<String, Object> it : items) {
            if (it.get("snapshot") != null) withSnapshot++;
            if (Boolean.TRUE.equals(it.get("stale"))) stale++;
            if ("NO_SNAPSHOT_TODAY".equals(it.get("freshness"))) noSnapshotToday++;
            if ("NO_DATA".equals(it.get("freshness"))) noData++;
        }

        List<Map<String, Object>> states = summaryMapper.listSourceStates();
        Map<String, Object> sh = new LinkedHashMap<>();
        sh.put("quotes", MarketSupport.sourceHealth(states, "EASTMONEY_PUSH2_QUOTE", objectMapper));
        sh.put("announcements", MarketSupport.sourceHealth(states, "CNINFO_ANNOUNCEMENT", objectMapper));

        int active = 0, overdue = 0;
        Map<String, Object> bySeverity = new LinkedHashMap<>();
        for (String s : AlertStatus.SEVERITY_ORDER) bySeverity.put(s, 0);
        for (Map<String, Object> a : summaryMapper.listMarketFamilyAlerts()) {
            String status = MarketSupport.str(a.get("status"));
            if (!AlertStatus.isNonTerminal(status)) continue;
            active++;
            String sev = MarketSupport.str(a.get("severity"));
            if (sev != null && bySeverity.containsKey(sev)) bySeverity.put(sev, ((Number) bySeverity.get(sev)).intValue() + 1);
            LocalDateTime due = AlertTime.toLdt(a.get("dueAt"));
            if (due != null && now.isAfter(due)) overdue++;
        }
        Map<String, Object> alerts = new LinkedHashMap<>();
        alerts.put("active", active);
        alerts.put("bySeverity", bySeverity);
        alerts.put("overdue", overdue);

        Map<String, Long> ann = new LinkedHashMap<>();
        for (Map<String, Object> r : announcementMapper.countByReviewStatus()) {
            ann.put(MarketSupport.str(r.get("reviewStatus")), ((Number) r.get("cnt")).longValue());
        }
        Map<String, Object> coverage = MarketSupport.coverage(eff);
        Map<String, Object> announcements = new LinkedHashMap<>();
        announcements.put("pendingReview", ann.getOrDefault("PENDING_REVIEW", 0L));
        announcements.put("reviewed", ann.getOrDefault("REVIEWED", 0L));
        announcements.put("misassociated", ann.getOrDefault("MISASSOCIATED", 0L));
        announcements.put("notLinked", ann.getOrDefault("NOT_LINKED", 0L));
        announcements.put("coverage", coverage);
        announcements.put("uncoveredCodes", coverage.get("uncoveredCodes"));

        Map<String, Object> watchlist = new LinkedHashMap<>();
        watchlist.put("holdingCodes", holdingCodes);
        watchlist.put("manualCodes", manualCodes);
        watchlist.put("effectiveCodes", eff.size());
        Map<String, Object> quotes = new LinkedHashMap<>();
        quotes.put("withSnapshot", withSnapshot);
        quotes.put("stale", stale);
        quotes.put("noSnapshotToday", noSnapshotToday);
        quotes.put("noData", noData);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("generatedAt", AlertTime.iso(now));
        data.put("sessionPhase", session.get("sessionPhase"));
        data.put("calendarCovered", session.get("calendarCovered"));
        data.put("source", MarketSupport.POC_BOTH);
        data.put("isPoc", true);
        data.put("watchlist", watchlist);
        data.put("quotes", quotes);
        data.put("sourceHealth", sh);
        data.put("alerts", alerts);
        data.put("announcements", announcements);
        data.put("coverage", coverage);
        data.put("notice", MarketSupport.NOTICE_SUMMARY);
        return data;
    }
}
