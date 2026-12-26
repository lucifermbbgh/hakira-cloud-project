package com.hakira.ledger.quant.market.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.alert.support.AlertJson;
import com.hakira.ledger.quant.alert.support.AlertTime;
import com.hakira.ledger.quant.market.dto.WatchlistUpsertRequest;
import com.hakira.ledger.quant.market.mapper.MarketWatchlistMapper;
import com.hakira.ledger.quant.market.security.MarketPermission;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** PHASE3-04 B2 关注列表：有效范围 = 持仓(qty_total>0) ∪ 启用手工关注；手工阈值 UPSERT/DELETE + audit_log 同事务。 */
@Service
@RequiredArgsConstructor
public class MarketWatchlistService {
    private final MarketWatchlistMapper mapper;
    private final ObjectMapper objectMapper;
    private final Clock marketClock;

    private static String str(Object v) { return v == null ? null : String.valueOf(v); }

    public Set<String> effectiveCodes() {
        Set<String> codes = new TreeSet<>();
        for (Map<String, Object> p : mapper.listActivePositions()) codes.add(str(p.get("code")));
        for (Map<String, Object> m : mapper.listActiveManual()) codes.add(str(m.get("code")));
        return codes;
    }

    private String defaultChangePctAbs() {
        try {
            Map<String, Object> r = mapper.selectDailyMoveRuleParams();
            if (r != null) {
                Map<String, Object> p = AlertJson.asMap(r.get("paramsJson"), objectMapper);
                if (p != null && p.get("changePctAbsGte") != null) return String.valueOf(p.get("changePctAbsGte"));
            }
        } catch (Exception ignored) { }
        return "5.0";
    }

    private static Map<String, Object> manualView(Map<String, Object> row) {
        if (row == null) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", row.get("enabled") == null || MarketSupport.bool(row.get("enabled")));
        m.put("alertBelowPrice", MarketSupport.normPrice(row.get("alertBelowPrice")));
        m.put("alertAbovePrice", MarketSupport.normPrice(row.get("alertAbovePrice")));
        m.put("changePctAbs", MarketSupport.normPct(row.get("changePctAbs")));
        m.put("note", row.get("note"));
        m.put("updatedBy", row.get("updatedBy"));
        m.put("updatedAt", AlertTime.iso(row.get("updatedAt")));
        return m;
    }

    private static Map<String, Object> thresholdsView(Map<String, Object> manual, String defaultPct) {
        Map<String, Object> t = new LinkedHashMap<>();
        Object manualPct = manual == null ? null : manual.get("changePctAbs");
        t.put("alertBelowPrice", manual == null ? null : manual.get("alertBelowPrice"));
        t.put("alertAbovePrice", manual == null ? null : manual.get("alertAbovePrice"));
        t.put("changePctAbs", manualPct);
        t.put("changePctAbsEffective", manualPct != null ? manualPct : defaultPct);
        t.put("changePctAbsSource", manualPct != null ? "WATCH_ITEM" : "RULE_DEFAULT");
        return t;
    }

    /** 有效范围代码的完整视图（供 quotes / announcement 详情 / 证据 current 复用）。 */
    public List<Map<String, Object>> effectiveItems() {
        return itemsFor(new LinkedHashSet<>(effectiveCodes()));
    }

    /** 返回指定代码在有效范围内的视图（不在范围或不存在 → null）。 */
    public Map<String, Object> effectiveItem(String code) {
        if (code == null || !effectiveCodes().contains(code)) return null;
        List<Map<String, Object>> list = itemsFor(Set.of(code));
        return list.isEmpty() ? null : list.get(0);
    }

