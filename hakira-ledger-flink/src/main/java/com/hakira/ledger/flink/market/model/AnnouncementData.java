package com.hakira.ledger.flink.market.model;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.util.DbTime;
import com.hakira.ledger.flink.risk.util.RiskJson;

import java.io.Serializable;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** PHASE3-04 B2: ANNOUNCEMENT.PUBLISHED data 语义校验 + 规范化（官方公告 CNINFO）。 */
public class AnnouncementData implements Serializable {
    private static final long serialVersionUID = 1L;

    public String announcementId;
    public String source;
    public String title;
    public String url;
    public String pdfUrl;
    public String publishedAtDb;
    public String publishedAtPrecision;
    public String fetchedAtDb;
    public String contentHash;
    public List<String> codes = new ArrayList<>();
    public String excerpt;
    public String category;
    public String categoryMethod;
    public String categoryRuleVersion;

    public static class ParseResult {
        public AnnouncementData data;
        public String reasonCode;
        public String detail;
        public boolean ok() { return data != null; }
    }

    private static ParseResult fail(String code, String detail) {
        ParseResult r = new ParseResult();
        r.reasonCode = code; r.detail = detail;
        return r;
    }

    private static String text(Map<String, Object> d, String k) {
        Object v = d.get(k);
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    public static String keyOf(String source, String announcementId) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest((source + "|" + announcementId).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : dig) sb.append(String.format("%02x", b));
            return "ANN-" + sb.substring(0, 20);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public String announcementKey() { return keyOf(source, announcementId); }

    public static String normalizeCodesJson(String json) {
        if (json == null) return "[]";
        try {
            Object v = RiskJson.mapper().readValue(json, Object.class);
            LinkedHashSet<String> set = new LinkedHashSet<>();
            if (v instanceof List) for (Object o : (List<?>) v) if (o != null) set.add(String.valueOf(o));
            return RiskJson.toJson(new ArrayList<>(set));
        } catch (Exception e) {
            return "[]";
        }
    }

    public static List<String> mergeCodes(String codesJson, List<String> add) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        try {
            Object v = RiskJson.mapper().readValue(codesJson == null ? "[]" : codesJson, Object.class);
            if (v instanceof List) for (Object o : (List<?>) v) if (o != null) set.add(String.valueOf(o));
        } catch (Exception ignored) {}
        if (add != null) set.addAll(add);
        return new ArrayList<>(set);
    }

