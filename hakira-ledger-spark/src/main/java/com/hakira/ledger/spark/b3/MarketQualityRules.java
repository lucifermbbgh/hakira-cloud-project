package com.hakira.ledger.spark.b3;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** B3 行情日终 7 条质量规则（v1.1）。 */
public final class MarketQualityRules {
    private MarketQualityRules() {}

    private static final BigDecimal EPS = new BigDecimal("0.0001");
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    public static List<MarketQualityResult> evaluate(MarketQualityFacts f) {
        List<MarketQualityResult> out = new ArrayList<>();
        LocalDateTime start = f.tradeDate().atStartOfDay();
        boolean badAsOf = f.asOf().isBefore(start) || f.asOf().isAfter(f.nowAt().plusSeconds(60));
        add(out, "MARKET_AS_OF_VALID", "HIGH", 1, badAsOf ? 1 : 0,
                "asOf=" + f.asOf() + " min=" + start + " now=" + f.nowAt() + " toleranceMs=60000");

        boolean noQuotes = f.scopeCount() > 0 && f.sliceRows().isEmpty();
        add(out, "MARKET_HAS_QUOTES", "HIGH", 1, noQuotes ? 1 : 0,
                "scopeCount=" + f.scopeCount() + " sliceRowCount=" + f.sliceRows().size());

        List<String> missing = f.missingCodes() == null ? List.of() : f.missingCodes();
        StringBuilder ms = new StringBuilder();
        for (int i = 0; i < Math.min(20, missing.size()); i++) { if (i > 0) ms.append(','); ms.append(missing.get(i)); }
        add(out, "MARKET_SCOPE_COVERAGE", "MEDIUM", f.scopeCount(), missing.size(),
                "scopeCount=" + f.scopeCount() + " missing=" + missing.size() + " sample=[" + ms + "]");

        int invalid = 0;
        StringBuilder iv = new StringBuilder();
        int samples = 0;
        for (MarketQuoteRow r : f.sliceRows()) {
            String why = firstInvalidReason(r);
            if (why != null) {
                invalid++;
                if (samples++ < 5) { if (iv.length() > 0) iv.append(','); iv.append(r.eventId()).append(':').append(why); }
            }
        }
        add(out, "MARKET_FIELD_VALID", "HIGH", f.sliceRows().size(), invalid,
                "scopeSliceRows=" + f.sliceRows().size() + " invalid=" + invalid + " sample=[" + iv + "]");

        int stale = 0; StringBuilder sc = new StringBuilder(); int staleSamples = 0;
        for (MarketQuoteRow r : f.selected()) {
            if (r.stale()) {
                stale++;
                if (staleSamples++ < 5) { if (sc.length() > 0) sc.append(','); sc.append(r.code()); }
            }
        }
        add(out, "MARKET_STALE_PRESENT", "MEDIUM", f.selected().size(), stale,
                "selected=" + f.selected().size() + " stale=" + stale + " sample=[" + sc + "]");

        boolean degraded = f.sourceState() == null || f.sourceState().degraded();
        String srcDetail = f.sourceState() == null
                ? "stateMissing: " + B3Constants.SOURCE_KEY_QUOTE + "/" + B3Constants.SOURCE_SCOPE
                : "degraded=" + f.sourceState().degraded() + " degradedSince=" + f.sourceState().degradedSince()
                        + " lastErrorCode=" + f.sourceState().lastErrorCode();
        add(out, "MARKET_SOURCE_DEGRADED", "MEDIUM", 1, degraded ? 1 : 0, srcDetail);

        boolean repro = f.existingPublished() && f.scopeMetadataMatches()
                && f.existingChecksum() != null && !f.existingChecksum().equals(f.checksum());
        add(out, "MARKET_SNAPSHOT_REPRODUCIBLE", "HIGH", 1, repro ? 1 : 0,
                "existing=" + (f.existingChecksum() == null ? "-" : f.existingChecksum()) + " current=" + f.checksum());
        return out;
    }

    private static void add(List<MarketQualityResult> out, String code, String severity,
                            long checked, long failed, String detail) {
        String status = failed == 0 ? "PASS" : ("HIGH".equals(severity) ? "FAIL" : "WARN");
        out.add(new MarketQualityResult(code, severity, status, checked, failed,
                B3RunLedger.trunc(detail, 1000)));
    }

    public static String overall(List<MarketQualityResult> rs) {
        boolean warn = false;
        for (MarketQualityResult r : rs) {
            if ("FAIL".equals(r.status())) return "FAIL";
            if ("WARN".equals(r.status())) warn = true;
        }
        return warn ? "WARN" : "PASS";
    }

    /** 返回首个不合法原因；合法返回 null。null price/high/low/limit 等允许。 */
    public static String firstInvalidReason(MarketQuoteRow r) {
        if (r.code() == null || r.code().isBlank()) return "code_missing";
        if (r.quoteTime() == null) return "quote_time_missing";
        if (r.fetchedAt() == null) return "fetched_at_missing";
        if (r.tradeDate() == null) return "trade_date_missing";
        if (!r.tradeDate().equals(r.quoteTime().toLocalDate())) return "trade_date_not_quote_date";
        if (r.quoteTime().isAfter(r.fetchedAt().plusSeconds(60))) return "quote_time_after_fetch";
        if (r.price() != null && r.price().signum() <= 0) return "price_not_positive";
        if (negative(r.prevClose())) return "prev_close_negative";
        if (negative(r.high())) return "high_negative";
        if (negative(r.low())) return "low_negative";
        if (negative(r.limitUp())) return "limit_up_negative";
        if (negative(r.limitDown())) return "limit_down_negative";
        if (negative(r.amount())) return "amount_negative";
        if (r.volume() != null && r.volume() < 0) return "volume_negative";
        if (r.high() != null && r.low() != null && r.high().compareTo(r.low()) < 0) return "high_lt_low";
        if (r.price() != null && r.high() != null && r.low() != null
                && (r.price().compareTo(r.low().subtract(EPS)) < 0 || r.price().compareTo(r.high().add(EPS)) > 0))
            return "price_outside_high_low";
        if (r.limitUp() != null && r.limitDown() != null && r.limitUp().compareTo(r.limitDown()) < 0)
            return "limit_up_lt_limit_down";
        return null;
    }

    private static boolean negative(BigDecimal v) { return v != null && v.compareTo(ZERO) < 0; }
}
