package com.hakira.ledger.quant.market.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.alert.support.AlertJson;
import com.hakira.ledger.quant.alert.support.AlertRows;
import com.hakira.ledger.quant.alert.support.AlertTime;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-04 B2 market 公共格式化/新鲜度/快照视图辅助。 */
public final class MarketSupport {
    private MarketSupport() {}

    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    public static final String POC_QUOTE = "EASTMONEY_PUSH2";
    public static final String POC_BOTH = "EASTMONEY_PUSH2+CNINFO";
    public static final String NOTICE_QUOTE = "行情来源为公开 POC（EASTMONEY_PUSH2，isPoc=true），非交易所实时授权，无 SLA；数据年龄以 quoteTime 为准；不构成投资建议。";
    public static final String NOTICE_SUMMARY = "行情来源为公开 POC（非交易所实时授权）；不构成投资建议。";
    public static final String NOTICE_ANNOUNCEMENT = "公告来源为巨潮资讯网公开查询（CNINFO）；第一版只覆盖沪深股票；不构成投资建议。";
    public static final String NOTICE_EVIDENCE = "行情来源为公开 POC（EASTMONEY_PUSH2，isPoc=true），非交易所实时；数据年龄以 quoteTime 为准；observed 为评估时观测。";
    public static final String INFERENCE_NOTICE = "第一版不做影响判断、情绪分数、涨跌预测或目标价；本栏为空。";

    public static LocalDateTime now(Clock clock) { return LocalDateTime.ofInstant(clock.instant(), ZONE); }

    public static String str(Object v) { return v == null ? null : String.valueOf(v); }

    public static List<String> csv(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String s : raw.split(",")) {
            String t = s.trim();
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
        return out;
    }

    public static boolean validCode(String code) {
        return code != null && code.matches("[0-9A-Za-z._-]{1,16}");
    }

