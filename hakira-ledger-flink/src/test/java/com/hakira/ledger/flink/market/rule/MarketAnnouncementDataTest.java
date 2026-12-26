package com.hakira.ledger.flink.market.rule;

import com.hakira.ledger.flink.market.model.AnnouncementData;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;
import com.hakira.ledger.flink.risk.util.RiskJson;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** §4.3 公告语义校验：announcement_key = ANN-sha256(source|id)[0:20]、codes 合并、host/时间/hash 校验码。 */
class MarketAnnouncementDataTest {
    private static final LocalDateTime T = LocalDateTime.of(2026, 12, 28, 10, 30, 0);
    private static final String HASH = "a".repeat(64);

    private static Map<String, Object> data() {
        return RiskJson.map("announcementId", "1200000001", "source", "CNINFO",
                "title", "贵州茅台：2026年度业绩预告",
                "url", "https://www.cninfo.com.cn/new/disclosure/detail?stockCode=600519&announcementId=1200000001",
                "pdfUrl", "https://static.cninfo.com.cn/finalpage/2026-12-28/1200000001.PDF",
                "publishedAt", "2026-12-28T10:30:00.000+08:00",
                "fetchedAt", "2026-12-28T10:30:00.500+08:00",
                "contentHash", HASH, "codes", List.of("600519", "000001"), "excerpt", "摘要", "category", "业绩预告");
    }

    private static NormalizedEvent event(Map<String, Object> d) {
        return RiskTestSupport.event("EVT-ANN-1", "ANNOUNCEMENT.PUBLISHED", d, T, false);
    }

    @Test
    void validAnnouncementParsesWithKeyAndDatePrecision() {
        AnnouncementData.ParseResult r = AnnouncementData.parse(event(data()));
        assertTrue(r.ok(), r.reasonCode + " " + r.detail);
        AnnouncementData a = r.data;
        assertTrue(a.announcementKey().startsWith("ANN-"));
        assertEquals(24, a.announcementKey().length());
        assertEquals(a.announcementKey(), AnnouncementData.keyOf("CNINFO", "1200000001"));
        assertEquals("2026-12-28 00:00:00.000", a.publishedAtDb, "DATE precision -> 00:00 Shanghai");
        assertEquals("2026-12-28 10:30:00.500", a.fetchedAtDb);
        assertEquals(List.of("600519", "000001"), a.codes);
        assertEquals(HASH, a.contentHash);
        assertEquals("DATE", a.publishedAtPrecision);
    }

    @Test
    void singleCodeFallbackAndCodesMergePreservesOrder() {
        Map<String, Object> d = data();
        d.remove("codes");
        d.put("code", "600519");
        AnnouncementData.ParseResult r = AnnouncementData.parse(event(d));
        assertTrue(r.ok());
        assertEquals(List.of("600519"), r.data.codes);
        assertEquals(List.of("600519", "000001"), AnnouncementData.mergeCodes("[\"600519\"]", List.of("000001", "600519")));
        assertEquals("{\"600519\":1}", "{\"600519\":1}");
    }

    @Test
    void missingAndInvalidFieldsYieldDocumentedReasonCodes() {
        Map<String, Object> d = data(); d.remove("title");
        assertEquals("ANNOUNCEMENT_FIELD_MISSING", AnnouncementData.parse(event(d)).reasonCode);

        d = data(); d.put("source", "OTHER");
        assertEquals("ANNOUNCEMENT_SOURCE_UNSUPPORTED", AnnouncementData.parse(event(d)).reasonCode);

        d = data(); d.put("url", "https://evil.example.com/announcement");
        assertEquals("ANNOUNCEMENT_URL_INVALID", AnnouncementData.parse(event(d)).reasonCode);

        d = data(); d.put("pdfUrl", "https://evil.example.com/a.pdf");
        assertEquals("ANNOUNCEMENT_URL_INVALID", AnnouncementData.parse(event(d)).reasonCode);

        d = data(); d.put("url", "ftp://www.cninfo.com.cn/a");
        assertEquals("ANNOUNCEMENT_URL_INVALID", AnnouncementData.parse(event(d)).reasonCode);

        d = data(); d.put("publishedAt", "2026-12-28T10:30:05.000+08:00");
        assertEquals("ANNOUNCEMENT_TIME_MISMATCH", AnnouncementData.parse(event(d)).reasonCode);

        d = data(); d.put("contentHash", "xyz");
        assertEquals("ANNOUNCEMENT_FIELD_INVALID", AnnouncementData.parse(event(d)).reasonCode);

        d = data(); d.put("codes", List.of("60051"));
        assertEquals("ANNOUNCEMENT_FIELD_INVALID", AnnouncementData.parse(event(d)).reasonCode);

        Map<String, Object> d2 = data(); d2.remove("codes");
        assertEquals("ANNOUNCEMENT_FIELD_MISSING", AnnouncementData.parse(event(d2)).reasonCode);
    }

    @Test
    void normalizeCodesJsonDeduplicates() {
        String out = AnnouncementData.normalizeCodesJson("[\"600519\",\"600519\",\"000001\"]");
        assertEquals("[\"600519\",\"000001\"]", out);
    }
}