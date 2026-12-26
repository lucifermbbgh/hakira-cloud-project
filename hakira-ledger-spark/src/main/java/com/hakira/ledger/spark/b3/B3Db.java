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
        String url = System.getenv("HAKIRA_DB_URL");
        if (url == null || url.isBlank()) throw new IllegalStateException("HAKIRA_DB_URL is required");
        String user = envOr("HAKIRA_DB_USER", "root");
        String pass = envOr("HAKIRA_DB_PASSWORD", "root");
        return new Settings(url, user, pass);
    }

    public static String envOr(String key, String def) {
        String v = System.getenv(key);
        return (v == null || v.isBlank()) ? def : v;
    }
}
