package com.hakira.ledger.spark.b3;

import com.hakira.ledger.spark.job.DailyMarketQualityJob;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-07/08/09/10 integration：真实 MySQL + Spark local 的行情质量、v2 checksum、scope/asOf 门与快照写入。 */
class B3MarketQualityIntegrationTest {
    private static final String AS_OF2 = "2026-12-25 18:10:00.000";
    private static final String AS_OF2_ISO = "2026-12-25T18:10:00.000+08:00";

    @BeforeAll
    static void beforeAll() throws Exception {
        Assumptions.assumeTrue(B3IntegrationSupport.available(), "local MySQL 3307 unavailable; integration test skipped");
        B3IntegrationSupport.init("market_quality");
    }

    @AfterAll
    static void afterAll() { B3IntegrationSupport.drop(); }

    @BeforeEach
    void setUp() throws Exception {
        B3IntegrationSupport.reset();
        B3IntegrationSupport.seedCalendar(B3IntegrationSupport.T, true);
    }

    private static void seedSourceState(boolean degraded) throws Exception {
        B3IntegrationSupport.insert("market_data_source_state", "source_key", "EASTMONEY_PUSH2_QUOTE",
                "scope_key", "WATCH", "degraded", degraded ? 1 : 0,
                "last_error_code", degraded ? "IT_DEGRADED" : null);
    }

    private static void seedWatch(String code, boolean enabled) throws Exception {
        B3IntegrationSupport.insert("market_watch_item", "code", code, "enabled", enabled ? 1 : 0);
    }

    private static void quote(String eventId, String code, String quoteTime, String fetchedAt, String visibleAt,
                              String price, String high, String low, boolean stale) throws Exception {
        B3IntegrationSupport.insert("market_quote_snapshot", "event_id", eventId, "code", code,
                "trade_date", B3IntegrationSupport.T, "price", price, "prev_close", "9.80",
                "change_pct", "1.0", "volume", 100, "amount", "1000.00", "high", high, "low", low,
                "limit_up", "11.00", "limit_down", "9.00", "halted", 0,
                "quote_time", quoteTime, "fetched_at", fetchedAt, "source", "EASTMONEY_PUSH2",
                "is_poc", 1, "stale", stale ? 1 : 0, "visible_at", visibleAt, "is_replay", 0);
    }

    private static void validQuote(String eventId, String code) throws Exception {
        quote(eventId, code, "2026-12-25 15:00:00.000", "2026-12-25 15:00:01.000",
                "2026-12-25 15:00:02.000", "10.00", "10.20", "9.90", false);
    }

    private static Map<String, Object> latestAttempt(String stage) throws Exception {
        return B3IntegrationSupport.one("SELECT a.attempt_id,a.attempt,a.status,a.error_code,a.error_msg," +
                "a.output_snapshot_id,a.metrics_json,a.data_cutoff,r.attempt AS run_attempt,r.run_id,r.current_attempt_id " +
                "FROM quant_pipeline_run_attempt a JOIN quant_pipeline_run r ON r.run_id=a.run_id " +
                "WHERE r.pipeline_definition_id='P3_B3_DAILY_LITE' AND r.trade_date=? AND r.stage=? " +
                "ORDER BY a.attempt DESC LIMIT 1", B3IntegrationSupport.T, stage);
    }

    private static Map<String, Object> metrics(Map<String, Object> attempt) {
        return B3Json.readMap(String.valueOf(attempt.get("metrics_json")));
    }

    private static Map<String, Object> snapshot(String snapshotId) throws Exception {
        return B3IntegrationSupport.one("SELECT * FROM data_snapshot WHERE snapshot_id=?", snapshotId);
    }

    private static List<String> listOf(Map<String, Object> refs, String key) {
        List<String> out = new ArrayList<>();
        for (Object o : (List<?>) refs.get(key)) out.add(String.valueOf(o));
        return out;
    }

