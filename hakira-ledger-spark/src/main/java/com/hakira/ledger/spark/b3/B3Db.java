package com.hakira.ledger.spark.b3;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/** B3 DB 连接设置；与 B0/B1 共用 HAKIRA_DB_* 环境变量。 */
public final class B3Db {
    private B3Db() {}

    public record Settings(String url, String user, String password) {
        public Connection connect() throws SQLException {
            return DriverManager.getConnection(url, user, password);
        }
    }

    public static Settings fromEnv() {
        // 生产走 HAKIRA_DB_* 环境变量；隔离集成测试可用同名系统属性覆盖（属性优先，仅测试使用）。
        String url = value("HAKIRA_DB_URL", "hakira.db.url", null);
        if (url == null || url.isBlank()) throw new IllegalStateException("HAKIRA_DB_URL is required");
        String user = value("HAKIRA_DB_USER", "hakira.db.user", "root");
        String pass = value("HAKIRA_DB_PASSWORD", "hakira.db.password", "root");
        return new Settings(url, user, pass);
    }

    private static String value(String envKey, String propKey, String def) {
        String p = System.getProperty(propKey);
        if (p != null && !p.isBlank()) return p;
        String v = System.getenv(envKey);
        return (v == null || v.isBlank()) ? def : v;
    }

    public static String envOr(String key, String def) {
        String v = System.getenv(key);
        return (v == null || v.isBlank()) ? def : v;
    }
}
