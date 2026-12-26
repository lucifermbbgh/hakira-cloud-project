package com.hakira.ledger.quant.market.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.alert.support.AlertTime;
import com.hakira.ledger.quant.market.mapper.MarketQuoteMapper;
import com.hakira.ledger.quant.market.mapper.MarketSummaryMapper;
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
import java.util.Map;
import java.util.Set;

/** PHASE3-04 B2 GET /quant/market/quotes：有效范围最新快照 + 新鲜度/会话/来源健康（Clock 注入，支持 asOf）。 */
@Service
@RequiredArgsConstructor
public class MarketQuoteService {
    private static final String QUOTE_SOURCE_KEY = "EASTMONEY_PUSH2_QUOTE";

    private final MarketWatchlistService watchlistService;
    private final MarketQuoteMapper quoteMapper;
    private final MarketSummaryMapper summaryMapper;
    private final MarketSessionResolver sessionResolver;
    private final ObjectMapper objectMapper;
    private final Clock marketClock;

    @Value("${market.quote-stale-after-seconds:300}")
    private int staleAfterSeconds = 300;

    private static String str(Object v) { return v == null ? null : String.valueOf(v); }

    private static Boolean parseBoolObj(String raw, String field) {
        if (raw == null || raw.isBlank()) return null;
        String t = raw.trim();
        if ("true".equalsIgnoreCase(t)) return Boolean.TRUE;
        if ("false".equalsIgnoreCase(t)) return Boolean.FALSE;
        throw new BizException(BizErrorCode.BIZ_ERROR, field + " 仅支持 true/false");
    }

    /** 以 now/asOf 计算全部有效范围代码的 items（含 snapshot/freshness）。 */
    public List<Map<String, Object>> itemsForRef(LocalDateTime now, LocalDateTime asOf) {
        LocalDateTime ref = asOf != null ? asOf : now;
        Map<String, Object> session = sessionResolver.resolve(ref);
        String phase = str(session.get("sessionPhase"));
        List<Map<String, Object>> baseItems = watchlistService.effectiveItems();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> base : baseItems) {
            String code = str(base.get("code"));
            Map<String, Object> snapRaw = quoteMapper.selectLatestSnapshot(code, asOf);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", code);
            item.put("name", base.get("name"));
            item.put("market", base.get("market"));
            item.put("assetType", base.get("assetType"));
            item.put("inScope", base.get("inScope"));
            item.put("sources", base.get("sources"));
            item.put("holdings", base.get("holdings"));
            item.put("manual", base.get("manual"));
            item.put("thresholds", base.get("thresholds"));
            item.put("snapshot", MarketSupport.snapshotView(snapRaw));
            Map<String, Object> fr = MarketSupport.freshness(snapRaw, phase, ref, staleAfterSeconds);
            item.put("dataAgeSeconds", fr.get("dataAgeSeconds"));
            item.put("fetchedAgeSeconds", fr.get("fetchedAgeSeconds"));
            item.put("sessionPhase", phase);
            item.put("freshness", fr.get("freshness"));
            item.put("stale", fr.get("stale"));
            item.put("staleReason", fr.get("staleReason"));
            out.add(item);
        }
        return out;
    }

    public Map<String, Object> list(String codeRaw, String staleRaw, String asOfRaw, Integer limitRaw,
            Integer offsetRaw, String roles) {
        MarketPermission.requireAlertView(roles);
        LocalDateTime now = MarketSupport.now(marketClock);
        LocalDateTime asOf = AlertTime.parseAsOf(asOfRaw, now);
        Boolean staleFilter = parseBoolObj(staleRaw, "stale");
        int limit = limitRaw == null ? 100 : limitRaw;
        if (limit < 1 || limit > 500) throw new BizException(BizErrorCode.BIZ_ERROR, "limit 必须在 1–500");
        int offset = offsetRaw == null ? 0 : offsetRaw;
        if (offset < 0) throw new BizException(BizErrorCode.BIZ_ERROR, "offset 不能为负");
        List<String> codes = MarketSupport.csv(codeRaw);
        for (String c : codes) {
            if (!MarketSupport.validCode(c)) throw new BizException(BizErrorCode.BIZ_ERROR, "code 格式非法: " + c);
        }
        Set<String> codeSet = codes.isEmpty() ? null : new LinkedHashSet<>(codes);
        LocalDateTime ref = asOf != null ? asOf : now;
        Map<String, Object> session = sessionResolver.resolve(ref);
        List<Map<String, Object>> all = itemsForRef(now, asOf);
        List<Map<String, Object>> filtered = new ArrayList<>();
        for (Map<String, Object> item : all) {
            if (codeSet != null && !codeSet.contains(str(item.get("code")))) continue;
            if (staleFilter != null && staleFilter != Boolean.TRUE.equals(item.get("stale"))) continue;
            filtered.add(item);
        }
        int total = filtered.size();
        int from = Math.min(offset, total);
        int to = Math.min(from + limit, total);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("generatedAt", AlertTime.iso(now));
        data.put("asOf", AlertTime.iso(asOf));
        data.put("source", MarketSupport.POC_QUOTE);
        data.put("isPoc", true);
        data.put("sessionPhase", session.get("sessionPhase"));
        data.put("calendarCovered", session.get("calendarCovered"));
        Map<String, Object> sourceHealth = new LinkedHashMap<>();
        sourceHealth.put("quotes", MarketSupport.sourceHealth(summaryMapper.listSourceStates(), QUOTE_SOURCE_KEY, objectMapper));
        data.put("sourceHealth", sourceHealth);
        data.put("coverage", MarketSupport.coverage(watchlistService.effectiveItems()));
        data.put("notice", MarketSupport.NOTICE_QUOTE);
        data.put("items", new ArrayList<>(filtered.subList(from, to)));
        data.put("limit", limit);
        data.put("offset", offset);
        data.put("total", total);
        return data;
    }
}
