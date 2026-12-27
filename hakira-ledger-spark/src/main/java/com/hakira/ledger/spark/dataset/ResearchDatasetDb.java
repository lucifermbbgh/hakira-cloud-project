package com.hakira.ledger.spark.dataset;

import com.hakira.ledger.spark.b3.B3Db;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/** Research dataset 连接统一设置会话时区 +08:00（详设 §4.3 步骤 1）。 */
public final class ResearchDatasetDb {
    private ResearchDatasetDb() {}

    public static Connection connect(B3Db.Settings settings) throws SQLException {
        Connection c = settings.connect();
        try {
            try (Statement st = c.createStatement()) {
                st.execute("SET time_zone='+08:00'");
            }
            return c;
        } catch (SQLException e) {
            try { c.close(); } catch (SQLException ignored) {}
            throw e;
        }
    }
}
