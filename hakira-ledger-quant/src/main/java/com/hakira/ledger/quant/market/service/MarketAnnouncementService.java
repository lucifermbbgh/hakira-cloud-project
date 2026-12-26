package com.hakira.ledger.quant.market.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.alert.support.AlertJson;
import com.hakira.ledger.quant.alert.support.AlertTime;
import com.hakira.ledger.quant.market.mapper.MarketAnnouncementMapper;
import com.hakira.ledger.quant.market.mapper.MarketQuoteMapper;
import com.hakira.ledger.quant.market.mapper.MarketWatchlistMapper;
import com.hakira.ledger.quant.market.security.MarketPermission;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** PHASE3-04 B2 公告列表/摘要/详情（只读；官方 secCode 关联；不产生情绪/预测字段）。 */
@Service
@RequiredArgsConstructor
public class MarketAnnouncementService {
    private static final Set<String> ALL_STATUSES = Set.of("PENDING_REVIEW", "REVIEWED", "MISASSOCIATED", "NOT_LINKED");
    private static final List<String> DEFAULT_STATUSES = List.of("PENDING_REVIEW", "REVIEWED", "MISASSOCIATED");

    private final MarketAnnouncementMapper mapper;
    private final MarketWatchlistMapper watchlistMapper;
    private final MarketQuoteMapper quoteMapper;
    private final MarketWatchlistService watchlistService;
    private final MarketSessionResolver sessionResolver;
    private final ObjectMapper objectMapper;
    private final Clock marketClock;

    @Value("${market.quote-stale-after-seconds:300}")
    private int staleAfterSeconds = 300;

    private static String str(Object v) { return v == null ? null : String.valueOf(v); }

    @SuppressWarnings("unchecked")
    private List<String> codesOf(Object codesJson) {
        List<String> out = new ArrayList<>();
        for (Object o : AlertJson.asList(codesJson, objectMapper)) if (o != null) out.add(String.valueOf(o));
        return out;
    }

    private Map<String, Object> listItem(Map<String, Object> r) {
        String key = str(r.get("announcementKey"));
        List<Map<String, Object>> links = mapper.listLinks(key);
        List<String> linkedCodes = new ArrayList<>();
        for (Map<String, Object> l : links) if ("ACTIVE".equals(str(l.get("linkStatus")))) linkedCodes.add(str(l.get("code")));
        Map<String, Object> it = new LinkedHashMap<>();
        it.put("announcementKey", key);
        it.put("source", r.get("source"));
        it.put("sourceAnnouncementId", r.get("sourceAnnouncementId"));
        it.put("title", r.get("title"));
        it.put("url", r.get("url"));
        it.put("pdfUrl", r.get("pdfUrl"));
        it.put("publishedAt", AlertTime.iso(r.get("publishedAt")));
        it.put("publishedAtPrecision", r.get("publishedAtPrecision"));
        it.put("latestFetchedAt", AlertTime.iso(r.get("latestFetchedAt")));
        it.put("firstVisibleAt", AlertTime.iso(r.get("firstVisibleAt")));
        it.put("revisionNo", r.get("latestRevisionNo"));
        it.put("latestContentHash", r.get("latestContentHash"));
        it.put("category", r.get("category"));
        it.put("categoryMethod", r.get("categoryMethod"));
        it.put("reviewStatus", r.get("reviewStatus"));
        it.put("pendingSince", AlertTime.iso(r.get("pendingSince")));
        it.put("reviewedBy", r.get("reviewedBy"));
        it.put("reviewedAt", AlertTime.iso(r.get("reviewedAt")));
        it.put("reviewNote", r.get("reviewNote"));
        it.put("codes", codesOf(r.get("codesJson")));
        it.put("linkCount", linkedCodes.size());
        it.put("linkedCodes", linkedCodes);
        return it;
    }

