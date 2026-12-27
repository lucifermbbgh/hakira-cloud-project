package com.hakira.ledger.quant.automation.support;

import com.hakira.ledger.quant.research.support.ResearchSupport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

/** MySQL GET_LOCK 命名锁，独立非池化连接（不参与 Spring 事务）。 */
@Component
public class A3Lock {
    private final String url;
    private final String username;
    private final String password;

    public A3Lock(@Value("${spring.datasource.url}") String url,
                  @Value("${spring.datasource.username}") String username,
                  @Value("${spring.datasource.password}") String password) {
        this.url = url; this.username = username; this.password = password;
    }

    public static String lockName(String pipelineDefinitionId, java.time.LocalDate tradeDate) {
        String hash = ResearchSupport.sha256Hex(pipelineDefinitionId + "|" + tradeDate);
        return "hakira:a3:" + hash.substring(0, 16);
    }

    public Acquired acquire(String pipelineDefinitionId, java.time.LocalDate tradeDate) {
        String name = lockName(pipelineDefinitionId, tradeDate);
        try {
            Connection c = DriverManager.getConnection(url, username, password);
            try (PreparedStatement ps = c.prepareStatement("SELECT GET_LOCK(?, 0)")) {
                ps.setString(1, name);
                try (ResultSet rs = ps.executeQuery()) {
                    boolean ok = rs.next() && rs.getInt(1) == 1;
                    if (!ok) { c.close(); throw ResearchSupport.bad("DAILY_RUN_LOCK_BUSY", "锁被占用: " + name); }
                }
            }
            return new Acquired(name, c);
        } catch (RuntimeException e) { throw e; }
        catch (Exception e) { throw ResearchSupport.bad("A3_LOCK_FAILED", e.getMessage()); }
    }

    public class Acquired implements AutoCloseable {
        public final String name;
        private final Connection connection;
        private boolean released;
        private Acquired(String name, Connection c) { this.name = name; this.connection = c; }
        public boolean stillHeld() {
            try (PreparedStatement ps = connection.prepareStatement("SELECT IS_USED_LOCK(?) = CONNECTION_ID()")) {
                ps.setString(1, name);
                try (ResultSet rs = ps.executeQuery()) { return rs.next() && rs.getInt(1) == 1; }
            } catch (Exception e) { return false; }
        }
        @Override public void close() {
            if (released) return; released = true;
            try (PreparedStatement ps = connection.prepareStatement("SELECT RELEASE_LOCK(?)")) {
                ps.setString(1, name); ps.executeQuery();
            } catch (Exception ignored) { }
            try { connection.close(); } catch (Exception ignored) { }
        }
    }
}