    private static boolean validUrl(String url, String... allowedHosts) {
        if (url == null) return false;
        try {
            URI u = URI.create(url.trim());
            String scheme = u.getScheme();
            String host = u.getHost();
            if (scheme == null || host == null) return false;
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) return false;
            for (String h : allowedHosts) if (h.equalsIgnoreCase(host)) return true;
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * §4.3 公告语义校验：必填 announcementId/source/title/url/publishedAt/fetchedAt/contentHash/codes；
     * source=CNINFO；url/pdfUrl host 白名单；publishedAt 与 occurredAt ≤1000ms。
     */
    public static ParseResult parse(NormalizedEvent ev) {
        Map<String, Object> d = RiskJson.parseData(ev.dataJson);
        List<String> missing = new ArrayList<>();
        for (String k : new String[]{"announcementId", "source", "title", "url", "publishedAt", "fetchedAt", "contentHash"}) {
            if (text(d, k) == null) missing.add(k);
        }
        // codes：data.codes[] 或 data.code 单值
        List<String> codes = new ArrayList<>();
        Object cv = d.get("codes");
        if (cv instanceof List) {
            for (Object o : (List<?>) cv) if (o != null && !String.valueOf(o).trim().isEmpty()) codes.add(String.valueOf(o).trim());
        }
        if (codes.isEmpty()) {
            String single = text(d, "code");
            if (single != null) codes.add(single);
        }
        if (codes.isEmpty()) missing.add("codes[]");
        if (!missing.isEmpty()) return fail("ANNOUNCEMENT_FIELD_MISSING", "missing: " + String.join(",", missing));

        String source = text(d, "source");
        if (!"CNINFO".equals(source)) return fail("ANNOUNCEMENT_SOURCE_UNSUPPORTED", "source=" + source);
        String announcementId = text(d, "announcementId");
        String title = text(d, "title");
        String url = text(d, "url");
        if (announcementId.length() > 64) return fail("ANNOUNCEMENT_FIELD_INVALID", "announcementId > 64");
        if (title.length() > 500) return fail("ANNOUNCEMENT_FIELD_INVALID", "title > 500");
        String pdfUrl = text(d, "pdfUrl");
        if (pdfUrl != null && pdfUrl.length() > 1000) return fail("ANNOUNCEMENT_URL_INVALID", "pdfUrl > 1000");
        if (url.length() > 1000) return fail("ANNOUNCEMENT_URL_INVALID", "url > 1000");
        if (!validUrl(url, "www.cninfo.com.cn")) return fail("ANNOUNCEMENT_URL_INVALID", "url host/scheme: " + url);
        if (pdfUrl != null && !validUrl(pdfUrl, "static.cninfo.com.cn", "www.cninfo.com.cn")) {
            return fail("ANNOUNCEMENT_URL_INVALID", "pdfUrl host/scheme: " + pdfUrl);
        }
        LocalDateTime pubLdt = DbTime.parse(text(d, "publishedAt"));
        LocalDateTime fetchedLdt = DbTime.parse(text(d, "fetchedAt"));
        if (pubLdt == null) return fail("ANNOUNCEMENT_TIME_MISMATCH", "unparseable publishedAt: " + text(d, "publishedAt"));
        if (fetchedLdt == null) return fail("ANNOUNCEMENT_TIME_MISMATCH", "unparseable fetchedAt: " + text(d, "fetchedAt"));
        long pubMs = pubLdt.atZone(FlinkTime.SHANGHAI).toInstant().toEpochMilli();
        if (Math.abs(pubMs - ev.occurredAtEpochMs) > 1000L) {
            return fail("ANNOUNCEMENT_TIME_MISMATCH", "publishedAt epoch differs from occurredAt by >1000ms");
        }
        String contentHash = text(d, "contentHash").toLowerCase();
        if (!contentHash.matches("[0-9a-f]{64}")) return fail("ANNOUNCEMENT_FIELD_INVALID", "contentHash must be 64 hex");
        LinkedHashSet<String> uniq = new LinkedHashSet<>();
        for (String c : codes) {
            if (!c.matches("\\d{6}")) return fail("ANNOUNCEMENT_FIELD_INVALID", "code must be 6 digits: " + c);
            uniq.add(c);
        }
        String precision = text(d, "publishedAtPrecision");
        if (precision == null) precision = "DATE";
        String publishedDb;
        if ("DATE".equalsIgnoreCase(precision)) {
            publishedDb = FlinkTime.DB_FMT.format(pubLdt.toLocalDate().atStartOfDay());
        } else {
            publishedDb = FlinkTime.DB_FMT.format(pubLdt);
        }
        AnnouncementData a = new AnnouncementData();
        a.announcementId = announcementId;
        a.source = source;
        a.title = title;
        a.url = url;
        a.pdfUrl = pdfUrl;
        a.publishedAtDb = publishedDb;
        a.publishedAtPrecision = precision.length() > 8 ? precision.substring(0, 8) : precision;
        a.fetchedAtDb = FlinkTime.DB_FMT.format(fetchedLdt);
        a.contentHash = contentHash;
        a.codes = new ArrayList<>(uniq);
        String ex = text(d, "excerpt");
        a.excerpt = ex != null && ex.length() > 1000 ? ex.substring(0, 1000) : ex;
        String cat = text(d, "category");
        a.category = cat != null && cat.length() > 64 ? cat.substring(0, 64) : cat;
        String cm = text(d, "categoryMethod");
        a.categoryMethod = cm != null && cm.length() > 16 ? cm.substring(0, 16) : cm;
        String crv = text(d, "categoryRuleVersion");
        a.categoryRuleVersion = crv != null && crv.length() > 16 ? crv.substring(0, 16) : crv;
        ParseResult ok = new ParseResult();
        ok.data = a;
        return ok;
    }
}