    private List<Map<String, Object>> itemsFor(Set<String> codes) {
        List<Map<String, Object>> positions = mapper.listActivePositions();
        List<Map<String, Object>> manuals = mapper.listActiveManual();
        List<Map<String, Object>> instruments = mapper.listInstruments();
        Map<String, List<Map<String, Object>>> posByCode = new LinkedHashMap<>();
        for (Map<String, Object> p : positions) {
            posByCode.computeIfAbsent(str(p.get("code")), k -> new ArrayList<>()).add(p);
        }
        Map<String, Map<String, Object>> manualByCode = new LinkedHashMap<>();
        for (Map<String, Object> m : manuals) manualByCode.put(str(m.get("code")), m);
        Map<String, Map<String, Object>> instrumentByCode = new LinkedHashMap<>();
        for (Map<String, Object> i : instruments) instrumentByCode.put(str(i.get("code")), i);
        Map<String, List<String>> portfoliosByAccount = new LinkedHashMap<>();
        for (Map<String, Object> p : mapper.listActivePortfolios()) {
            portfoliosByAccount.computeIfAbsent(str(p.get("accountId")), k -> new ArrayList<>()).add(str(p.get("portfolioId")));
        }
        Map<String, Set<String>> itemPortfoliosByCode = new LinkedHashMap<>();
        for (Map<String, Object> it : mapper.listEnabledPortfolioItems()) {
            itemPortfoliosByCode.computeIfAbsent(str(it.get("code")), k -> new LinkedHashSet<>()).add(str(it.get("portfolioId")));
        }
        String defaultPct = defaultChangePctAbs();
        List<Map<String, Object>> out = new ArrayList<>();
        for (String code : codes) {
            List<Map<String, Object>> ph = posByCode.getOrDefault(code, List.of());
            Map<String, Object> manualRow = manualByCode.get(code);
            if (ph.isEmpty() && manualRow == null) continue;
            Map<String, Object> inst = instrumentByCode.get(code);
            List<Map<String, Object>> holdings = new ArrayList<>();
            for (Map<String, Object> p : ph) {
                String accountId = str(p.get("accountId"));
                Map<String, Object> h = new LinkedHashMap<>();
                h.put("accountId", accountId);
                h.put("accountName", p.get("accountName"));
                h.put("qtyTotal", MarketSupport.intVal(p.get("qtyTotal")));
                h.put("qtyAvailable", MarketSupport.intVal(p.get("qtyAvailable")));
                h.put("costPrice", MarketSupport.plain(p.get("costPrice")));
                List<String> pids = new ArrayList<>(portfoliosByAccount.getOrDefault(accountId, List.of()));
                List<String> itemPids = new ArrayList<>();
                Set<String> withCode = itemPortfoliosByCode.get(code);
                if (withCode != null) for (String pid : pids) if (withCode.contains(pid)) itemPids.add(pid);
                h.put("portfolioIds", pids);
                h.put("portfolioItemIds", itemPids);
                holdings.add(h);
            }
            Map<String, Object> manual = manualView(manualRow);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", code);
            item.put("name", inst == null ? null : inst.get("name"));
            item.put("market", inst == null ? null : inst.get("market"));
            item.put("assetType", inst == null ? null : inst.get("assetType"));
            item.put("inScope", true);
            List<String> sources = new ArrayList<>();
            if (!holdings.isEmpty()) sources.add("HOLDING");
            if (manual != null) sources.add("MANUAL");
            item.put("sources", sources);
            item.put("holdings", holdings);
            item.put("manual", manual);
            item.put("thresholds", thresholdsView(manual, defaultPct));
            out.add(item);
        }
        return out;
    }

