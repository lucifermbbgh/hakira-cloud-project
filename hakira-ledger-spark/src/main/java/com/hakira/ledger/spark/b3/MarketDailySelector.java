package com.hakira.ledger.spark.b3;

import com.hakira.ledger.spark.job.EventChecksum;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** B3 行情日终选择、scope 元数据比较与 v2 canonical checksum。 */
public final class MarketDailySelector {
    private MarketDailySelector() {}

    public static List<String> sortedDistinct(Collection<String> codes) {
        TreeSet<String> s = new TreeSet<>();
        if (codes != null) for (String c : codes) if (c != null && !c.isBlank()) s.add(c);
        return new ArrayList<>(s);
    }

    public static List<MarketQuoteRow> inScope(List<MarketQuoteRow> rows, Collection<String> scopeCodes) {
        Set<String> scope = new HashSet<>(scopeCodes);
        List<MarketQuoteRow> out = new ArrayList<>();
        for (MarketQuoteRow r : rows) if (r.code() != null && scope.contains(r.code())) out.add(r);
        return out;
    }

    /** 每 code 取 (quote_time DESC, visible_at DESC, event_id DESC) 第一条；结果按 code 升序。 */
    public static List<MarketQuoteRow> selectLatest(List<MarketQuoteRow> rows) {
        Map<String, MarketQuoteRow> best = new LinkedHashMap<>();
        for (MarketQuoteRow r : rows) {
            if (r.code() == null) continue;
            MarketQuoteRow cur = best.get(r.code());
            if (cur == null || comparePreference(r, cur) < 0) best.put(r.code(), r);
        }
        List<MarketQuoteRow> out = new ArrayList<>(best.values());
        out.sort(Comparator.comparing(MarketQuoteRow::code));
        return out;
    }

    private static int comparePreference(MarketQuoteRow a, MarketQuoteRow b) {
        int c = cmpDescNullLast(a.quoteTime(), b.quoteTime()); if (c != 0) return c;
        c = cmpDescNullLast(a.visibleAt(), b.visibleAt()); if (c != 0) return c;
        String ae = a.eventId() == null ? "" : a.eventId();
        String be = b.eventId() == null ? "" : b.eventId();
        return be.compareTo(ae); // event_id DESC
    }

    private static int cmpDescNullLast(LocalDateTime a, LocalDateTime b) {
        if (a == null && b == null) return 0;
        if (a == null) return 1;
        if (b == null) return -1;
        return b.compareTo(a);
    }

    public static List<String> missingCodes(List<String> scopeCodes, List<MarketQuoteRow> selected) {
        Set<String> have = new HashSet<>();
        for (MarketQuoteRow r : selected) if (r.code() != null) have.add(r.code());
        List<String> out = new ArrayList<>();
        for (String c : sortedDistinct(scopeCodes)) if (!have.contains(c)) out.add(c);
        return out;
    }

    /** v1.1 checksum v2：覆盖 scope/missing/selected 排序与口径版本；不包含 scopeCapturedAt。 */
    public static String checksum(LocalDate tradeDate, LocalDateTime asOf, List<String> scopeCodes,
                                  List<String> missingCodes, List<MarketQuoteRow> selected) {
        List<MarketQuoteRow> sel = new ArrayList<>(selected);
        sel.sort(Comparator.comparing(MarketQuoteRow::code));
        Map<String, Object> c = new TreeMap<>();
        c.put("checksumVersion", B3Constants.CHECKSUM_VERSION);
        c.put("tradeDate", tradeDate.toString());
        c.put("asOf", B3Time.iso(asOf));
        c.put("coverageScope", "WATCH_UNIVERSE");
        c.put("notFullMarket", true);
        c.put("isPoc", true);
        c.put("snapshotKind", "LAST_OBSERVED_QUOTE");
        c.put("selectionRule", B3Constants.SELECTION_RULE);
        c.put("qualityRulesVersion", B3Constants.QUALITY_RULES_VERSION);
        c.put("scopeCodes", sortedDistinct(scopeCodes));
        c.put("missingCodes", sortedDistinct(missingCodes));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (MarketQuoteRow r : sel) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", r.code());
            m.put("eventId", r.eventId());
            rows.add(m);
        }
        c.put("selected", rows);
        String canonical = B3Json.canonical(c);
        return EventChecksum.sha256Hex(canonical.getBytes(StandardCharsets.UTF_8));
    }

    public static Map<String, Object> sourceRefs(LocalDate tradeDate, LocalDateTime asOf,
                                                LocalDateTime scopeCapturedAt, List<String> scopeCodes,
                                                List<String> missingCodes) {
        List<String> sc = sortedDistinct(scopeCodes);
        List<String> miss = sortedDistinct(missingCodes);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dataset", B3Constants.MARKET_DATASET);
        m.put("table", "market_quote_snapshot");
        m.put("tradeDate", tradeDate.toString());
        m.put("visibleAtLte", B3Time.iso(asOf));
        m.put("checksumVersion", B3Constants.CHECKSUM_VERSION);
        m.put("qualityRulesVersion", B3Constants.QUALITY_RULES_VERSION);
        m.put("coverageScope", "WATCH_UNIVERSE");
        m.put("notFullMarket", true);
        m.put("scopeCapturedAt", B3Time.iso(scopeCapturedAt));
        m.put("scopeCodes", sc);
        m.put("scopeCount", sc.size());
        m.put("missingCodes", miss);
        m.put("missingCount", miss.size());
        m.put("selectionRule", B3Constants.SELECTION_RULE);
        m.put("isPoc", true);
        m.put("snapshotKind", "LAST_OBSERVED_QUOTE");
        return m;
    }

    /** 复用前必须核对的 scope/missing/selection/口径版本/范围元数据；缺字段也判 false。 */
    public static boolean metadataMatches(Map<String, Object> refs, List<String> scopeCodes,
                                          List<String> missingCodes) {
        if (refs == null) return false;
        if (!"WATCH_UNIVERSE".equals(refs.get("coverageScope"))) return false;
        if (!Boolean.TRUE.equals(refs.get("notFullMarket"))) return false;
        if (!B3Constants.SELECTION_RULE.equals(refs.get("selectionRule"))) return false;
        if (!B3Constants.CHECKSUM_VERSION.equals(refs.get("checksumVersion"))) return false;
        if (!B3Constants.QUALITY_RULES_VERSION.equals(refs.get("qualityRulesVersion"))) return false;
        List<String> oldScope = stringList(refs.get("scopeCodes"));
        List<String> oldMissing = stringList(refs.get("missingCodes"));
        if (oldScope == null || oldMissing == null) return false;
        return oldScope.equals(sortedDistinct(scopeCodes)) && oldMissing.equals(sortedDistinct(missingCodes));
    }

    @SuppressWarnings("unchecked")
    private static List<String> stringList(Object o) {
        if (!(o instanceof List)) return null;
        List<String> out = new ArrayList<>();
        for (Object x : (List<Object>) o) { if (!(x instanceof String)) return null; out.add((String) x); }
        out.sort(String::compareTo);
        return out;
    }

    public static String snapshotId(LocalDate tradeDate, LocalDateTime asOf) {
        return "SNP-MARKET_QUOTE_DAILY-" + tradeDate.format(B3Time.YMD) + "-" + B3Time.epochMillis(asOf);
    }
}
