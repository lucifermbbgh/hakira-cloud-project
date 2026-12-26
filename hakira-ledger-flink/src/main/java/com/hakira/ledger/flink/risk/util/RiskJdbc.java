package com.hakira.ledger.flink.risk.util;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/**
 * B1 JDBC 连接入口：在 Flink 同一 TaskManager 中先跑过 B0 作业时，DriverManager 的静态 ServiceLoader
 * 初始化发生在 B0 的 user classloader 下；B1 的 user classloader 再直接 getConnection 会
 * "No suitable driver found"。显式 Class.forName 当前 classloader 的 MySQL Driver 会把它注册到
 * DriverManager，从而 B0/B1 并行/同 TM 运行都稳定。
 */
public final class RiskJdbc {
    private static final String MYSQL_DRIVER = "com.mysql.cj.jdbc.Driver";

    private RiskJdbc() {}

    public static Connection connect(String url, String user, String password) throws SQLException {
        try {
            Class.forName(MYSQL_DRIVER);
        } catch (ClassNotFoundException e) {
            throw new SQLException("MySQL JDBC driver class not found: " + MYSQL_DRIVER, e);
        }
        return DriverManager.getConnection(url, user, password);
    }
}