    public static BigDecimal decimal(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal b) return b;
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return null;
        return new BigDecimal(s);
    }

    public static String plain(Object v) {
        BigDecimal b = decimal(v);
        return b == null ? null : b.toPlainString();
    }

    /** 价格/阈值展示：>=2 位小数，保留至 4 位（9.8000→9.80，9.8055→9.8055）。 */
    public static String normPrice(Object v) {
        BigDecimal b = decimal(v);
        if (b == null) return null;
        BigDecimal s = b.stripTrailingZeros();
        if (s.scale() < 2) s = s.setScale(2, RoundingMode.HALF_UP);
        return s.toPlainString();
    }

    public static String normPct(Object v) {
        BigDecimal b = decimal(v);
        if (b == null) return null;
        return b.stripTrailingZeros().toPlainString();
    }

    public static String fixed4(Object v) {
        BigDecimal b = decimal(v);
        return b == null ? null : b.setScale(4, RoundingMode.HALF_UP).toPlainString();
    }

    public static String fixed2(Object v) {
        BigDecimal b = decimal(v);
        return b == null ? null : b.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    public static boolean bool(Object v) { return AlertRows.bool(v); }

    public static Integer intVal(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.intValue();
        try { return Integer.parseInt(String.valueOf(v)); } catch (Exception e) { return null; }
    }

    public static LocalDate toLocalDate(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDate d) return d;
        if (v instanceof Date d) return d.toLocalDate();
        if (v instanceof LocalDateTime t) return t.toLocalDate();
        String s = String.valueOf(v);
        try { return LocalDate.parse(s.length() >= 10 ? s.substring(0, 10) : s); } catch (Exception e) { return null; }
    }

    public static String dateStr(Object v) {
        LocalDate d = toLocalDate(v);
        return d == null ? null : d.toString();
    }

    /** §7.4 snapshot 视图（字符串十进制：价格 4 位、pct 4 位、金额 2 位；缺失 null）。 */
    public static Map<String, Object> snapshotView(Map<String, Object> row) {
        if (row == null) return null;
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("eventId", row.get("eventId"));
        s.put("price", fixed4(row.get("price")));
        s.put("prevClose", fixed4(row.get("prevClose")));
        s.put("changePct", fixed4(row.get("changePct")));
        Object vol = row.get("volume");
        if (vol instanceof Number n) {
            s.put("volume", n.longValue());
        } else if (vol == null) {
            s.put("volume", null);
        } else {
            s.put("volume", Long.parseLong(String.valueOf(vol)));
        }
        s.put("volumeUnit", "LOT");
        s.put("amount", fixed2(row.get("amount")));
        s.put("high", fixed4(row.get("high")));
        s.put("low", fixed4(row.get("low")));
        s.put("limitUp", fixed4(row.get("limitUp")));
        s.put("limitDown", fixed4(row.get("limitDown")));
        s.put("halted", row.get("halted") == null ? null : bool(row.get("halted")));
        s.put("quoteTime", AlertTime.iso(row.get("quoteTime")));
        s.put("fetchedAt", AlertTime.iso(row.get("fetchedAt")));
        s.put("tradeDate", dateStr(row.get("tradeDate")));
        s.put("source", row.get("source"));
        s.put("isPoc", row.get("isPoc") == null ? Boolean.TRUE : bool(row.get("isPoc")));
        s.put("staleAtFetch", bool(row.get("stale")));
        s.put("staleAtFetchReason", row.get("staleReason"));
        s.put("visibleAt", AlertTime.iso(row.get("visibleAt")));
        s.put("receivedAt", AlertTime.iso(row.get("receivedAt")));
        s.put("isReplay", bool(row.get("isReplay")));
        return s;
    }

    /** 来源健康视图（market_data_source_state；无行 present=false，不伪造）。 */
    public static Map<String, Object> sourceHealth(List<Map<String, Object>> states, String sourceKey,
            ObjectMapper om) {
        Map<String, Object> found = null;
        if (states != null) for (Map<String, Object> s : states) {
            if (sourceKey.equals(str(s.get("sourceKey")))) { found = s; break; }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sourceKey", sourceKey);
        out.put("present", found != null);
        out.put("degraded", found != null && bool(found.get("degraded")));
        out.put("degradedSince", found == null ? null : AlertTime.iso(found.get("degradedSince")));
        out.put("lastAttemptAt", found == null ? null : AlertTime.iso(found.get("lastAttemptAt")));
        out.put("lastSuccessAt", found == null ? null : AlertTime.iso(found.get("lastSuccessAt")));
        Integer cf = found == null ? null : intVal(found.get("consecutiveFailures"));
        out.put("consecutiveFailures", cf == null ? 0 : cf);
        out.put("lastErrorCode", found == null ? null : found.get("lastErrorCode"));
        out.put("lastErrorMsg", found == null ? null : found.get("lastErrorMsg"));
        out.put("lastOkMeta", found == null ? null : AlertJson.parse(found.get("lastOkMetaJson"), om));
        return out;
    }

    /** 行情/公告覆盖：STOCK_ONLY（仅 SSE/SZSE STOCK 有覆盖）。 */
    public static Map<String, Object> coverage(List<Map<String, Object>> effectiveItems) {
        List<String> uncovered = new ArrayList<>();
        if (effectiveItems != null) for (Map<String, Object> it : effectiveItems) {
            String at = str(it.get("assetType"));
            String mk = str(it.get("market"));
            if (!"STOCK".equals(at) || !("SSE".equals(mk) || "SZSE".equals(mk))) {
                uncovered.add(str(it.get("code")));
            }
        }
        java.util.Collections.sort(uncovered);
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("mode", "STOCK_ONLY");
        c.put("uncoveredCodes", uncovered);
        return c;
    }

    /** 新鲜度计算（§7.4）：返回 freshness/stale/staleReason/dataAgeSeconds/fetchedAgeSeconds。 */
    public static Map<String, Object> freshness(Map<String, Object> snapRow, String sessionPhase,
            LocalDateTime ref, int staleAfterSeconds) {
        String freshness;
        String staleReason = null;
        if ("UNKNOWN".equals(sessionPhase)) freshness = "UNKNOWN";
        else if (snapRow == null) freshness = "OPEN".equals(sessionPhase) ? "NO_SNAPSHOT_TODAY" : "NO_DATA";
        else if (!"OPEN".equals(sessionPhase)) freshness = "CLOSED_MARKET";
        else {
            LocalDate td = toLocalDate(snapRow.get("tradeDate"));
            LocalDateTime qt = AlertTime.toLdt(snapRow.get("quoteTime"));
            if (td == null || !td.equals(ref.toLocalDate())) { freshness = "STALE"; staleReason = "PREV_TRADING_DAY"; }
            else if (bool(snapRow.get("stale"))) { freshness = "STALE"; staleReason = "SOURCE_MARKED_STALE"; }
            else if (qt != null && Duration.between(qt, ref).getSeconds() > staleAfterSeconds) { freshness = "STALE"; staleReason = "QUOTE_TIME_OLD"; }
            else freshness = "FRESH";
        }
        Long dataAge = null; Long fetchedAge = null;
        if (snapRow != null) {
            LocalDateTime qt = AlertTime.toLdt(snapRow.get("quoteTime"));
            LocalDateTime ft = AlertTime.toLdt(snapRow.get("fetchedAt"));
            if (qt != null) dataAge = Math.max(0L, Duration.between(qt, ref).getSeconds());
            if (ft != null) fetchedAge = Math.max(0L, Duration.between(ft, ref).getSeconds());
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("freshness", freshness);
        m.put("stale", "STALE".equals(freshness));
        m.put("staleReason", staleReason);
        m.put("dataAgeSeconds", dataAge);
        m.put("fetchedAgeSeconds", fetchedAge);
        return m;
    }
}
