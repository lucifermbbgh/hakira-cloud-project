package com.hakira.ledger.spark.dataset;

import com.hakira.ledger.spark.b3.B3Db;
import com.hakira.ledger.spark.b3.B3IntegrationSupport;
import com.hakira.ledger.spark.b3.B3Json;
import com.hakira.ledger.spark.b3.B3Lock;
import com.hakira.ledger.spark.b3.B3Time;
import com.hakira.ledger.spark.job.ResearchDatasetBuildJob;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PHASE3-07 DatasetVersion 构建的隔离 MySQL 集成测试（不读也不写 dev 数据）。
 * 依赖本地 MySQL(127.0.0.1:3307, root/root) + file/phase44_research_data_foundation.sql；不可用时自动跳过。
 */
class ResearchDatasetBuildJobIntegrationTest {
    private static final String AS_OF = "2026-12-25";
    private static final String FROM = "2026-12-21";
    private static final String[] OPEN = {"2026-12-21", "2026-12-22", "2026-12-23", "2026-12-24", "2026-12-25"};
    private static final String[] CODES = {"600000", "600001", "600002"};
    private static final String[] INDEXES = {"000300", "000688"};
    private static final String CLOSED = "2026-12-26";

    private static boolean initialized = false;

    @BeforeAll
    static void setUpClass() throws Exception {
        Assumptions.assumeTrue(B3IntegrationSupport.available(),
                "local MySQL 3307 unavailable; ResearchDatasetBuildJobIntegrationTest skipped");
        Path phase44 = findPhase44();
        Assumptions.assumeTrue(phase44 != null, "file/phase44_research_data_foundation.sql unavailable; IT skipped");
        B3IntegrationSupport.init("research_dataset");
        String sourceDb = System.getProperty("hakira.test.sourceDb", "hakira_ledger_dev");
        String phase44Sql = Files.readString(phase44, StandardCharsets.UTF_8);
        try (Connection c = B3IntegrationSupport.connect(); Statement st = c.createStatement()) {
            for (String table : List.of("market_daily_bar", "market_index_bar", "market_instrument")) {
                st.execute("CREATE TABLE `" + table + "` LIKE `" + sourceDb + "`.`" + table + "`");
            }
            for (String table : List.of("quant_dataset_version", "quant_dataset_component",
                    "quant_dataset_coverage_daily")) {
                st.execute(extractCreateTable(phase44Sql, table));
            }
        }
        initialized = true;
    }

    @AfterAll
    static void tearDownClass() {
        if (initialized) B3IntegrationSupport.drop();
    }

    private static Path findPhase44() {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (root != null) {
            Path p = root.resolve("file/phase44_research_data_foundation.sql");
            if (Files.exists(p)) return p;
            root = root.getParent();
        }
        return null;
    }

    private static String extractCreateTable(String sql, String table) {
        String marker = "CREATE TABLE IF NOT EXISTS " + table;
        int start = sql.indexOf(marker);
        if (start < 0) throw new IllegalStateException("missing phase44 DDL for " + table);
        int end = sql.indexOf(';', start);
        if (end < 0) throw new IllegalStateException("unterminated phase44 DDL for " + table);
        return sql.substring(start, end + 1);
    }

    @BeforeEach
    void setUp() throws Exception {
        B3IntegrationSupport.reset();
        seedCalendar();
        seedInstruments();
    }

    // ---------------- fixtures ----------------

    private static void seedCalendar() throws SQLException {
        for (int i = 0; i < OPEN.length; i++) {
            String prev = i == 0 ? null : OPEN[i - 1];
            String next = i == OPEN.length - 1 ? null : OPEN[i + 1];
            B3IntegrationSupport.insert("market_calendar", "trade_date", OPEN[i],
                    "prev_trade_date", prev, "next_trade_date", next, "is_open", 1);
        }
        // 覆盖范围内但休市（用于 AS_OF_NOT_TRADING_DAY 守卫）
        B3IntegrationSupport.insert("market_calendar", "trade_date", CLOSED,
                "is_open", 0);
    }

