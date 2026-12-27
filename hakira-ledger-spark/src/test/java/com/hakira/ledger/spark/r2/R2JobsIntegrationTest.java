package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.b3.B3IntegrationSupport;
import com.hakira.ledger.spark.job.ResearchBacktestJob;
import com.hakira.ledger.spark.job.ResearchFactorCorrelationJob;
import com.hakira.ledger.spark.job.ResearchFactorPanelJob;
import com.hakira.ledger.spark.job.ResearchFactorValidationJob;
import com.hakira.ledger.spark.r2.support.R2Checksums;
import com.hakira.ledger.spark.r2.support.R2Locks;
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
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-08 四个 Spark R2 作业的隔离 MySQL 集成测试（临时 b3_it_ schema，不读写 dev 数据）。 */
class R2JobsIntegrationTest {
    private static final String DATASET = "DSV-20261225-000001";
    private static final String UNIVERSE = "US-20261225-000000000001";
    private static final String PANEL = "FP-20261225-00000001";
    private static final String VALIDATION = "VL-20261225-00000001";
    private static final String CORRELATION = "FC-20261225-00000001";
    private static final String STRATEGY = "SV-20261225-00000001";
    private static final String BACKTEST = "BT-20261225-00000001";
    private static final String DATASET_CHECKSUM = "1".repeat(64);
    private static final String UNIVERSE_CHECKSUM = "2".repeat(64);
    private static final String METRIC_HASH = "b".repeat(64);
    private static final String STRATEGY_HASH = "f".repeat(64);
    private static final LocalDate END = LocalDate.parse("2026-12-25");
    private static final LocalDate PANEL_FROM = LocalDate.parse("2026-12-21");
    private static final List<LocalDate> ALL_DAYS = allDays();
    private static final String[] CODES = {"600000", "600001", "600002"};
    private static final String SPEC = "{\"schemaVersion\":\"strategy-spec-v1\",\"strategyName\":\"it\"," +
            "\"description\":null,\"ruleType\":\"SCORE\",\"logicOp\":null,\"topN\":1," +
            "\"weighting\":\"EQUAL_WEIGHT\",\"executionPolicy\":\"NEXT_OPEN\"," +
            "\"items\":[{\"metricCode\":\"ROC20\",\"metricVersion\":\"v1\"," +
            "\"direction\":\"HIGHER\",\"weight\":\"1.0\"}]," +
            "\"rebalance\":{\"frequency\":\"DAILY\",\"n\":null}," +
            "\"exitPolicy\":{\"stopLossPct\":null,\"takeProfitPct\":null,\"maxHoldDays\":null}}";
    private static final String FEE_JSON = "{\"commissionMin\":\"5.00\",\"commissionRate\":\"0.00025\"," +
            "\"lotSize\":100,\"model\":\"RESEARCH_FEE_V1\",\"stampDutyRate\":\"0.0005\"," +
            "\"transferFeeRate\":\"0.00001\"}";
    private static final String INIT_JSON = "{\"cash\":\"1000000.00\",\"positions\":[]}";
    private static final String BENCH_JSON = "{\"indexCode\":\"000300\"}";

    private static List<LocalDate> allDays() {
        List<LocalDate> ds = new ArrayList<>();
        LocalDate d = LocalDate.parse("2026-12-01");
        for (int i = 0; i < 25; i++) ds.add(d.plusDays(i));
        return ds;
    }

    private static boolean initialized = false;

