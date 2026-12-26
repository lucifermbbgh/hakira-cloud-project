package com.hakira.ledger.spark.b3;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;

/** 同 T B3 作业串行锁：独立 JDBC 连接持有 MySQL GET_LOCK；连接断/进程亡自动释放。 */
public final class B3Lock implements AutoCloseable {
    private final Connection connection;
    private final String name;
    private boolean held;

    public B3Lock(B3Db.Settings settings, String name) throws SQLException {
        this.name = name;
        this.connection = settings.connect();
        this.connection.setAutoCommit(true);
    }

    public static String nameFor(LocalDate tradeDate) {
        return "hakira:b3:daily:" + tradeDate;
    }

    public boolean acquire() throws SQLException {
        if (held) return true;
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
                System.err.println("WARN B3 release lock failed: " + e.getMessage());
            }
        }
        try { connection.close(); } catch (Exception e) { System.err.println("WARN B3 close lock conn failed: " + e.getMessage()); }
    }
}
