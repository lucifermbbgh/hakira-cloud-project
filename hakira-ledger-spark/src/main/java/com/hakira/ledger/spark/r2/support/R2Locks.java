package com.hakira.ledger.spark.r2.support;

import com.hakira.ledger.spark.b3.B3Db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** R2 对象命名锁（独立连接，GET_LOCK(...,0) 全程持有，释放前用 IS_USED_LOCK 校验持有者）。 */
public final class R2Locks {
    private R2Locks() {}

    public static String panelLock(String panelId) { return "hakira:r2:fp:" + panelId; }
    public static String validationLock(String validationId) { return "hakira:r2:vl:" + validationId; }
    public static String correlationLock(String correlationId) { return "hakira:r2:fc:" + correlationId; }
    public static String backtestLock(String backtestId) { return "hakira:r2:bt:" + backtestId; }

    public static final class Lock implements AutoCloseable {
        private final Connection connection;
        private final String name;
        private boolean held;

        private Lock(Connection connection, String name) {
            this.connection = connection;
            this.name = name;
        }

        /** 拿不到锁返回 null（调用方 exit 3，不建 attempt）。 */
        public static Lock tryAcquire(B3Db.Settings settings, String name) throws SQLException {
            Lock l = new Lock(R2Db.connect(settings), name);
            l.connection.setAutoCommit(true);
            try {
                if (l.acquire()) return l;
            } catch (SQLException e) {
                try { l.connection.close(); } catch (SQLException ignored) {}
                throw e;
            }
            try { l.connection.close(); } catch (SQLException ignored) {}
            return null;
        }

        private boolean acquire() throws SQLException {
            try (PreparedStatement ps = connection.prepareStatement("SELECT GET_LOCK(?, 0)")) {
                ps.setString(1, name);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return false;
                    int v = rs.getInt(1);
                    held = !rs.wasNull() && v == 1;
                    return held;
                }
            }
        }

        public boolean verifyOwner() throws SQLException {
            if (!held) return false;
            try (PreparedStatement ps = connection.prepareStatement("SELECT IS_USED_LOCK(?) = CONNECTION_ID()")) {
                ps.setString(1, name);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return false;
                    int v = rs.getInt(1);
                    return !rs.wasNull() && v == 1;
                }
            }
        }

        public String name() { return name; }
        public boolean isHeld() { return held; }

        @Override
        public void close() {
            if (held) {
                held = false;
                try (PreparedStatement ps = connection.prepareStatement("SELECT RELEASE_LOCK(?)")) {
                    ps.setString(1, name);
                    ps.executeQuery().close();
                } catch (Exception e) {
                    System.err.println("WARN R2 release lock failed: " + e.getMessage());
                }
            }
            try { connection.close(); } catch (Exception e) {
                System.err.println("WARN R2 close lock conn failed: " + e.getMessage());
            }
        }
    }
}