    @BeforeAll
    static void setUpClass() throws Exception {
        Assumptions.assumeTrue(B3IntegrationSupport.available(), "local MySQL 3307 unavailable; R2JobsIT skipped");
        Path phase45 = findPhase45();
        Assumptions.assumeTrue(phase45 != null, "phase45 DDL unavailable; R2JobsIT skipped");
        B3IntegrationSupport.init("r2_jobs");
        String sourceDb = System.getProperty("hakira.test.sourceDb", "hakira_ledger_dev");
        try (Connection c = B3IntegrationSupport.connect(); Statement st = c.createStatement()) {
            for (String t : List.of("market_daily_bar", "market_index_bar", "quant_dataset_version",
                    "quant_universe_snapshot", "quant_universe_snapshot_item", "quant_metric_version",
                    "quant_benchmark")) {
                st.execute("CREATE TABLE `" + t + "` LIKE `" + sourceDb + "`.`" + t + "`");
            }
            for (String s : phase45Statements(phase45)) st.execute(s);
        }
        initialized = true;
    }

    @AfterAll
    static void tearDownClass() { if (initialized) B3IntegrationSupport.drop(); }

    private static Path findPhase45() {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (root != null) {
            Path p = root.resolve("file/phase45_research_validation_backtest.sql");
            if (Files.exists(p)) return p;
            root = root.getParent();
        }
        return null;
    }