    public Map<String, Object> list(String sourceRaw, Integer limitRaw, Integer offsetRaw, String roles) {
        MarketPermission.requireAlertView(roles);
        String source = sourceRaw == null || sourceRaw.isBlank() ? "ALL" : sourceRaw.trim().toUpperCase();
        if (!Set.of("ALL", "HOLDING", "MANUAL").contains(source)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "source 仅支持 ALL/HOLDING/MANUAL");
        }
        int limit = limitRaw == null ? 100 : limitRaw;
        if (limit < 1 || limit > 500) throw new BizException(BizErrorCode.BIZ_ERROR, "limit 必须在 1–500");
        int offset = offsetRaw == null ? 0 : offsetRaw;
        if (offset < 0) throw new BizException(BizErrorCode.BIZ_ERROR, "offset 不能为负");
        List<Map<String, Object>> all = itemsFor(new TreeSet<>(effectiveCodes()));
        List<Map<String, Object>> filtered = new ArrayList<>();
        for (Map<String, Object> it : all) {
            if ("HOLDING".equals(source) && ((List<?>) it.get("holdings")).isEmpty()) continue;
            if ("MANUAL".equals(source) && it.get("manual") == null) continue;
            filtered.add(it);
        }
        int total = filtered.size();
        int from = Math.min(offset, total);
        int to = Math.min(from + limit, total);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", new ArrayList<>(filtered.subList(from, to)));
        data.put("limit", limit);
        data.put("offset", offset);
        data.put("total", total);
        data.put("generatedAt", AlertTime.iso(MarketSupport.now(marketClock)));
        return data;
    }

    private static BigDecimal optDecimal(String raw, String field) {
        if (raw == null || raw.isBlank()) return null;
        try { return new BigDecimal(raw.trim()); }
        catch (NumberFormatException e) { throw new BizException(BizErrorCode.BIZ_ERROR, field + " 格式非法: " + raw); }
    }

    private static void checkScale(BigDecimal v, String field, int max) {
        if (v != null && v.stripTrailingZeros().scale() > max) {
            throw new BizException(BizErrorCode.BIZ_ERROR, field + " 最多 " + max + " 位小数");
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> upsert(String codeRaw, WatchlistUpsertRequest req, String operatorRaw, String roles) {
        MarketPermission.require(roles, MarketPermission.WATCHLIST_MANAGE);
        String operator = operatorRaw == null || operatorRaw.isBlank() ? null : operatorRaw.trim();
        if (operator == null) throw new BizException(BizErrorCode.BIZ_ERROR, "缺少 X-User-Name");
        String code = codeRaw == null ? null : codeRaw.trim();
        if (!MarketSupport.validCode(code)) throw new BizException(BizErrorCode.BIZ_ERROR, "code 格式非法: " + codeRaw);
        boolean exists = false;
        for (Map<String, Object> i : mapper.listInstruments()) if (code.equals(str(i.get("code")))) { exists = true; break; }
        if (!exists) throw new BizException(BizErrorCode.BIZ_ERROR, "代码不存在: " + code);
        WatchlistUpsertRequest r = req == null ? new WatchlistUpsertRequest() : req;
        BigDecimal below = optDecimal(r.getAlertBelowPrice(), "alertBelowPrice");
        BigDecimal above = optDecimal(r.getAlertAbovePrice(), "alertAbovePrice");
        BigDecimal change = optDecimal(r.getChangePctAbs(), "changePctAbs");
        if (below != null && below.signum() <= 0) throw new BizException(BizErrorCode.BIZ_ERROR, "alertBelowPrice 必须 > 0");
        if (above != null && above.signum() <= 0) throw new BizException(BizErrorCode.BIZ_ERROR, "alertAbovePrice 必须 > 0");
        if (below != null && above != null && below.compareTo(above) >= 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "阈值不合法：alertBelowPrice 必须小于 alertAbovePrice");
        }
        if (change != null && (change.signum() <= 0 || change.compareTo(new BigDecimal("50")) > 0)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "changePctAbs 必须在 (0,50] 内");
        }
        checkScale(below, "alertBelowPrice", 4);
        checkScale(above, "alertAbovePrice", 4);
        checkScale(change, "changePctAbs", 4);
        String note = r.getNote();
        if (note != null && note.length() > 500) throw new BizException(BizErrorCode.BIZ_ERROR, "note 过长（最多 500）");
        if (note != null && note.isEmpty()) note = null;
        boolean created = mapper.selectWatchItem(code) == null;
        mapper.upsertWatchItem(code, below, above, change, note, operator);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("alertBelowPrice", below == null ? null : below.toPlainString());
        detail.put("alertAbovePrice", above == null ? null : above.toPlainString());
        detail.put("changePctAbs", change == null ? null : change.toPlainString());
        detail.put("note", note);
        detail.put("created", created);
        String detailJson = AlertJson.write(detail, objectMapper);
        if (detailJson.length() > 500) detailJson = detailJson.substring(0, 500);
        mapper.insertAuditLog("MARKET_WATCHLIST_UPSERT", operator, "MARKET_WATCH_ITEM", code, detailJson);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", code);
        out.put("action", created ? "CREATED" : "UPDATED");
        out.put("manual", manualView(mapper.selectWatchItem(code)));
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> delete(String codeRaw, String operatorRaw, String roles) {
        MarketPermission.require(roles, MarketPermission.WATCHLIST_MANAGE);
        String operator = operatorRaw == null || operatorRaw.isBlank() ? null : operatorRaw.trim();
        if (operator == null) throw new BizException(BizErrorCode.BIZ_ERROR, "缺少 X-User-Name");
        String code = codeRaw == null ? null : codeRaw.trim();
        if (!MarketSupport.validCode(code)) throw new BizException(BizErrorCode.BIZ_ERROR, "code 格式非法: " + codeRaw);
        int n = mapper.deleteWatchItem(code);
        boolean deleted = n > 0;
        String detail = AlertJson.write(Map.of("deleted", deleted), objectMapper);
        mapper.insertAuditLog("MARKET_WATCHLIST_DELETE", operator, "MARKET_WATCH_ITEM", code, detail);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", code);
        out.put("deleted", deleted);
        return out;
    }

    /** 当前（现在）的持仓/手工/阈值上下文：证据 current 节点用。 */
    public Map<String, Object> currentContext(String code) {
        Map<String, Object> item = effectiveItem(code);
        if (item == null) return null;
        Map<String, Object> cur = new LinkedHashMap<>();
        cur.put("holdings", item.get("holdings"));
        cur.put("manual", item.get("manual"));
        cur.put("thresholds", item.get("thresholds"));
        return cur;
    }
}