    private static void seedInstruments() throws SQLException {
        for (String code : CODES) {
            B3IntegrationSupport.insert("market_instrument", "code", code, "name", "测试股票" + code,
                    "market", "SH", "board", "MAIN", "asset_type", "STOCK");
        }
        B3IntegrationSupport.insert("market_instrument", "code", "510300", "name", "测试ETF",
                "market", "SH", "board", "ETF", "asset_type", "ETF");
    }

    private static void seedBars() throws SQLException {
        for (int ci = 0; ci < CODES.length; ci++) {
            for (int di = 0; di < OPEN.length; di++) {
                String base = ci == 0 ? "10.0000" : ci == 1 ? "20.0000" : "30.0000";
                BigDecimal b = new BigDecimal(base);
                BigDecimal open = b.add(new BigDecimal("0.1000"));
                BigDecimal high = b.add(new BigDecimal("0.6000"));
                BigDecimal low = b.add(new BigDecimal("0.0500"));
                BigDecimal close = b.add(new BigDecimal("0.3000"));
                BigDecimal preClose = b.add(new BigDecimal("0.0500"));
                BigDecimal amount = close.multiply(new BigDecimal(100000 + ci * 1000 + di));
                insertDailyBar(CODES[ci], OPEN[di], open.toPlainString(), high.toPlainString(),
                        low.toPlainString(), close.toPlainString(), preClose.toPlainString(),
                        100000L + ci * 1000L + di, amount.setScale(2).toPlainString(),
                        "1.000000", "NORMAL", "it-batch");
            }
        }
        // 非 STOCK 行必须被 MARKET_DAILY_BAR 过滤掉
        for (String day : OPEN) {
            insertDailyBar("510300", day, "4.0000", "4.2000", "3.9000", "4.1000", "4.0000",
                    500000L, "2050000.00", "0.500000", "NORMAL", "it-batch-etf");
        }
        for (int ii = 0; ii < INDEXES.length; ii++) {
            int days = ii == 0 ? OPEN.length : OPEN.length - 1; // 000688 少一天，验证 indexCoverage
            for (int di = 0; di < days; di++) {
                BigDecimal base = new BigDecimal(ii == 0 ? "3.8000" : "9.0000");
                BigDecimal open = base.add(new BigDecimal("0.0100"));
                BigDecimal high = base.add(new BigDecimal("0.0500"));
                BigDecimal low = base;
                BigDecimal close = base.add(new BigDecimal("0.0200"));
                B3IntegrationSupport.insert("market_index_bar",
                        "index_code", INDEXES[ii], "trade_date", OPEN[di],
                        "open", open.toPlainString(), "high", high.toPlainString(),
                        "low", low.toPlainString(), "close", close.toPlainString(),
                        "volume", 1000000L + di, "amount", "3850000.00", "batch_id", "it-index");
            }
        }
    }