    private static List<MarketQuoteRow> stubsForChecksum(List<Map<String, Object>> items) {
        List<MarketQuoteRow> out = new ArrayList<>();
        for (Map<String, Object> it : items) {
            out.add(new MarketQuoteRow(String.valueOf(it.get("event_id")), String.valueOf(it.get("code")),
                    null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                    null, false, false, null, false));
        }
        return out;
    }

    @Test
    void publishV2ChecksumReuseLateQuoteScopeChangeAndNewAsOfSnapshot() throws Exception {
        seedSourceState(false);
        seedWatch("600000", true);
        validQuote("Q-600000-1", "600000");
        int rc1 = DailyMarketQualityJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T,
                "--asOf", B3IntegrationSupport.AS_OF_ISO, "--triggeredBy", "it"});
        assertEquals(0, rc1);
        Map<String, Object> a1 = latestAttempt(B3Constants.STAGE_MARKET_QUALITY);
        assertEquals("SUCCESS", a1.get("status"));
        String sid1 = String.valueOf(a1.get("output_snapshot_id")); assertNotNull(sid1);
        Map<String, Object> m1 = metrics(a1);
        assertEquals("PASS", m1.get("qualityOverall")); assertEquals(Boolean.FALSE, m1.get("snapshotReused"));
        assertEquals(1, ((Number) m1.get("scopeCount")).intValue());
        assertEquals(0, ((Number) m1.get("missingCount")).intValue());
        Map<String, Object> s1 = snapshot(sid1);
        assertEquals("MARKET_QUOTE_DAILY", s1.get("snapshot_type")); assertEquals("PUBLISHED", s1.get("status"));
        assertEquals("PASS", s1.get("quality_status")); assertEquals(1L, ((Number) s1.get("row_count")).longValue());
        String refsRaw1 = String.valueOf(s1.get("source_refs_json"));
        Map<String, Object> refs = B3Json.readMap(refsRaw1);
        assertEquals(B3Constants.CHECKSUM_VERSION, refs.get("checksumVersion"));
        assertEquals(B3Constants.QUALITY_RULES_VERSION, refs.get("qualityRulesVersion"));
        assertEquals("WATCH_UNIVERSE", refs.get("coverageScope")); assertEquals(Boolean.TRUE, refs.get("notFullMarket"));
        assertEquals(Boolean.TRUE, refs.get("isPoc")); assertEquals(List.of("600000"), listOf(refs, "scopeCodes"));
        assertEquals(List.of(), listOf(refs, "missingCodes")); assertEquals(1, ((Number) refs.get("scopeCount")).intValue());
        assertNotNull(refs.get("scopeCapturedAt"));
        List<Map<String, Object>> items1 = B3IntegrationSupport.query(
                "SELECT code,event_id FROM market_daily_snapshot_item WHERE snapshot_id=? ORDER BY code", sid1);
        assertEquals(1, items1.size()); assertEquals("600000", items1.get(0).get("code"));
        assertEquals("Q-600000-1", items1.get(0).get("event_id"));
        assertEquals(3L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_lineage WHERE run_id=? AND " +
                "((target_type='SNAPSHOT' AND target_id=?) OR (target_type='QUALITY' AND target_id=?))",
                a1.get("run_id"), sid1, "MARKET_QUOTE_DAILY:" + B3IntegrationSupport.T));
        assertEquals(2L, B3IntegrationSupport.longVal("SELECT COUNT(DISTINCT relation) FROM data_lineage WHERE " +
                "target_type='SNAPSHOT' AND target_id=?", sid1));
        // 7 quality rows, all PASS; v2 checksum can be recomputed from snapshot scope/missing/items
        List<Map<String, Object>> q1 = B3IntegrationSupport.query("SELECT rule_code,status FROM data_quality_result " +
                "WHERE dataset='MARKET_QUOTE_DAILY' AND target_date=? AND run_id=? ORDER BY rule_code",
                B3IntegrationSupport.T, a1.get("run_id"));
        assertEquals(7, q1.size()); assertTrue(q1.stream().allMatch(r -> "PASS".equals(r.get("status"))));
        LocalDateTime asOf = B3Time.parseAsOf(String.valueOf(m1.get("asOf")));
        String recomputed = MarketDailySelector.checksum(LocalDate.parse(B3IntegrationSupport.T), asOf,
                listOf(refs, "scopeCodes"), listOf(refs, "missingCodes"), stubsForChecksum(items1));
        assertEquals(String.valueOf(s1.get("checksum")), recomputed);

        // visible_at > asOf 的新 quote 不进入同一 asOf 的复用快照
        quote("Q-600000-LATE", "600000", "2026-12-25 19:00:00.000", "2026-12-25 19:00:01.000",
                "2026-12-25 19:00:02.000", "10.50", "10.80", "10.20", false);
        int rc2 = DailyMarketQualityJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T,
                "--asOf", B3IntegrationSupport.AS_OF_ISO, "--triggeredBy", "it"});
        assertEquals(0, rc2);
        Map<String, Object> a2 = latestAttempt(B3Constants.STAGE_MARKET_QUALITY);
        assertEquals("SUCCESS", a2.get("status")); assertEquals(sid1, a2.get("output_snapshot_id"));
        assertEquals(Boolean.TRUE, metrics(a2).get("snapshotReused"));
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_snapshot WHERE " +
                "snapshot_type='MARKET_QUOTE_DAILY' AND target_date=?", B3IntegrationSupport.T));
        assertEquals(refsRaw1, snapshot(sid1).get("source_refs_json"));
        assertEquals("Q-600000-1", B3IntegrationSupport.str("SELECT event_id FROM market_daily_snapshot_item WHERE snapshot_id=?", sid1));
        assertEquals(s1.get("checksum"), snapshot(sid1).get("checksum"));

        // 同 asOf 增加关注 code（selected 不变）：必须有作用域门，旧快照原样不动且不落新快照
        seedWatch("510300", true);
        int rc3 = DailyMarketQualityJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T,
                "--asOf", B3IntegrationSupport.AS_OF_ISO, "--triggeredBy", "it"});
        assertEquals(1, rc3);
        Map<String, Object> a3 = latestAttempt(B3Constants.STAGE_MARKET_QUALITY);
        assertEquals("FAILED", a3.get("status")); assertEquals(B3Constants.ERROR_SNAPSHOT_SCOPE_CHANGED, a3.get("error_code"));
        assertTrue(a3.get("output_snapshot_id") == null || String.valueOf(a3.get("output_snapshot_id")).isEmpty());
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_snapshot WHERE snapshot_type='MARKET_QUOTE_DAILY'"));
        assertEquals(refsRaw1, snapshot(sid1).get("source_refs_json"));
        assertEquals(s1.get("checksum"), snapshot(sid1).get("checksum"));
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM market_daily_snapshot_item WHERE snapshot_id=?", sid1));

        // 新 asOf：新快照载入新 scope/missing，旧 PUBLISHED 不变；缺覆盖 => WARN 不阻断 PUBLISHED
        int rc4 = DailyMarketQualityJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T,
                "--asOf", AS_OF2_ISO, "--triggeredBy", "it"});
        assertEquals(0, rc4);
        Map<String, Object> a4 = latestAttempt(B3Constants.STAGE_MARKET_QUALITY);
        assertEquals("SUCCESS", a4.get("status"));
        String sid2 = String.valueOf(a4.get("output_snapshot_id")); assertNotEquals(sid1, sid2);
        Map<String, Object> m4 = metrics(a4); assertEquals("WARN", m4.get("qualityOverall"));
        Map<String, Object> s2 = snapshot(sid2);
        assertEquals("PUBLISHED", s2.get("status")); assertEquals("WARN", s2.get("quality_status"));
        Map<String, Object> refs2 = B3Json.readMap(String.valueOf(s2.get("source_refs_json")));
        assertEquals(List.of("510300", "600000"), listOf(refs2, "scopeCodes"));
        assertEquals(List.of("510300"), listOf(refs2, "missingCodes"));
        assertEquals(2, ((Number) refs2.get("scopeCount")).intValue());
        assertEquals(1, ((Number) refs2.get("missingCount")).intValue());
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM market_daily_snapshot_item WHERE snapshot_id=?", sid2));
        assertEquals(2L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_snapshot WHERE snapshot_type='MARKET_QUOTE_DAILY'"));
        // old snapshot bytes unchanged after new asOf
        assertEquals(refsRaw1, snapshot(sid1).get("source_refs_json"));
        assertEquals(s1.get("checksum"), snapshot(sid1).get("checksum"));
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM market_daily_snapshot_item WHERE snapshot_id=?", sid1));
    }

    @Test
    void qualityGateFailureBlocksPublishAndSameAsOfIsAsofFailureThenNewAsOfCanBuild() throws Exception {
        seedSourceState(false); seedWatch("600000", true);
        quote("Q-BAD", "600000", "2026-12-25 15:00:00.000", "2026-12-25 15:00:01.000",
                "2026-12-25 15:00:02.000", "9.50", "9.00", "10.00", false); // high<low => FIELD_VALID FAIL
        int rc1 = DailyMarketQualityJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T,
                "--asOf", B3IntegrationSupport.AS_OF_ISO, "--triggeredBy", "it"});
        assertEquals(1, rc1);
        Map<String, Object> a1 = latestAttempt(B3Constants.STAGE_MARKET_QUALITY);
        assertEquals("FAILED", a1.get("status")); assertEquals(B3Constants.ERROR_QUALITY_GATE_FAILED, a1.get("error_code"));
        String sidBad = String.valueOf(a1.get("output_snapshot_id")); assertNotNull(sidBad);
        Map<String, Object> bad = snapshot(sidBad);
        assertEquals("FAILED", bad.get("status")); assertEquals("FAIL", bad.get("quality_status"));
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM market_daily_snapshot_item WHERE snapshot_id=?", sidBad));
        assertEquals("FAIL", B3IntegrationSupport.str("SELECT status FROM data_quality_result WHERE dataset='MARKET_QUOTE_DAILY' " +
                "AND target_date=? AND rule_code='MARKET_FIELD_VALID'", B3IntegrationSupport.T));
        String badRefsRaw = String.valueOf(bad.get("source_refs_json"));
        String badChecksum = String.valueOf(bad.get("checksum"));
        // 同一 asOf 重跑：已有 FAILED snapshot => SNAPSHOT_ASOF_FAILED，旧 FAILED 不改、不新插
        int rc2 = DailyMarketQualityJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T,
                "--asOf", B3IntegrationSupport.AS_OF_ISO, "--triggeredBy", "it"});
        assertEquals(1, rc2);
        Map<String, Object> a2 = latestAttempt(B3Constants.STAGE_MARKET_QUALITY);
        assertEquals("FAILED", a2.get("status")); assertEquals(B3Constants.ERROR_SNAPSHOT_ASOF_FAILED, a2.get("error_code"));
        assertTrue(a2.get("output_snapshot_id") == null || String.valueOf(a2.get("output_snapshot_id")).isEmpty());
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_snapshot WHERE snapshot_type='MARKET_QUOTE_DAILY'"));
        assertEquals(badChecksum, snapshot(sidBad).get("checksum"));
        assertEquals(bad.get("status"), snapshot(sidBad).get("status"));
        assertEquals(badRefsRaw, String.valueOf(snapshot(sidBad).get("source_refs_json")));
        // 修正行情后换新 asOf，可再建 PUBLISHED，旧 FAILED 不动（new snapshot id）
        B3IntegrationSupport.update("UPDATE market_quote_snapshot SET price=10.00, high=10.20, low=9.90 WHERE event_id='Q-BAD'");
        int rc3 = DailyMarketQualityJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T,
                "--asOf", AS_OF2_ISO, "--triggeredBy", "it"});
        assertEquals(0, rc3);
        Map<String, Object> a3 = latestAttempt(B3Constants.STAGE_MARKET_QUALITY);
        assertEquals("SUCCESS", a3.get("status"));
        String sidGood = String.valueOf(a3.get("output_snapshot_id")); assertNotEquals(sidBad, sidGood);
        assertEquals("PUBLISHED", snapshot(sidGood).get("status"));
        assertEquals("FAILED", snapshot(sidBad).get("status")); assertEquals(badChecksum, snapshot(sidBad).get("checksum"));
        assertEquals(2L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_snapshot WHERE snapshot_type='MARKET_QUOTE_DAILY'"));
    }

    @Test
    void warnNullablePricePublishesAndEmptyScopeSkipsWithoutWrites() throws Exception {
        seedWatch("600000", true); seedWatch("510300", true);
        // no source state, one missing quote, stale selected, null price: all WARN (MEDIUM) not FAIL.
        quote("Q-NULLPRICE", "600000", "2026-12-25 15:00:00.000", "2026-12-25 15:00:01.000",
                "2026-12-25 15:00:02.000", null, null, null, true);
        int rc1 = DailyMarketQualityJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T,
                "--asOf", B3IntegrationSupport.AS_OF_ISO, "--triggeredBy", "it"});
        assertEquals(0, rc1);
        Map<String, Object> a1 = latestAttempt(B3Constants.STAGE_MARKET_QUALITY);
        assertEquals("SUCCESS", a1.get("status"));
        Map<String, Object> m1 = metrics(a1);
        assertEquals("WARN", m1.get("qualityOverall"));
        String sid1 = String.valueOf(a1.get("output_snapshot_id"));
        assertEquals("PUBLISHED", snapshot(sid1).get("status")); assertEquals("WARN", snapshot(sid1).get("quality_status"));
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM market_daily_snapshot_item WHERE snapshot_id=?", sid1));
        assertEquals("PASS", B3IntegrationSupport.str("SELECT status FROM data_quality_result WHERE dataset='MARKET_QUOTE_DAILY' " +
                "AND target_date=? AND rule_code='MARKET_FIELD_VALID'", B3IntegrationSupport.T));
        assertEquals("WARN", B3IntegrationSupport.str("SELECT status FROM data_quality_result WHERE dataset='MARKET_QUOTE_DAILY' " +
                "AND target_date=? AND rule_code='MARKET_SCOPE_COVERAGE'", B3IntegrationSupport.T));
        assertEquals("WARN", B3IntegrationSupport.str("SELECT status FROM data_quality_result WHERE dataset='MARKET_QUOTE_DAILY' " +
                "AND target_date=? AND rule_code='MARKET_STALE_PRESENT'", B3IntegrationSupport.T));
        assertEquals("WARN", B3IntegrationSupport.str("SELECT status FROM data_quality_result WHERE dataset='MARKET_QUOTE_DAILY' " +
                "AND target_date=? AND rule_code='MARKET_SOURCE_DEGRADED'", B3IntegrationSupport.T));
        // nullable price in snapshot item join is still returned, no missing flag replacement
        assertEquals("Q-NULLPRICE", B3IntegrationSupport.str("SELECT event_id FROM market_daily_snapshot_item WHERE snapshot_id=?", sid1));

        B3IntegrationSupport.update("DELETE FROM market_watch_item");
        long snapshots = B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_snapshot");
        long quality = B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_quality_result");
        int rc2 = DailyMarketQualityJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T,
                "--asOf", AS_OF2_ISO, "--triggeredBy", "it"});
        assertEquals(0, rc2);
        Map<String, Object> a2 = latestAttempt(B3Constants.STAGE_MARKET_QUALITY);
        assertEquals("SKIPPED", a2.get("status")); assertEquals(B3Constants.ERROR_WATCH_SCOPE_EMPTY, a2.get("error_code"));
        assertEquals(snapshots, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_snapshot"));
        assertEquals(quality, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_quality_result"));
    }
}
