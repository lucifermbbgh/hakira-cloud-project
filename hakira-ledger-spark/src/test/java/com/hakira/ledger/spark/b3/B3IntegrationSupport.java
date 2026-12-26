package com.hakira.ledger.spark.b3;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** PHASE3-05 B3 集成测试夹具：复制 dev 表结构到随机隔离 schema，不读也不写 dev 数据。 */
public final class B3IntegrationSupport {
    public static final String T = "2026-12-25";
    public static final String AS_OF = "2026-12-25 18:00:00.000";
    public static final String AS_OF_ISO = "2026-12-25T18:00:00.000+08:00";
    private static final String[] SOURCE_TABLES = {
            "market_calendar", "trade_fill", "trade_voucher_link", "journal_entry", "trade_account",
            "trade_position", "journal_entry_line", "journal_entry_line_aux",
            "quant_pipeline_run", "quant_pipeline_run_attempt", "data_snapshot", "data_lineage",
            "data_quality_result", "alert_rule", "stream_job_run", "realtime_alert",
            "alert_occurrence", "stream_event_record", "alert_eval_skip", "market_quote_snapshot",
            "market_data_source_state", "market_watch_item"
    };
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9_]+");
    private static String schema;
    private static String host;
    private static String port;
    private static String user;
    private static String password;
    private static String sourceDb;
    private static B3Db.Settings settings;

    private B3IntegrationSupport() {}

    /** 每个测试类使用固定后缀；开始前 drop 同名旧 schema，保证可重入。 */
    public static synchronized void init(String suffix) throws Exception {
        host = System.getProperty("hakira.test.mysql.host", "127.0.0.1");
        port = System.getProperty("hakira.test.mysql.port", "3307");
        user = System.getProperty("hakira.test.mysql.user", "root");
        password = System.getProperty("hakira.test.mysql.password", "root");
        sourceDb = System.getProperty("hakira.test.sourceDb", "hakira_ledger_dev");
        if (!SAFE.matcher(suffix).matches()) throw new IllegalArgumentException("suffix");
        schema = "b3_it_" + suffix;
        try (Connection c = DriverManager.getConnection(serverUrl(), user, password); Statement st = c.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + schema + "`");
            st.execute("CREATE DATABASE `" + schema + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }
        String u = "jdbc:mysql://" + host + ":" + port + "/" + schema
                + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai"
                + "&useUnicode=true&characterEncoding=utf8&rewriteBatchedStatements=true";
        System.setProperty("hakira.db.url", u);
        System.setProperty("hakira.db.user", user);
        System.setProperty("hakira.db.password", password);
        // SparkSession.builder().getOrCreate() inside jobs has no master under surefire; give local[1] for tests.
        System.setProperty("spark.master", System.getProperty("hakira.test.spark.master", "local[1]"));
        System.setProperty("spark.ui.enabled", "false");
        System.setProperty("spark.sql.session.timeZone", "Asia/Shanghai");
        System.setProperty("spark.sql.shuffle.partitions", "1");
        System.setProperty("spark.driver.host", "127.0.0.1");
        try {
            System.setProperty("spark.sql.warehouse.dir", Files.createTempDirectory("b3_spark_wh_").toString());
        } catch (Exception ignored) {}
        settings = new B3Db.Settings(u, user, password);
        try (Connection c = connect(); Statement st = c.createStatement()) {
            for (String t : SOURCE_TABLES) {
                st.execute("CREATE TABLE `" + schema + "`.`" + t + "` LIKE `" + sourceDb + "`.`" + t + "`");
            }
            for (String stmt : phase43Statements()) st.execute(stmt);
        } catch (SQLException e) {
            throw new IllegalStateException("B3 IT requires local MySQL on " + host + ":" + port
                    + " and sourceDB `" + sourceDb + "` with B0/B1/B2 tables: " + e.getMessage(), e);
        }
    }

    public static synchronized void drop() {
        if (schema == null || !schema.startsWith("b3_it_")) return;
        try (Connection c = DriverManager.getConnection(serverUrl(), user, password); Statement st = c.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + schema + "`");
        } catch (SQLException ignored) {}
    }

    public static B3Db.Settings settings() { return settings; }
    public static String schema() { return schema; }

    public static Connection connect() throws SQLException { return settings.connect(); }

    public static Connection serverConnection() throws SQLException {
        return DriverManager.getConnection(serverUrl(), user, password);
    }

    private static String serverUrl() {
        return "jdbc:mysql://" + host + ":" + port
                + "/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai"
                + "&useUnicode=true&characterEncoding=utf8";
    }

    /** 简单探活，供 @BeforeAll assumeTrue 用；不可用时测试自动 skipped 而不破坏普通构建。 */
    public static boolean available() {
        String h = System.getProperty("hakira.test.mysql.host", "127.0.0.1");
        String p = System.getProperty("hakira.test.mysql.port", "3307");
        String u = System.getProperty("hakira.test.mysql.user", "root");
        String pw = System.getProperty("hakira.test.mysql.password", "root");
        try (Connection c = DriverManager.getConnection(
                "jdbc:mysql://" + h + ":" + p + "/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai", u, pw)) {
            return c.isValid(2);
        } catch (Exception e) { return false; }
    }

    private static List<String> phase43Statements() throws Exception {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        Path ddl = null;
        while (root != null) {
            Path p = root.resolve("file/phase43_daily_audit_quality_reconcile.sql");
            if (Files.exists(p)) { ddl = p; break; }
            root = root.getParent();
        }
        if (ddl == null) throw new IllegalStateException("phase43 DDL not found from user.dir");
        StringBuilder clean = new StringBuilder();
        for (String line : Files.readAllLines(ddl, StandardCharsets.UTF_8)) {
            if (!line.trim().startsWith("--")) clean.append(line).append('\n');
        }
        List<String> out = new ArrayList<>();
        for (String stmt : clean.toString().split(";")) {
            String s = stmt.trim();
            if (s.isEmpty() || s.toUpperCase().startsWith("USE ")) continue;
            out.add(s);
        }
        return out;
    }

    /** 清空所有表（保留结构）。 */
    public static void reset() throws SQLException {
        try (Connection c = connect(); Statement st = c.createStatement()) {
            st.execute("SET FOREIGN_KEY_CHECKS=0");
            List<String> tables = new ArrayList<>();
            try (ResultSet rs = st.executeQuery("SELECT table_name FROM information_schema.tables WHERE table_schema='" + schema + "'")) {
                while (rs.next()) tables.add(rs.getString(1));
            }
            for (String t : tables) st.execute("TRUNCATE TABLE `" + t + "`");
            st.execute("SET FOREIGN_KEY_CHECKS=1");
        }
    }

    public static int update(String sql, Object... args) throws SQLException {
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            return ps.executeUpdate();
        }
    }

    public static void insert(String table, Object... colsAndValues) throws SQLException {
        if (!SAFE.matcher(table).matches() || colsAndValues.length % 2 != 0) throw new IllegalArgumentException("insert args");
        StringBuilder cols = new StringBuilder(), marks = new StringBuilder();
        Object[] args = new Object[colsAndValues.length / 2];
        for (int i = 0; i < colsAndValues.length; i += 2) {
            if (i > 0) { cols.append(','); marks.append(','); }
            cols.append(colsAndValues[i]); marks.append('?'); args[i / 2] = colsAndValues[i + 1];
        }
        update("INSERT INTO " + table + "(" + cols + ") VALUES(" + marks + ")", args);
    }

    public static List<Map<String, Object>> query(String sql, Object... args) throws SQLException {
        List<Map<String, Object>> out = new ArrayList<>();
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    for (int i = 1; i <= md.getColumnCount(); i++) m.put(md.getColumnLabel(i), rs.getObject(i));
                    out.add(m);
                }
            }
        }
        return out;
    }

    public static Map<String, Object> one(String sql, Object... args) throws SQLException {
        List<Map<String, Object>> rows = query(sql, args);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public static long longVal(String sql, Object... args) throws SQLException {
        Map<String, Object> m = one(sql, args);
        if (m == null || m.isEmpty()) return 0L;
        Object v = m.values().iterator().next();
        return v == null ? 0L : ((Number) v).longValue();
    }

    public static String str(String sql, Object... args) throws SQLException {
        Map<String, Object> m = one(sql, args);
        if (m == null || m.isEmpty()) return null;
        Object v = m.values().iterator().next();
        return v == null ? null : String.valueOf(v);
    }

    public static void seedCalendar(String tradeDate, boolean open) throws SQLException {
        insert("market_calendar", "trade_date", tradeDate, "is_open", open ? 1 : 0);
    }

    public static void seedAlertRules() throws SQLException {
        insertAlertRule("BIG_AMOUNT", "TRADE_FILL");
        insertAlertRule("FILL_WITHOUT_VOUCHER", "TRADE_FILL");
        insertAlertRule("NEGATIVE_CASH", "TRADE_ACCOUNT");
    }

    private static void insertAlertRule(String code, String subjectType) throws SQLException {
        insert("alert_rule", "rule_code", code, "rule_version", "1.0", "rule_name", code,
                "family", "RECONCILE", "severity", "MEDIUM", "trigger_type", "EVENT",
                "subject_type", subjectType, "params_json", code.equals("FILL_WITHOUT_VOUCHER")
                        ? "{\"graceMs\":120000}" : "{}",
                "dedupe_window_minutes", 5, "reopen_policy", "NONE", "due_minutes", 60,
                "enabled", 1, "effective_from", "2026-12-01 00:00:00.000");
    }
}
