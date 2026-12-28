package com.hakira.ledger.flink.market.model;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.util.DbTime;
import com.hakira.ledger.flink.risk.util.RiskJson;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** PHASE3-04 B2: MARKET.QUOTE_SNAPSHOT data 的语义校验 + 规范化。 */
public class QuoteData implements Serializable {
    private static final long serialVersionUID = 1L;

    public String code;
    public String market;
    public String source;
    public BigDecimal price;
    public BigDecimal prevClose;
    public BigDecimal changePct;
    public BigDecimal high;
    public BigDecimal low;
    public BigDecimal limitUp;
    public BigDecimal limitDown;
    public BigDecimal amount;
    public Long volume;
    public Boolean halted;
    public boolean isPoc;
    public boolean stale;
    public String staleReason;
    public String quoteTimeDb;
    public String fetchedAtDb;
    public String tradeDate;
    public long quoteTimeEpochMs;
    public long fetchedAtEpochMs;

    public static class ParseResult {
        public QuoteData data;
        public String reasonCode;
        public String detail;
        public boolean ok() { return data != null; }
    }

    private static ParseResult fail(String code, String detail) {
        ParseResult r = new ParseResult();
        r.reasonCode = code;
        r.detail = detail;
        return r;
    }

    private static String text(Map<String, Object> d, String k) {
        Object v = d.get(k);
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    private static BigDecimal decimal(Map<String, Object> d, String k, List<String> invalid) {
        Object v = d.get(k);
        if (v == null) return null;
        try {
            BigDecimal b = new BigDecimal(String.valueOf(v).trim());
            return b;
        } catch (Exception e) {
            invalid.add(k);
            return null;
        }
    }

    private static Boolean bool(Map<String, Object> d, String k, List<String> invalid) {
        Object v = d.get(k);
        if (v == null) return null;
        if (v instanceof Boolean) return (Boolean) v;
        String s = String.valueOf(v).trim().toLowerCase();
        if ("true".equals(s)) return Boolean.TRUE;
        if ("false".equals(s)) return Boolean.FALSE;
        invalid.add(k);
        return null;
    }

    /**
     * §4.3 语义校验：必需字段 code/market/quoteTime/fetchedAt/source/isPoc/stale；
     * source=EASTMONEY_PUSH2 或公开行情回退 TENCENT_QT；quoteTime 与信封 occurredAt 偏差 ≤1000ms；数值/布尔非法 → MARKET_QUOTE_FIELD_INVALID。
     */
    public static ParseResult parse(NormalizedEvent ev) {
        Map<String, Object> d = RiskJson.parseData(ev.dataJson);
        List<String> missing = new ArrayList<>();
        for (String k : new String[]{"code", "market", "quoteTime", "fetchedAt", "source", "isPoc", "stale"}) {
            if (text(d, k) == null) missing.add(k);
        }
        if (!missing.isEmpty()) return fail("MARKET_QUOTE_FIELD_MISSING", "missing: " + String.join(",", missing));

        String code = text(d, "code");
        String market = text(d, "market");
        String source = text(d, "source");
        if (!code.matches("\\d{6}")) return fail("MARKET_QUOTE_FIELD_INVALID", "code must be 6 digits: " + code);
        if (!"SSE".equals(market) && !"SZSE".equals(market)) return fail("MARKET_QUOTE_FIELD_INVALID", "market must be SSE/SZSE: " + market);
        if (!"EASTMONEY_PUSH2".equals(source) && !"TENCENT_QT".equals(source)) {
            return fail("MARKET_SOURCE_UNSUPPORTED", "source=" + source);
        }

        List<String> invalid = new ArrayList<>();
        Boolean isPoc = bool(d, "isPoc", invalid);
        Boolean stale = bool(d, "stale", invalid);
        Boolean halted = bool(d, "halted", invalid);
        LocalDateTime quoteLdt = DbTime.parse(text(d, "quoteTime"));
        LocalDateTime fetchedLdt = DbTime.parse(text(d, "fetchedAt"));
        if (quoteLdt == null) invalid.add("quoteTime");
        if (fetchedLdt == null) invalid.add("fetchedAt");
        if (!invalid.isEmpty()) return fail("MARKET_QUOTE_FIELD_INVALID", "invalid: " + String.join(",", invalid));

        long quoteMs = quoteLdt.atZone(FlinkTime.SHANGHAI).toInstant().toEpochMilli();
        if (Math.abs(quoteMs - ev.occurredAtEpochMs) > 1000L) {
            return fail("MARKET_QUOTE_TIME_MISMATCH", "quoteTime epoch differs from occurredAt by >1000ms");
        }

        List<String> numInvalid = new ArrayList<>();
        BigDecimal price = decimal(d, "price", numInvalid);
        BigDecimal prevClose = decimal(d, "prevClose", numInvalid);
        BigDecimal changePct = decimal(d, "changePct", numInvalid);
        BigDecimal high = decimal(d, "high", numInvalid);
        BigDecimal low = decimal(d, "low", numInvalid);
        BigDecimal limitUp = decimal(d, "limitUp", numInvalid);
        BigDecimal limitDown = decimal(d, "limitDown", numInvalid);
        BigDecimal amount = decimal(d, "amount", numInvalid);
        Long volume = null;
        if (d.get("volume") != null) {
            try {
                volume = new BigDecimal(String.valueOf(d.get("volume")).trim()).longValueExact();
            } catch (Exception e) {
                numInvalid.add("volume");
            }
        }
        if (!numInvalid.isEmpty()) return fail("MARKET_QUOTE_FIELD_INVALID", "invalid: " + String.join(",", numInvalid));

        QuoteData q = new QuoteData();
        q.code = code; q.market = market; q.source = source;
        q.price = price; q.prevClose = prevClose; q.changePct = changePct; q.high = high; q.low = low;
        q.limitUp = limitUp; q.limitDown = limitDown; q.amount = amount; q.volume = volume; q.halted = halted;
        q.isPoc = Boolean.TRUE.equals(isPoc);
        q.stale = Boolean.TRUE.equals(stale);
        String sr = text(d, "staleReason");
        q.staleReason = sr != null && sr.length() > 48 ? sr.substring(0, 48) : sr;
        q.quoteTimeDb = ev.occurredAt;
        q.fetchedAtDb = FlinkTime.DB_FMT.format(fetchedLdt);
        q.quoteTimeEpochMs = quoteMs;
        q.fetchedAtEpochMs = fetchedLdt.atZone(FlinkTime.SHANGHAI).toInstant().toEpochMilli();
        q.tradeDate = ev.tradeDate;
        ParseResult ok = new ParseResult();
        ok.data = q;
        return ok;
    }
}