    private static void insertDailyBar(String code, String tradeDate, String open, String high,
                                       String low, String close, String preClose, long volume,
                                       String amount, String turnover, String status, String batch)
            throws SQLException {
        try (Connection c = B3IntegrationSupport.connect();
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO market_daily_bar(code,trade_date,open,high,low,close,pre_close,volume," +
                     "amount,turnover_rate,trade_status,batch_id) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setString(1, code);
            ps.setString(2, tradeDate);
            ps.setBigDecimal(3, new BigDecimal(open));
            ps.setBigDecimal(4, new BigDecimal(high));
            ps.setBigDecimal(5, new BigDecimal(low));
            ps.setBigDecimal(6, new BigDecimal(close));
            ps.setBigDecimal(7, new BigDecimal(preClose));
            ps.setLong(8, volume);
            ps.setBigDecimal(9, new BigDecimal(amount));
            ps.setBigDecimal(10, new BigDecimal(turnover));
            ps.setString(11, status);
            ps.setString(12, batch);
            ps.executeUpdate();
        }
    }

    private static int run(String asOf, String from) throws Exception {
        return ResearchDatasetBuildJob.run(new String[]{"--asOf", asOf, "--from", from,
                "--triggeredBy", "it"});
    }

    private static int runHappy() throws Exception {
        return run(AS_OF, FROM);
    }

    private static Map<String, Object> dataset(String id) throws SQLException {
        return B3IntegrationSupport.one("SELECT * FROM quant_dataset_version WHERE dataset_version_id=?", id);
    }

    private static Map<String, Object> latestAttemptFor(String asOf) throws SQLException {
        return B3IntegrationSupport.one("SELECT a.* FROM quant_pipeline_run r " +
                "JOIN quant_pipeline_run_attempt a ON a.run_id=r.run_id " +
                "WHERE r.pipeline_definition_id='P3_R1_RESEARCH_DATA' AND r.stage='DATASET_BUILD' " +
                "AND r.trade_date=? ORDER BY a.attempt DESC LIMIT 1", asOf);
    }

    private static Map<String, Object> latestAttempt() throws SQLException {
        return latestAttemptFor(AS_OF);
    }

    // ---------------- tests ----------------

    @Test
    void buildPublishesComponentsCoverageQualityLineageAndLedger() throws Exception {
        seedBars();
        assertEquals(0, runHappy());
        Map<String, Object> v = dataset("DSV-20261225-0001");
        assertNotNull(v);
        assertEquals("MARKET_DAILY_STOCK", v.get("dataset_code"));
        assertEquals("CN_A_SHARE_STOCK", v.get("scope"));
        assertEquals(1, ((Number) v.get("version_no")).intValue());
        assertEquals("PUBLISHED", v.get("status"));
        assertEquals("PASS", v.get("quality_status"));
        assertEquals("p3-07-dataset-v1", v.get("engine_version"));
        assertEquals("RESEARCH_DATASET_V1", v.get("checksum_version"));
        assertEquals("market_daily_bar+market_calendar+market_index_bar", v.get("source"));
        assertEquals("QPR-20261225-DATASET_BUILD", v.get("run_id"));
        assertEquals("it", v.get("created_by"));
        assertNull(v.get("supersedes_dataset_version_id"));
        assertEquals(29L, ((Number) v.get("row_count")).longValue());
        String checksum = String.valueOf(v.get("checksum"));
        assertEquals(64, checksum.length());
        String refs = String.valueOf(v.get("source_refs_json"));
        assertTrue(refs.contains("PUBLIC_POC_MARKET_DATA"));
        assertTrue(refs.replace(" ", "").contains("\"assetType\":\"STOCK\""));

        assertEquals(15L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM market_daily_bar b " +
                "JOIN market_instrument i ON i.code=b.code AND i.asset_type='STOCK' " +
                "WHERE b.trade_date BETWEEN ? AND ?", FROM, AS_OF));
        assertEquals(5L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM market_calendar " +
                "WHERE trade_date BETWEEN ? AND ?", FROM, AS_OF));
        assertEquals(9L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM market_index_bar " +
                "WHERE trade_date BETWEEN ? AND ?", FROM, AS_OF));

        List<Map<String, Object>> comps = B3IntegrationSupport.query(
                "SELECT * FROM quant_dataset_component WHERE dataset_version_id=? ORDER BY component_type",
                "DSV-20261225-0001");
        assertEquals(3, comps.size());
        Map<String, Map<String, Object>> byType = new LinkedHashMap<>();
        for (Map<String, Object> c : comps) byType.put(String.valueOf(c.get("component_type")), c);
        assertEquals(15L, ((Number) byType.get("MARKET_DAILY_BAR").get("row_count")).longValue());
        assertEquals(3L, ((Number) byType.get("MARKET_DAILY_BAR").get("distinct_code_count")).longValue());
        assertEquals(5L, ((Number) byType.get("MARKET_CALENDAR").get("row_count")).longValue());
        assertNull(byType.get("MARKET_CALENDAR").get("distinct_code_count"));
        assertEquals(9L, ((Number) byType.get("MARKET_INDEX_BAR").get("row_count")).longValue());
        assertEquals(2L, ((Number) byType.get("MARKET_INDEX_BAR").get("distinct_code_count")).longValue());
        for (Map<String, Object> c : comps) {
            assertEquals("PASS", c.get("quality_status"));
            assertEquals("RESEARCH_DS_COMPONENT_V1", c.get("checksum_version"));
            assertEquals(64, String.valueOf(c.get("checksum")).length());
        }
        // 存储的 component 行可复算出同一个整体 checksum
        List<ResearchDatasetChecksum.ComponentHash> hashes = new ArrayList<>();
        for (Map<String, Object> c : comps) {
            hashes.add(new ResearchDatasetChecksum.ComponentHash(String.valueOf(c.get("component_type")),
                    ((Number) c.get("row_count")).longValue(), String.valueOf(c.get("checksum"))));
        }
        assertEquals(checksum, ResearchDatasetChecksum.overallChecksum(LocalDate.parse(AS_OF),
                LocalDate.parse(FROM), LocalDate.parse(AS_OF), hashes));

        assertEquals(5L, B3IntegrationSupport.longVal(
                "SELECT COUNT(*) FROM quant_dataset_coverage_daily WHERE dataset_version_id=?",
                "DSV-20261225-0001"));
        Map<String, Object> cov = B3IntegrationSupport.one(
                "SELECT * FROM quant_dataset_coverage_daily WHERE dataset_version_id=? AND trade_date=?",
                "DSV-20261225-0001", AS_OF);
        assertEquals(3L, ((Number) cov.get("row_count")).longValue());
        assertEquals(3, ((Number) cov.get("code_count")).intValue());
        assertEquals(3, ((Number) cov.get("reference_code_count")).intValue());
        assertEquals(0, new BigDecimal("1.000000").compareTo((BigDecimal) cov.get("coverage_ratio")));
        assertEquals(0, ((Number) cov.get("invalid_row_count")).intValue());
        assertEquals("PASS", cov.get("status"));

        List<Map<String, Object>> q = B3IntegrationSupport.query(
                "SELECT rule_code,severity,status,checked_count,failed_count FROM data_quality_result " +
                "WHERE dataset=? ORDER BY rule_code", "DSV-20261225-0001");
        assertEquals(7, q.size());
        for (Map<String, Object> row : q) {
            assertEquals("PASS", row.get("status"), String.valueOf(row.get("rule_code")));
            assertEquals(0L, ((Number) row.get("failed_count")).longValue());
        }

        assertEquals(4L, B3IntegrationSupport.longVal(
                "SELECT COUNT(*) FROM data_lineage WHERE target_type='DATASET_VERSION' AND target_id=?",
                "DSV-20261225-0001"));
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_lineage " +
                "WHERE target_id=? AND relation='DERIVED_FROM' AND source_type='RUN' " +
                "AND source_id='QPR-20261225-DATASET_BUILD'", "DSV-20261225-0001"));
        assertEquals(3L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_lineage " +
                "WHERE target_id=? AND relation='AGGREGATES' AND source_id=?",
                "DSV-20261225-0001", FROM + ".." + AS_OF));

        Map<String, Object> att = latestAttempt();
        assertEquals("SUCCESS", att.get("status"));
        assertEquals(1, ((Number) att.get("attempt")).intValue());
        assertEquals("DSV-20261225-0001", att.get("output_snapshot_id"));
        assertNull(att.get("error_code"));
        Map<String, Object> metrics = B3Json.readMap(String.valueOf(att.get("metrics_json")));
        assertEquals(false, metrics.get("reused"));
        assertEquals("DSV-20261225-0001", metrics.get("datasetVersionId"));
        assertEquals("PASS", metrics.get("qualityStatus"));
        assertEquals(checksum, metrics.get("checksum"));
        assertEquals(29L, ((Number) metrics.get("rowCount")).longValue());
        assertEquals(3, ((Number) metrics.get("componentCount")).intValue());
        assertEquals(3, ((List<?>) metrics.get("components")).size());
        Map<String, Object> mq = castMap(metrics.get("quality"));
        assertEquals("PASS", mq.get("overall"));
        assertEquals(7, ((List<?>) mq.get("rules")).size());
        Map<String, Object> mc = castMap(metrics.get("coverage"));
        assertEquals(5, ((Number) mc.get("tradeDayCount")).intValue());
        assertEquals(0, ((Number) mc.get("daysWithoutStockBar")).intValue());
        assertEquals(0, ((Number) mc.get("warnDayCount")).intValue());

        Map<String, Object> run = B3IntegrationSupport.one("SELECT * FROM quant_pipeline_run " +
                "WHERE run_id='QPR-20261225-DATASET_BUILD'");
        assertEquals("P3_R1_RESEARCH_DATA|2026-12-25|DATASET_BUILD", run.get("run_key"));
        assertEquals("SUCCESS", run.get("status"));
        assertEquals(1, ((Number) run.get("attempt")).intValue());
        assertEquals(att.get("attempt_id"), run.get("current_attempt_id"));
    }

    @Test
    void rerunSameDataReusesWithZeroWritesAndAppendsAttempt() throws Exception {
        seedBars();
        assertEquals(0, runHappy());
        String qualityBefore = B3IntegrationSupport.str("SELECT GROUP_CONCAT(CONCAT(rule_code,':',status," +
                "':',checked_count,':',failed_count,':',as_of) ORDER BY rule_code) FROM data_quality_result");
        String datasetBefore = B3IntegrationSupport.str("SELECT CONCAT(checksum,':',created_at,':',as_of_time) " +
                "FROM quant_dataset_version WHERE dataset_version_id='DSV-20261225-0001'");
        String firstAttemptMetrics = B3IntegrationSupport.str("SELECT metrics_json FROM " +
                "quant_pipeline_run_attempt WHERE attempt=1");

        assertEquals(0, runHappy());
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_dataset_version"));
        assertEquals(3L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_dataset_component"));
        assertEquals(5L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_dataset_coverage_daily"));
        assertEquals(7L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_quality_result"));
        assertEquals(4L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_lineage"));
        assertEquals(qualityBefore, B3IntegrationSupport.str("SELECT GROUP_CONCAT(CONCAT(rule_code,':'," +
                "status,':',checked_count,':',failed_count,':',as_of) ORDER BY rule_code) " +
                "FROM data_quality_result"));
        assertEquals(datasetBefore, B3IntegrationSupport.str("SELECT CONCAT(checksum,':',created_at,':'," +
                "as_of_time) FROM quant_dataset_version WHERE dataset_version_id='DSV-20261225-0001'"));
        assertEquals(firstAttemptMetrics, B3IntegrationSupport.str("SELECT metrics_json FROM " +
                "quant_pipeline_run_attempt WHERE attempt=1"));

        Map<String, Object> att = latestAttempt();
        assertEquals(2, ((Number) att.get("attempt")).intValue());
        assertEquals("SUCCESS", att.get("status"));
        assertEquals("DSV-20261225-0001", att.get("output_snapshot_id"));
        Map<String, Object> metrics = B3Json.readMap(String.valueOf(att.get("metrics_json")));
        assertEquals(true, metrics.get("reused"));
        assertEquals("DSV-20261225-0001", metrics.get("datasetVersionId"));
        assertEquals("DSV-20261225-0001", metrics.get("reusedFromDatasetVersionId"));
        assertEquals("PASS", metrics.get("qualityStatus"));
        assertEquals(2L, B3IntegrationSupport.longVal(
                "SELECT COUNT(*) FROM quant_pipeline_run_attempt"));
        assertEquals(2, ((Number) B3IntegrationSupport.one("SELECT * FROM quant_pipeline_run")
                .get("attempt")).intValue());
    }

    @Test
    void changedDataOrScopeVersionCreatesNewVersionAndKeepsOldEvidenceImmutable() throws Exception {
        seedBars();
        assertEquals(0, runHappy());
        Map<String, Object> v1Before = dataset("DSV-20261225-0001");
        String v1Checksum = String.valueOf(v1Before.get("checksum"));
        String oldQualAsOf = B3IntegrationSupport.str("SELECT MIN(as_of) FROM data_quality_result " +
                "WHERE dataset='DSV-20261225-0001'");

        // 修改一条 bar 的 close（仍在 [low, high] 内）→ 新 checksum → 新版本 + supersedes
        B3IntegrationSupport.update("UPDATE market_daily_bar SET close='10.4000' " +
                "WHERE code='600000' AND trade_date=?", AS_OF);
        assertEquals(0, runHappy());
        Map<String, Object> v2 = dataset("DSV-20261225-0002");
        assertNotNull(v2);
        assertEquals(2, ((Number) v2.get("version_no")).intValue());
        assertEquals("DSV-20261225-0001", v2.get("supersedes_dataset_version_id"));
        assertNotEquals(v1Checksum, v2.get("checksum"));
        assertEquals("PUBLISHED", v2.get("status"));
        assertEquals("PASS", v2.get("quality_status"));
        assertEquals(2L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_dataset_version"));
        assertEquals(6L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_dataset_component"));
        assertEquals(10L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_dataset_coverage_daily"));
        assertEquals(14L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_quality_result"));
        assertEquals(8L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_lineage"));

        Map<String, Object> v1After = dataset("DSV-20261225-0001");
        assertEquals(v1Before, v1After);
        assertEquals(oldQualAsOf, B3IntegrationSupport.str("SELECT MIN(as_of) FROM data_quality_result " +
                "WHERE dataset='DSV-20261225-0001'"));
        assertEquals(oldQualAsOf, B3IntegrationSupport.str("SELECT MIN(as_of) FROM data_quality_result " +
                "WHERE dataset='DSV-20261225-0001'"));

        // engine_version 不同 → 不复用 → 新版本
        B3IntegrationSupport.update("UPDATE quant_dataset_version SET engine_version='legacy-engine' " +
                "WHERE dataset_version_id='DSV-20261225-0002'");
        assertEquals(0, runHappy());
        Map<String, Object> v3 = dataset("DSV-20261225-0003");
        assertNotNull(v3);
        assertEquals("DSV-20261225-0002", v3.get("supersedes_dataset_version_id"));
        assertEquals("p3-07-dataset-v1", v3.get("engine_version"));

        // checksum_version 不同 → 不复用 → 新版本
        B3IntegrationSupport.update("UPDATE quant_dataset_version SET checksum_version='RESEARCH_DATASET_V0' " +
                "WHERE dataset_version_id='DSV-20261225-0003'");
        assertEquals(0, runHappy());
        Map<String, Object> v4 = dataset("DSV-20261225-0004");
        assertNotNull(v4);
        assertEquals("DSV-20261225-0003", v4.get("supersedes_dataset_version_id"));

        // 范围不同 → 同 asOf 新版本，无同范围 PUBLISHED → supersedes=null
        assertEquals(0, run(AS_OF, "2026-12-22"));
        Map<String, Object> v5 = dataset("DSV-20261225-0005");
        assertNotNull(v5);
        assertEquals("2026-12-22", String.valueOf(v5.get("date_from")));
        assertNull(v5.get("supersedes_dataset_version_id"));
        assertEquals(5L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_dataset_version"));
        assertEquals(5L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_pipeline_run_attempt"));
    }

    @Test
    void invalidFieldFailsQualityGateAndOldPublishedIsNotConsumedForReuse() throws Exception {
        seedBars();
        assertEquals(0, runHappy());
        Map<String, Object> v1Before = dataset("DSV-20261225-0001");
        String oldQualityAsOf = B3IntegrationSupport.str("SELECT MIN(as_of) FROM data_quality_result " +
                "WHERE dataset='DSV-20261225-0001'");

        B3IntegrationSupport.update("UPDATE market_daily_bar SET high='1.0000' " +
                "WHERE code='600000' AND trade_date=?", AS_OF);
        int rc = runHappy();
        assertEquals(1, rc);
        Map<String, Object> v2 = dataset("DSV-20261225-0002");
        assertNotNull(v2);
        assertEquals("FAILED", v2.get("status"));
        assertEquals("FAIL", v2.get("quality_status"));
        assertEquals("DSV-20261225-0001", v2.get("supersedes_dataset_version_id"));
        assertEquals(7L, B3IntegrationSupport.longVal(
                "SELECT COUNT(*) FROM data_quality_result WHERE dataset='DSV-20261225-0002'"));
        Map<String, Object> fieldRule = B3IntegrationSupport.one("SELECT * FROM data_quality_result " +
                "WHERE dataset='DSV-20261225-0002' AND rule_code='RESEARCH_FIELD_VALID'");
        assertEquals("FAIL", fieldRule.get("status"));
        assertEquals("HIGH", fieldRule.get("severity"));
        assertEquals(1L, ((Number) fieldRule.get("failed_count")).longValue());
        Map<String, Object> att = latestAttempt();
        assertEquals("FAILED", att.get("status"));
        assertEquals("QUALITY_GATE_FAILED", att.get("error_code"));
        assertEquals("DSV-20261225-0002", att.get("output_snapshot_id"));
        assertEquals("FAILED", B3IntegrationSupport.str("SELECT status FROM quant_pipeline_run"));
        assertEquals(v1Before, dataset("DSV-20261225-0001"));
        assertEquals(oldQualityAsOf, B3IntegrationSupport.str("SELECT MIN(as_of) FROM data_quality_result " +
                "WHERE dataset='DSV-20261225-0001'"));
        assertEquals(4L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_lineage " +
                "WHERE target_id='DSV-20261225-0002'"));

        // 恢复数据 → checksum 与 v1 相同 → 复用 v1（FAILED v2 不阻塞，也不被复用）
        B3IntegrationSupport.update("UPDATE market_daily_bar SET high='10.6000' " +
                "WHERE code='600000' AND trade_date=?", AS_OF);
        assertEquals(0, runHappy());
        assertEquals(2L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_dataset_version"));
        Map<String, Object> att3 = latestAttempt();
        assertEquals("SUCCESS", att3.get("status"));
        assertEquals("DSV-20261225-0001", att3.get("output_snapshot_id"));
        Map<String, Object> metrics = B3Json.readMap(String.valueOf(att3.get("metrics_json")));
        assertEquals(true, metrics.get("reused"));
        assertEquals("PASS", metrics.get("qualityStatus"));
    }

    @Test
    void zeroStockBarsFailsDailyHasBarsWithFailedDatasetEvidence() throws Exception {
        // 有日历/标的，但完全没有 STOCK bar（ETF bar 也不得计入）
        insertDailyBar("510300", AS_OF, "4.0000", "4.2000", "3.9000", "4.1000", "4.0000",
                500000L, "2050000.00", "0.500000", "NORMAL", "it-batch-etf");
        int rc = runHappy();
        assertEquals(1, rc);
        Map<String, Object> v1 = dataset("DSV-20261225-0001");
        assertEquals("FAILED", v1.get("status"));
        assertEquals("FAIL", v1.get("quality_status"));
        Map<String, Object> rule = B3IntegrationSupport.one("SELECT * FROM data_quality_result " +
                "WHERE dataset='DSV-20261225-0001' AND rule_code='RESEARCH_DAILY_HAS_BARS'");
        assertEquals("FAIL", rule.get("status"));
        assertEquals(5L, ((Number) rule.get("checked_count")).longValue());
        assertEquals(5L, ((Number) rule.get("failed_count")).longValue());
        assertEquals(5L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_dataset_coverage_daily " +
                "WHERE dataset_version_id='DSV-20261225-0001' AND status='FAIL'"));
        assertEquals("FAILED", latestAttempt().get("status"));
        assertEquals("QUALITY_GATE_FAILED", latestAttempt().get("error_code"));
    }

    @Test
    void guardFailuresRecordAttemptWithoutDatasetVersion() throws Exception {
        int rc = run("2026-12-26", "2026-12-21"); // 日历内休市日
        assertEquals(1, rc);
        assertEquals("AS_OF_NOT_TRADING_DAY", latestAttemptFor("2026-12-26").get("error_code"));
        assertEquals("FAILED", latestAttemptFor("2026-12-26").get("status"));
        assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_dataset_version"));

        rc = run("2099-01-01", "2018-01-02"); // 未来
        assertEquals(1, rc);
        assertEquals("TRADE_DATE_IN_FUTURE", latestAttemptFor("2099-01-01").get("error_code"));

        rc = run(AS_OF, "2018-01-02"); // from 早于日历覆盖
        assertEquals(1, rc);
        assertEquals("CALENDAR_NOT_COVERED", latestAttemptFor(AS_OF).get("error_code"));

        rc = run(AS_OF, "2026-12-20"); // from 不在日历开市日
        assertEquals(1, rc);
        assertEquals("CALENDAR_NOT_COVERED", latestAttemptFor(AS_OF).get("error_code"));

        assertEquals(4L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_pipeline_run_attempt"));
        assertEquals(2, ((Number) B3IntegrationSupport.one("SELECT * FROM quant_pipeline_run " +
                "WHERE trade_date=?", AS_OF).get("attempt")).intValue());
        assertEquals(1, ((Number) B3IntegrationSupport.one("SELECT * FROM quant_pipeline_run " +
                "WHERE trade_date='2026-12-26'").get("attempt")).intValue());
        assertEquals(3L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_pipeline_run"));
        assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_dataset_version"));
        assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_dataset_component"));
        assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_dataset_coverage_daily"));
        assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_quality_result"));
        assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_lineage"));
        assertEquals("FAILED", B3IntegrationSupport.str("SELECT status FROM quant_pipeline_run WHERE trade_date=?", AS_OF));
    }

    @Test
    void lockBusyReturnsThreeWithoutAttemptOrRows() throws Exception {
        seedBars();
        try (B3Lock lock = new B3Lock(B3IntegrationSupport.settings(),
                ResearchDatasetConstants.lockName(LocalDate.parse(AS_OF)))) {
            assertTrue(lock.acquire());
            assertEquals(3, runHappy());
            assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_pipeline_run_attempt"));
            assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_pipeline_run"));
            assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_dataset_version"));
        }
        assertEquals(0, runHappy());
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_dataset_version"));
    }

    @Test
    void orphanRunningAttemptIsFailedByNextLockAcquisition() throws Exception {
        seedBars();
        LocalDate asOf = LocalDate.parse(AS_OF);
        ResearchDatasetRunLedger.AttemptContext orphan = ResearchDatasetRunLedger.begin(
                B3IntegrationSupport.settings(), asOf, LocalDateTime.parse("2026-12-25T18:00:00"), "it");
        B3IntegrationSupport.update("UPDATE quant_pipeline_run_attempt SET metrics_json='{\"orphan\":true}' " +
                "WHERE attempt_id=?", orphan.attemptId());
        assertEquals("RUNNING", B3IntegrationSupport.str(
                "SELECT status FROM quant_pipeline_run_attempt WHERE attempt_id=?", orphan.attemptId()));

        assertEquals(0, runHappy());
        assertEquals("FAILED", B3IntegrationSupport.str(
                "SELECT status FROM quant_pipeline_run_attempt WHERE attempt_id=?", orphan.attemptId()));
        assertEquals("ORPHANED_ATTEMPT", B3IntegrationSupport.str(
                "SELECT error_code FROM quant_pipeline_run_attempt WHERE attempt_id=?", orphan.attemptId()));
        assertNotNull(B3IntegrationSupport.str("SELECT finished_at FROM quant_pipeline_run_attempt " +
                "WHERE attempt_id=?", orphan.attemptId()));
        Map<String, Object> att2 = latestAttempt();
        assertEquals(2, ((Number) att2.get("attempt")).intValue());
        assertEquals("SUCCESS", att2.get("status"));
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_dataset_version"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object o) {
        return (Map<String, Object>) o;
    }
}