    private static List<String> phase45Statements(Path file) throws Exception {
        StringBuilder clean = new StringBuilder();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (!line.trim().startsWith("--")) clean.append(line).append('\n');
        }
        List<String> out = new ArrayList<>();
        for (String s : clean.toString().split(";")) {
            String t = s.trim();
            if (t.isEmpty() || t.toUpperCase().startsWith("USE ")) continue;
            out.add(t);
        }
        return out;
    }

    @BeforeEach
    void setUp() throws Exception {
        B3IntegrationSupport.reset();
        seedCalendar();
        seedBars();
        seedDatasetUniverseMetric();
        seedPanelValidationCorrelation();
        seedStrategyBacktest();
    }

    private static void seedCalendar() throws Exception {
        for (LocalDate d : ALL_DAYS) {
            B3IntegrationSupport.insert("market_calendar", "trade_date", d.toString(), "is_open", 1);
        }
    }

    private static void seedBars() throws Exception {
        try (Connection c = B3IntegrationSupport.connect()) {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO market_daily_bar(code,trade_date,open,high,low,close," +
                    "pre_close,volume,amount,turnover_rate,trade_status,batch_id) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)")) {
                for (int ci = 0; ci < CODES.length; ci++) {
                    BigDecimal prev = null;
                    for (int i = 0; i < ALL_DAYS.size(); i++) {
                        BigDecimal close;
                        if (ci == 0) close = new BigDecimal("10.0000").add(new BigDecimal("0.1000").multiply(BigDecimal.valueOf(i)));
                        else if (ci == 1) close = new BigDecimal("20.0000").add(new BigDecimal("0.2000").multiply(BigDecimal.valueOf(i)));
                        else close = new BigDecimal("30.0000").subtract(new BigDecimal("0.0500").multiply(BigDecimal.valueOf(i)));
                        BigDecimal pre = prev == null ? close : prev;
                        BigDecimal open = pre.setScale(4);
                        ps.setString(1, CODES[ci]);
                        ps.setString(2, ALL_DAYS.get(i).toString());
                        ps.setBigDecimal(3, open); ps.setBigDecimal(4, close.add(new BigDecimal("0.5000")));
                        ps.setBigDecimal(5, close.subtract(new BigDecimal("0.5000"))); ps.setBigDecimal(6, close);
                        ps.setBigDecimal(7, pre.setScale(4)); ps.setLong(8, 1_000_000L);
                        ps.setBigDecimal(9, close.multiply(new BigDecimal("1000000")).setScale(2, java.math.RoundingMode.HALF_UP));
                        ps.setBigDecimal(10, new BigDecimal("1.000000")); ps.setString(11, "NORMAL"); ps.setString(12, "it");
                        ps.addBatch(); prev = close;
                    }
                }
                ps.executeBatch();
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO market_index_bar(index_code,trade_date,open,high," +
                    "low,close,volume,amount,batch_id) VALUES(?,?,?,?,?,?,?,?,?)")) {
                for (int i = 0; i < ALL_DAYS.size(); i++) {
                    BigDecimal close = new BigDecimal("100.0000").add(new BigDecimal("0.5000").multiply(BigDecimal.valueOf(i)));
                    ps.setString(1, "000300"); ps.setString(2, ALL_DAYS.get(i).toString());
                    ps.setBigDecimal(3, close); ps.setBigDecimal(4, close.add(new BigDecimal("1")));
                    ps.setBigDecimal(5, close.subtract(new BigDecimal("1"))); ps.setBigDecimal(6, close);
                    ps.setLong(7, 1_000_000L); ps.setBigDecimal(8, new BigDecimal("1000000.00")); ps.setString(9, "it");
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        }
    }

    private static void seedDatasetUniverseMetric() throws Exception {
        B3IntegrationSupport.insert("quant_dataset_version",
                "dataset_version_id", DATASET, "dataset_code", "MARKET_DAILY_STOCK", "version_no", 1,
                "scope", "CN_A_SHARE_STOCK", "as_of_date", END.toString(), "as_of_time", "2026-12-25 18:00:00.000",
                "date_from", ALL_DAYS.get(0).toString(), "date_to", END.toString(), "row_count", 0L,
                "checksum", DATASET_CHECKSUM, "checksum_version", "RESEARCH_DATASET_V1", "quality_status", "PASS",
                "status", "PUBLISHED", "source", "market_daily_bar", "source_refs_json", "{}",
                "engine_version", "p3-07-dataset-v1", "created_by", "it");
        B3IntegrationSupport.insert("quant_universe_snapshot",
                "universe_snapshot_id", UNIVERSE, "universe_kind", "ALL_A_SHARE", "as_of_date", END.toString(),
                "dataset_version_id", DATASET, "filters_json", "{}", "checksum", UNIVERSE_CHECKSUM,
                "base_count", 3, "code_count", 3, "excluded_count", 0,
                "limitations_json", "[\"SURVIVORSHIP_BIAS_RISK\",\"UNIVERSE_FROZEN_AT_ASOF\"]",
                "status", "PUBLISHED", "created_by", "it");
        for (String code : CODES) {
            B3IntegrationSupport.insert("quant_universe_snapshot_item",
                    "universe_snapshot_id", UNIVERSE, "code", code);
        }
        B3IntegrationSupport.insert("quant_metric_version",
                "metric_code", "ROC20", "version", "v1", "metric_name", "ROC20", "direction", "HIGHER",
                "min_history_bars", 21, "definition_hash", METRIC_HASH, "status", "ACTIVE");
        B3IntegrationSupport.insert("quant_benchmark",
                "benchmark_code", "IDX-TEST300", "benchmark_name", "Test 300", "benchmark_type", "INDEX",
                "index_code", "000300", "method_version", "INDEX_CLOSE_V1", "status", "ACTIVE");
    }

    private static String panelInputChecksum() {
        return R2Checksums.factorPanelInput("ROC20", "v1", METRIC_HASH, DATASET, DATASET_CHECKSUM,
                UNIVERSE, UNIVERSE_CHECKSUM, PANEL_FROM, END, "spark-factor-v1");
    }

    private static void seedPanelValidationCorrelation() throws Exception {
        String panelInput = panelInputChecksum();
        B3IntegrationSupport.insert("quant_factor_panel",
                "panel_id", PANEL, "metric_code", "ROC20", "metric_version", "v1",
                "definition_hash", METRIC_HASH, "dataset_version_id", DATASET,
                "universe_snapshot_id", UNIVERSE, "date_from", PANEL_FROM.toString(), "date_to", END.toString(),
                "engine_version", "spark-factor-v1", "input_checksum", panelInput,
                "universe_size", 3, "trade_day_count", 5, "row_count", 15,
                "warnings_json", "[]", "limitations_json", "[]", "status", "REQUESTED", "created_by", "it");
        String validationInput = R2Checksums.factorValidationInput(VALIDATION_PANEL_ID(), panelInput,
                "ROC20", "v1", METRIC_HASH, PANEL_FROM, END, List.of(1, 2), 2, 2, 2,
                "NEXT_OPEN_TO_CLOSE_V1", "spark-validation-v1");
        B3IntegrationSupport.insert("quant_factor_validation",
                "validation_id", VALIDATION, "panel_id", PANEL, "metric_code", "ROC20",
                "metric_version", "v1", "definition_hash", METRIC_HASH, "dataset_version_id", DATASET,
                "universe_snapshot_id", UNIVERSE, "date_from", PANEL_FROM.toString(), "date_to", END.toString(),
                "horizons_json", "[1,2]", "quantile_count", 2, "min_obs", 2, "min_dates", 2,
                "forward_return_method", "NEXT_OPEN_TO_CLOSE_V1", "engine_version", "spark-validation-v1",
                "input_checksum", validationInput, "warnings_json", "[]", "limitations_json", "[]",
                "status", "REQUESTED", "created_by", "it");
        String corrInput = R2Checksums.factorCorrelationInput(PANEL, panelInput, PANEL, panelInput,
                PANEL_FROM, END, "SPEARMAN", 2, 2, "spark-validation-v1");
        B3IntegrationSupport.insert("quant_factor_correlation",
                "correlation_id", CORRELATION, "panel_a_id", PANEL, "panel_b_id", PANEL,
                "metric_a_code", "ROC20", "metric_a_version", "v1", "metric_a_definition_hash", METRIC_HASH,
                "metric_b_code", "ROC20", "metric_b_version", "v1", "metric_b_definition_hash", METRIC_HASH,
                "dataset_version_id", DATASET, "universe_snapshot_id", UNIVERSE,
                "date_from", PANEL_FROM.toString(), "date_to", END.toString(), "method", "SPEARMAN",
                "min_obs", 2, "min_dates", 2, "engine_version", "spark-validation-v1",
                "input_checksum", corrInput, "warnings_json", "[]", "limitations_json", "[]",
                "status", "REQUESTED", "created_by", "it");
    }

    private static String VALIDATION_PANEL_ID() { return PANEL; }

    private static void seedStrategyBacktest() throws Exception {
        B3IntegrationSupport.insert("quant_strategy_version",
                "strategy_version_id", STRATEGY, "strategy_name", "it", "rule_type", "SCORE",
                "top_n", 1, "weighting", "EQUAL_WEIGHT", "spec_json", SPEC,
                "definition_hash", STRATEGY_HASH, "status", "ACTIVE", "created_by", "it");
        String btInput = R2Checksums.backtestInput(STRATEGY, STRATEGY_HASH, DATASET, DATASET_CHECKSUM,
                UNIVERSE, UNIVERSE_CHECKSUM,
                List.of(new R2Checksums.PanelRef(PANEL, panelInputChecksum())),
                PANEL_FROM, END, "IDX-TEST300", "INDEX_CLOSE_V1",
                com.hakira.ledger.spark.r2.support.R2CanonicalJson.canonicalJson(BENCH_JSON),
                com.hakira.ledger.spark.r2.support.R2CanonicalJson.canonicalJson(INIT_JSON),
                new BigDecimal("0.100000"),
                com.hakira.ledger.spark.r2.support.R2CanonicalJson.canonicalJson(FEE_JSON),
                "NEXT_OPEN", "MARKET", "DAY", "spark-backtest-v1");
        B3IntegrationSupport.insert("quant_backtest_run",
                "backtest_id", BACKTEST, "strategy_version_id", STRATEGY,
                "strategy_definition_hash", STRATEGY_HASH, "strategy_spec_json", SPEC,
                "dataset_version_id", DATASET, "universe_snapshot_id", UNIVERSE,
                "factor_panel_ids_json", "[\"" + PANEL + "\"]", "start_date", PANEL_FROM.toString(),
                "end_date", END.toString(), "benchmark_code", "IDX-TEST300",
                "benchmark_method_version", "INDEX_CLOSE_V1", "benchmark_params_json", BENCH_JSON,
                "initial_portfolio_state_json", INIT_JSON, "initial_equity", new BigDecimal("1000000.00"),
                "participation_rate", new BigDecimal("0.100000"), "fee_model_json", FEE_JSON,
                "execution_policy", "NEXT_OPEN", "order_type", "MARKET", "tif", "DAY",
                "engine_version", "spark-backtest-v1", "input_checksum", btInput,
                "warnings_json", "[]", "limitations_json", "[]", "status", "REQUESTED", "created_by", "it");
    }

    @Test
    void panelLockBusyReturnsThreeThenSuccessIsIdempotent() throws Exception {
        try (R2Locks.Lock lock = R2Locks.Lock.tryAcquire(B3IntegrationSupport.settings(),
                R2Locks.panelLock(PANEL))) {
            assertNotNull(lock);
            assertEquals(3, ResearchFactorPanelJob.run(new String[]{"--panelId", PANEL, "--triggeredBy", "it"}));
            assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_pipeline_run_attempt"));
        }
        assertEquals(0, ResearchFactorPanelJob.run(new String[]{"--panelId", PANEL, "--triggeredBy", "it"}));
        Map<String, Object> row = B3IntegrationSupport.one("SELECT * FROM quant_factor_panel WHERE panel_id=?", PANEL);
        assertEquals("SUCCESS", row.get("status"));
        assertEquals(15L, ((Number) row.get("row_count")).longValue());
        assertEquals(15L, ((Number) row.get("ok_count")).longValue());
        assertEquals(0L, ((Number) row.get("missing_count")).longValue());
        assertEquals(0L, ((Number) row.get("invalid_count")).longValue());
        assertEquals(15L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_factor_panel_value WHERE panel_id=?", PANEL));
        assertEquals(5L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_factor_panel_value " +
                "WHERE panel_id=? AND value_status='OK'", PANEL) / 3);
        Map<String, Object> att = B3IntegrationSupport.one("SELECT a.* FROM quant_pipeline_run r " +
                "JOIN quant_pipeline_run_attempt a ON a.run_id=r.run_id WHERE r.run_id=? ORDER BY a.attempt DESC LIMIT 1",
                "QPR-" + PANEL);
        assertEquals("SUCCESS", att.get("status"));
        assertEquals("P3_R2_FP:" + PANEL, B3IntegrationSupport.str(
                "SELECT pipeline_definition_id FROM quant_pipeline_run WHERE run_id=?", "QPR-" + PANEL));
        // 已 SUCCESS 再跑：exit 0，不新增 attempt
        assertEquals(0, ResearchFactorPanelJob.run(new String[]{"--panelId", PANEL, "--triggeredBy", "it"}));
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_pipeline_run_attempt"));
    }

    @Test
    void validationJobOrphanRecoveryAndWritesDailyHorizon() throws Exception {
        assertEquals(0, ResearchFactorPanelJob.run(new String[]{"--panelId", PANEL}));
        // 人为留下 RUNNING 旧 attempt → 下次拿锁收口 ORPHANED_ATTEMPT
        B3IntegrationSupport.insert("quant_pipeline_run_attempt",
                "attempt_id", "QPA-" + VALIDATION + "-0001", "run_id", "QPR-" + VALIDATION, "attempt", 1,
                "status", "RUNNING", "started_at", "2026-12-27 08:00:00.000");
        B3IntegrationSupport.insert("quant_pipeline_run",
                "run_id", "QPR-" + VALIDATION, "pipeline_definition_id", "P3_R2_VAL:" + VALIDATION,
                "trade_date", END.toString(), "stage", "FACTOR_VALIDATION",
                "run_key", "P3_R2_VAL:" + VALIDATION + "|" + END + "|FACTOR_VALIDATION",
                "status", "RUNNING", "attempt", 1, "current_attempt_id", "QPA-" + VALIDATION + "-0001");
        assertEquals(0, ResearchFactorValidationJob.run(new String[]{"--validationId", VALIDATION}));
        assertEquals("FAILED", B3IntegrationSupport.str(
                "SELECT status FROM quant_pipeline_run_attempt WHERE attempt_id=?", "QPA-" + VALIDATION + "-0001"));
        assertEquals("ORPHANED_ATTEMPT", B3IntegrationSupport.str(
                "SELECT error_code FROM quant_pipeline_run_attempt WHERE attempt_id=?", "QPA-" + VALIDATION + "-0001"));
        Map<String, Object> v = B3IntegrationSupport.one("SELECT * FROM quant_factor_validation WHERE validation_id=?", VALIDATION);
        assertEquals("SUCCESS", v.get("status"));
        assertNotNull(v.get("result_hash"));
        assertEquals("ADEQUATE", v.get("sample_status"));
        assertEquals(2L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_factor_validation_horizon WHERE validation_id=?", VALIDATION));
        assertEquals(10L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_factor_validation_daily WHERE validation_id=?", VALIDATION));
        assertTrue(B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_factor_validation_daily " +
                "WHERE validation_id=? AND ic IS NOT NULL", VALIDATION) > 0);
        assertEquals("SUCCESS", B3IntegrationSupport.str("SELECT status FROM quant_pipeline_run_attempt " +
                "WHERE attempt_id=?", "QPA-" + VALIDATION + "-0002"));
    }

    @Test
    void correlationSelfIsOneAndBacktestProducesDeterministicResult() throws Exception {
        assertEquals(0, ResearchFactorPanelJob.run(new String[]{"--panelId", PANEL}));
        assertEquals(0, ResearchFactorCorrelationJob.run(new String[]{"--correlationId", CORRELATION}));
        Map<String, Object> c = B3IntegrationSupport.one("SELECT * FROM quant_factor_correlation WHERE correlation_id=?", CORRELATION);
        assertEquals("SUCCESS", c.get("status"));
        assertEquals(5, ((Number) c.get("n_dates")).intValue());
        assertEquals(0, new BigDecimal("1.0").compareTo((BigDecimal) c.get("mean_corr")));
        assertNotNull(c.get("result_hash"));

        assertEquals(0, ResearchBacktestJob.run(new String[]{"--backtestId", BACKTEST, "--triggeredBy", "it"}));
        Map<String, Object> bt = B3IntegrationSupport.one("SELECT * FROM quant_backtest_run WHERE backtest_id=?", BACKTEST);
        assertEquals("SUCCESS", bt.get("status"));
        assertNotNull(bt.get("result_hash"));
        assertNotNull(bt.get("metrics_json"));
        assertEquals(5L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_backtest_equity_daily WHERE backtest_id=?", BACKTEST));
        assertTrue(B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_backtest_trade WHERE backtest_id=?", BACKTEST) >= 1);
        assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_backtest_equity_daily " +
                "WHERE backtest_id=? AND equity <> cash + position_value", BACKTEST));
        String firstHash = String.valueOf(bt.get("result_hash"));
        // SUCCESS 再跑不新增 attempt / 不改结果
        assertEquals(0, ResearchBacktestJob.run(new String[]{"--backtestId", BACKTEST}));
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_pipeline_run_attempt " +
                "WHERE run_id=?", "QPR-" + BACKTEST));
        assertEquals(firstHash, B3IntegrationSupport.str(
                "SELECT result_hash FROM quant_backtest_run WHERE backtest_id=?", BACKTEST));
        String lim = String.valueOf(bt.get("limitations_json"));
        assertTrue(lim.contains("BACKTEST_FEES_SIMPLIFIED_V1"), lim);
        String warn = String.valueOf(bt.get("warnings_json"));
        assertTrue(warn.contains("SHORT_BACKTEST_WINDOW"), warn);
    }

    @Test
    void unknownIdsReturnTwo() throws Exception {
        assertEquals(2, ResearchFactorPanelJob.run(new String[]{"--panelId", "FP-NOPE"}));
        assertEquals(2, ResearchFactorValidationJob.run(new String[]{"--validationId", "VL-NOPE"}));
        assertEquals(2, ResearchFactorCorrelationJob.run(new String[]{"--correlationId", "FC-NOPE"}));
        assertEquals(2, ResearchBacktestJob.run(new String[]{"--backtestId", "BT-NOPE"}));
    }

    @Test
    void backtestJobUsesBothVersionsWhenSameMetricCodeHasTwoVersions() throws Exception {
        assertEquals(0, ResearchFactorPanelJob.run(new String[]{"--panelId", PANEL}));
        String metricHash2 = "c".repeat(64);
        String strategyHash2 = "e".repeat(64);
        String panel2 = "FP-20261225-00000002";
        String strategy2 = "SV-20261225-00000002";
        String backtest2 = "BT-20261225-00000002";
        B3IntegrationSupport.insert("quant_metric_version",
                "metric_code", "ROC20", "version", "v2", "metric_name", "ROC20", "direction", "HIGHER",
                "min_history_bars", 21, "definition_hash", metricHash2, "status", "ACTIVE");
        String panel2Input = R2Checksums.factorPanelInput("ROC20", "v2", metricHash2, DATASET, DATASET_CHECKSUM,
                UNIVERSE, UNIVERSE_CHECKSUM, PANEL_FROM, END, "spark-factor-v1");
        B3IntegrationSupport.insert("quant_factor_panel",
                "panel_id", panel2, "metric_code", "ROC20", "metric_version", "v2",
                "definition_hash", metricHash2, "dataset_version_id", DATASET,
                "universe_snapshot_id", UNIVERSE, "date_from", PANEL_FROM.toString(), "date_to", END.toString(),
                "engine_version", "spark-factor-v1", "input_checksum", panel2Input,
                "universe_size", 3, "trade_day_count", 5, "row_count", 15, "ok_count", 15,
                "warnings_json", "[]", "limitations_json", "[]", "status", "SUCCESS", "created_by", "it");
        // v2 面板值手工种子：600000=2, 600001=1, 600002=3（每日相同），与 v1 排名不同
        for (LocalDate d : ALL_DAYS.subList(20, 25)) {
            B3IntegrationSupport.update("INSERT INTO quant_factor_panel_value(panel_id,trade_date,code,value," +
                    "value_status) VALUES(?,?,?,?,?)", panel2, d.toString(), "600000",
                    new BigDecimal("2.000000"), "OK");
            B3IntegrationSupport.update("INSERT INTO quant_factor_panel_value(panel_id,trade_date,code,value," +
                    "value_status) VALUES(?,?,?,?,?)", panel2, d.toString(), "600001",
                    new BigDecimal("1.000000"), "OK");
            B3IntegrationSupport.update("INSERT INTO quant_factor_panel_value(panel_id,trade_date,code,value," +
                    "value_status) VALUES(?,?,?,?,?)", panel2, d.toString(), "600002",
                    new BigDecimal("3.000000"), "OK");
        }
        String spec2 = "{\"schemaVersion\":\"strategy-spec-v1\",\"strategyName\":\"it-mv\"," +
                "\"description\":null,\"ruleType\":\"SCORE\",\"logicOp\":null,\"topN\":1," +
                "\"weighting\":\"EQUAL_WEIGHT\",\"executionPolicy\":\"NEXT_OPEN\"," +
                "\"items\":[{\"metricCode\":\"ROC20\",\"metricVersion\":\"v1\"," +
                "\"direction\":\"HIGHER\",\"weight\":\"3.0\"}," +
                "{\"metricCode\":\"ROC20\",\"metricVersion\":\"v2\"," +
                "\"direction\":\"HIGHER\",\"weight\":\"1.0\"}]," +
                "\"rebalance\":{\"frequency\":\"DAILY\",\"n\":null}," +
                "\"exitPolicy\":{\"stopLossPct\":null,\"takeProfitPct\":null,\"maxHoldDays\":null}}";
        B3IntegrationSupport.insert("quant_strategy_version",
                "strategy_version_id", strategy2, "strategy_name", "it-mv", "rule_type", "SCORE",
                "top_n", 1, "weighting", "EQUAL_WEIGHT", "spec_json", spec2,
                "definition_hash", strategyHash2, "status", "ACTIVE", "created_by", "it");
        String bt2Input = R2Checksums.backtestInput(strategy2, strategyHash2, DATASET, DATASET_CHECKSUM,
                UNIVERSE, UNIVERSE_CHECKSUM,
                List.of(new R2Checksums.PanelRef(PANEL, panelInputChecksum()),
                        new R2Checksums.PanelRef(panel2, panel2Input)),
                PANEL_FROM, END, "IDX-TEST300", "INDEX_CLOSE_V1",
                com.hakira.ledger.spark.r2.support.R2CanonicalJson.canonicalJson(BENCH_JSON),
                com.hakira.ledger.spark.r2.support.R2CanonicalJson.canonicalJson(INIT_JSON),
                new BigDecimal("0.100000"),
                com.hakira.ledger.spark.r2.support.R2CanonicalJson.canonicalJson(FEE_JSON),
                "NEXT_OPEN", "MARKET", "DAY", "spark-backtest-v1");
        B3IntegrationSupport.insert("quant_backtest_run",
                "backtest_id", backtest2, "strategy_version_id", strategy2,
                "strategy_definition_hash", strategyHash2, "strategy_spec_json", spec2,
                "dataset_version_id", DATASET, "universe_snapshot_id", UNIVERSE,
                "factor_panel_ids_json", "[\"" + PANEL + "\",\"" + panel2 + "\"]",
                "start_date", PANEL_FROM.toString(), "end_date", END.toString(),
                "benchmark_code", "IDX-TEST300", "benchmark_method_version", "INDEX_CLOSE_V1",
                "benchmark_params_json", BENCH_JSON, "initial_portfolio_state_json", INIT_JSON,
                "initial_equity", new BigDecimal("1000000.00"), "participation_rate", new BigDecimal("0.100000"),
                "fee_model_json", FEE_JSON, "execution_policy", "NEXT_OPEN", "order_type", "MARKET",
                "tif", "DAY", "engine_version", "spark-backtest-v1", "input_checksum", bt2Input,
                "warnings_json", "[]", "limitations_json", "[]", "status", "REQUESTED", "created_by", "it");
        assertEquals(0, ResearchBacktestJob.run(new String[]{"--backtestId", backtest2}));
        Map<String, Object> row = B3IntegrationSupport.one(
                "SELECT status, result_hash FROM quant_backtest_run WHERE backtest_id=?", backtest2);
        assertEquals("SUCCESS", row.get("status"));
        assertEquals("e1e882313f2e7297b8b6e92a01fab97e177c802be3d7a0f1348f160a8bf0d5ea",
                row.get("result_hash"));
        // 期望：v1 p(600000)=p(600001)=0.6667, p(600002)=0.1667；v2 p=0.5/0.1667/0.8333；w1=3,w2=1 -> 600000 62.50 最高。
        // 若同 metricCode 被 v2 覆盖（旧 bug），则两个 item 都看 v2 -> 600002 最高。
        String firstBuyCode = B3IntegrationSupport.str("SELECT code FROM quant_backtest_trade WHERE backtest_id=? " +
                "AND signal_date=? AND side='BUY' ORDER BY trade_seq LIMIT 1", backtest2, PANEL_FROM.toString());
        assertEquals("600000", firstBuyCode);
    }
}