    public Map<String, Object> list(String statusRaw, String codeRaw, String fromRaw, String toRaw,
            String includeUnlinkedRaw, Integer limitRaw, Integer offsetRaw, String roles) {
        MarketPermission.requireAlertView(roles);
        List<String> statuses = new ArrayList<>();
        if (statusRaw != null && !statusRaw.isBlank()) {
            for (String s : MarketSupport.csv(statusRaw.toUpperCase(Locale.ROOT))) {
                if (!ALL_STATUSES.contains(s)) throw new BizException(BizErrorCode.BIZ_ERROR, "status 非法: " + s);
                if (!statuses.contains(s)) statuses.add(s);
            }
        } else {
            statuses.addAll(DEFAULT_STATUSES);
            if (includeUnlinkedRaw != null && !includeUnlinkedRaw.isBlank()) {
                if ("true".equalsIgnoreCase(includeUnlinkedRaw.trim())) statuses.add("NOT_LINKED");
                else if (!"false".equalsIgnoreCase(includeUnlinkedRaw.trim()))
                    throw new BizException(BizErrorCode.BIZ_ERROR, "includeUnlinked 仅支持 true/false");
            }
        }
        String code = codeRaw == null || codeRaw.isBlank() ? null : codeRaw.trim();
        if (code != null && !MarketSupport.validCode(code)) throw new BizException(BizErrorCode.BIZ_ERROR, "code 格式非法: " + codeRaw);
        LocalDateTime from = AlertTime.parse(fromRaw == null || fromRaw.isBlank() ? null : fromRaw.trim());
        LocalDateTime to = AlertTime.parse(toRaw == null || toRaw.isBlank() ? null : toRaw.trim());
        int limit = limitRaw == null ? 20 : limitRaw;
        if (limit < 1 || limit > 100) throw new BizException(BizErrorCode.BIZ_ERROR, "limit 必须在 1–100");
        int offset = offsetRaw == null ? 0 : offsetRaw;
        if (offset < 0) throw new BizException(BizErrorCode.BIZ_ERROR, "offset 不能为负");
        long total = mapper.countAnnouncements(statuses, code, from, to);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : mapper.listAnnouncements(statuses, code, from, to, limit, offset)) items.add(listItem(r));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("generatedAt", AlertTime.iso(MarketSupport.now(marketClock)));
        data.put("limit", limit);
        data.put("offset", offset);
        data.put("total", total);
        data.put("source", "CNINFO");
        data.put("isPoc", true);
        data.put("notice", MarketSupport.NOTICE_ANNOUNCEMENT);
        data.put("items", items);
        return data;
    }

    public Map<String, Object> summary(String roles) {
        MarketPermission.requireAlertView(roles);
        Map<String, Long> counts = new LinkedHashMap<>();
        for (Map<String, Object> r : mapper.countByReviewStatus()) {
            counts.put(str(r.get("reviewStatus")), ((Number) r.get("cnt")).longValue());
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("generatedAt", AlertTime.iso(MarketSupport.now(marketClock)));
        data.put("source", "CNINFO");
        data.put("isPoc", true);
        data.put("notice", MarketSupport.NOTICE_ANNOUNCEMENT);
        data.put("pendingReview", counts.getOrDefault("PENDING_REVIEW", 0L));
        data.put("reviewed", counts.getOrDefault("REVIEWED", 0L));
        data.put("misassociated", counts.getOrDefault("MISASSOCIATED", 0L));
        data.put("notLinked", counts.getOrDefault("NOT_LINKED", 0L));
        data.put("coverage", MarketSupport.coverage(watchlistService.effectiveItems()));
        return data;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> detail(String announcementKey, String roles) {
        MarketPermission.requireAlertView(roles);
        Map<String, Object> r = mapper.selectAnnouncement(announcementKey);
        if (r == null) throw new BizException(BizErrorCode.BIZ_ERROR, "未知公告: " + announcementKey);
        LocalDateTime now = MarketSupport.now(marketClock);
        Map<String, Object> session = sessionResolver.resolve(now);
        String phase = str(session.get("sessionPhase"));
        List<Map<String, Object>> linksRaw = mapper.listLinks(announcementKey);
        List<Map<String, Object>> links = new ArrayList<>();
        Map<String, Map<String, Object>> instrumentByCode = new LinkedHashMap<>();
        for (Map<String, Object> i : watchlistMapper.listInstruments()) instrumentByCode.put(str(i.get("code")), i);
        boolean hasUnwatchedLinkCode = false;
        List<Map<String, Object>> quoteContext = new ArrayList<>();
        for (Map<String, Object> l : linksRaw) {
            String code = str(l.get("code"));
            Map<String, Object> lv = new LinkedHashMap<>();
            lv.put("code", code);
            lv.put("name", l.get("name"));
            lv.put("market", l.get("market"));
            lv.put("linkStatus", l.get("linkStatus"));
            lv.put("linkRole", l.get("linkRole"));
            lv.put("linkedAt", AlertTime.iso(l.get("linkedAt")));
            lv.put("why", l.get("why"));
            Object hj = AlertJson.parse(l.get("holdingsJson"), objectMapper);
            lv.put("holdings", hj == null ? new ArrayList<>() : hj);
            lv.put("watch", AlertJson.parse(l.get("watchJson"), objectMapper));
            lv.put("misassociatedBy", l.get("misassociatedBy"));
            lv.put("misassociatedAt", AlertTime.iso(l.get("misassociatedAt")));
            lv.put("misassociatedReason", l.get("misassociatedReason"));
            links.add(lv);
            if (watchlistMapper.countActiveManual(code) == 0) hasUnwatchedLinkCode = true;
            Map<String, Object> snapRaw = quoteMapper.selectLatestSnapshot(code, null);
            Map<String, Object> fr = MarketSupport.freshness(snapRaw, phase, now, staleAfterSeconds);
            Map<String, Object> qc = new LinkedHashMap<>();
            qc.put("code", code);
            qc.put("snapshot", MarketSupport.snapshotView(snapRaw));
            qc.put("freshness", fr.get("freshness"));
            qc.put("note", "相关性不代表因果");
            quoteContext.add(qc);
        }
        List<String> codes = codesOf(r.get("codesJson"));
        List<String> unmapped = new ArrayList<>();
        for (String c : codes) {
            Map<String, Object> inst = instrumentByCode.get(c);
            if (inst == null || !"STOCK".equals(str(inst.get("assetType")))
                    || !("SSE".equals(str(inst.get("market"))) || "SZSE".equals(str(inst.get("market"))))) {
                unmapped.add(c);
            }
        }
        List<Map<String, Object>> reviews = new ArrayList<>();
        for (Map<String, Object> a : mapper.listReviewActions(announcementKey)) {
            Map<String, Object> rv = new LinkedHashMap<>();
            rv.put("seq", a.get("seq"));
            rv.put("actionId", a.get("actionId"));
            rv.put("action", a.get("action"));
            rv.put("code", a.get("code"));
            rv.put("operator", a.get("operator"));
            rv.put("note", a.get("note"));
            rv.put("reason", a.get("reason"));
            rv.put("fromStatus", a.get("fromStatus"));
            rv.put("toStatus", a.get("toStatus"));
            rv.put("createdAt", AlertTime.iso(a.get("createdAt")));
            reviews.add(rv);
        }
        List<Map<String, Object>> revisions = new ArrayList<>();
        for (Map<String, Object> v : mapper.listRevisions(announcementKey)) {
            Map<String, Object> rv = new LinkedHashMap<>();
            rv.put("revisionNo", v.get("revisionNo"));
            rv.put("contentHash", v.get("contentHash"));
            rv.put("title", v.get("title"));
            rv.put("fetchedAt", AlertTime.iso(v.get("fetchedAt")));
            rv.put("visibleAt", AlertTime.iso(v.get("visibleAt")));
            rv.put("eventId", v.get("eventId"));
            revisions.add(rv);
        }
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("quoteContext", quoteContext);
        evidence.put("sectorComparison", null);
        evidence.put("sectorComparisonUnavailableReason", "行业数据将在 PHASE3-07 接入");
        evidence.put("disclaimer", "相关性不代表因果；不构成投资建议");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("announcementKey", r.get("announcementKey"));
        data.put("source", r.get("source"));
        data.put("isPoc", true);
        data.put("sourceAnnouncementId", r.get("sourceAnnouncementId"));
        data.put("title", r.get("title"));
        data.put("url", r.get("url"));
        data.put("pdfUrl", r.get("pdfUrl"));
        data.put("publishedAt", AlertTime.iso(r.get("publishedAt")));
        data.put("publishedAtPrecision", r.get("publishedAtPrecision"));
        data.put("latestFetchedAt", AlertTime.iso(r.get("latestFetchedAt")));
        data.put("firstVisibleAt", AlertTime.iso(r.get("firstVisibleAt")));
        data.put("firstFetchedAt", AlertTime.iso(r.get("firstFetchedAt")));
        data.put("revisionNo", r.get("latestRevisionNo"));
        data.put("latestContentHash", r.get("latestContentHash"));
        data.put("category", r.get("category"));
        data.put("categoryMethod", r.get("categoryMethod"));
        data.put("categoryRuleVersion", r.get("categoryRuleVersion"));
        data.put("excerpt", r.get("excerpt"));
        data.put("codes", codes);
        data.put("unmappedCodes", unmapped);
        data.put("reviewStatus", r.get("reviewStatus"));
        data.put("pendingSince", AlertTime.iso(r.get("pendingSince")));
        data.put("reviewedBy", r.get("reviewedBy"));
        data.put("reviewedAt", AlertTime.iso(r.get("reviewedAt")));
        data.put("reviewNote", r.get("reviewNote"));
        data.put("links", links);
        data.put("inferences", new ArrayList<>());
        data.put("inferenceNotice", MarketSupport.INFERENCE_NOTICE);
        data.put("evidence", evidence);
        data.put("actions", MarketPermission.announcementActions(str(r.get("reviewStatus")), roles,
                str(r.get("url")), hasUnwatchedLinkCode));
        data.put("permissions", MarketPermission.announcementPermissions(roles));
        data.put("reviews", reviews);
        data.put("revisions", revisions);
        data.put("generatedAt", AlertTime.iso(now));
        data.put("notice", MarketSupport.NOTICE_ANNOUNCEMENT);
        return data;
    }
}
