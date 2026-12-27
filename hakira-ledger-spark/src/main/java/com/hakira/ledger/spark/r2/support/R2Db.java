package com.hakira.ledger.spark.r2.support;

import com.hakira.ledger.spark.b3.B3Db;
import com.hakira.ledger.spark.b3.B3Json;
import com.hakira.ledger.spark.b3.B3Time;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** R2 JDBC/JSON 小工具：连接设 +08:00，行转 LinkedHashMap，类型安全取值。 */
public final class R2Db {
    private R2Db() {}

    public static Connection connect(B3Db.Settings settings) throws SQLException {
        Connection c = settings.connect();
        try {
            try (Statement st = c.createStatement()) { st.execute("SET time_zone='+08:00'"); }
            return c;
        } catch (SQLException e) {
            try { c.close(); } catch (SQLException ignored) {}
            throw e;
        }
    }

    public static void setArg(PreparedStatement ps, int i, Object v) throws SQLException {
        if (v instanceof LocalDate d) ps.setString(i, d.toString());
        else if (v instanceof LocalDateTime dt) ps.setString(i, B3Time.db(dt));
        else ps.setObject(i, v);
    }

    public static List<Map<String, Object>> query(Connection c, String sql, Object... args) throws SQLException {
        List<Map<String, Object>> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) setArg(ps, i + 1, args[i]);
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                int n = md.getColumnCount();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= n; i++) row.put(md.getColumnLabel(i), rs.getObject(i));
                    out.add(row);
                }
            }
        }
        return out;
    }

    public static Map<String, Object> one(Connection c, String sql, Object... args) throws SQLException {
        List<Map<String, Object>> rows = query(c, sql, args);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public static int update(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) setArg(ps, i + 1, args[i]);
            return ps.executeUpdate();
        }
    }

    public static String str(Map<String, Object> row, String key) {
        if (row == null) return null;
        Object v = row.get(key);
        return v == null ? null : String.valueOf(v);
    }

    public static int intVal(Map<String, Object> row, String key, int def) {
        if (row == null) return def;
        Object v = row.get(key);
        return v instanceof Number n ? n.intValue() : def;
    }

    public static Integer intObj(Map<String, Object> row, String key) {
        if (row == null) return null;
        Object v = row.get(key);
        return v instanceof Number n ? n.intValue() : null;
    }

    public static long longVal(Map<String, Object> row, String key, long def) {
        if (row == null) return def;
        Object v = row.get(key);
        return v instanceof Number n ? n.longValue() : def;
    }

    public static BigDecimal dec(Map<String, Object> row, String key) {
        if (row == null) return null;
        Object v = row.get(key);
        if (v == null) return null;
        if (v instanceof BigDecimal bd) return bd;
        return new BigDecimal(String.valueOf(v));
    }

    public static LocalDate date(Map<String, Object> row, String key) {
        if (row == null) return null;
        Object v = row.get(key);
        if (v == null) return null;
        if (v instanceof Date d) return d.toLocalDate();
        if (v instanceof LocalDate d) return d;
        if (v instanceof Timestamp t) return t.toLocalDateTime().toLocalDate();
        String s = String.valueOf(v);
        return s.length() < 10 ? null : LocalDate.parse(s.substring(0, 10));
    }

    public static LocalDateTime dateTime(Map<String, Object> row, String key) {
        if (row == null) return null;
        Object v = row.get(key);
        if (v == null) return null;
        if (v instanceof Timestamp t) return t.toLocalDateTime();
        if (v instanceof LocalDateTime dt) return dt;
        return B3Time.parseAsOf(String.valueOf(v));
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> map(String json) {
        if (json == null || json.isBlank()) return new LinkedHashMap<>();
        Object v = B3Json.readTree(json).isObject() ? B3Json.readMap(json) : new LinkedHashMap<>();
        return (Map<String, Object>) (Map<?, ?>) v;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> list(String json) {
        if (json == null || json.isBlank()) return new ArrayList<>();
        try {
            com.fasterxml.jackson.databind.JsonNode n = B3Json.readTree(json);
            if (!n.isArray()) return new ArrayList<>();
            return new com.fasterxml.jackson.databind.ObjectMapper().convertValue(n, List.class);
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public static String placeholders(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) { if (i > 0) sb.append(','); sb.append('?'); }
        return sb.toString();
    }
}
