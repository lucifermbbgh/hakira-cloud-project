package com.hakira.ledger.task.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 业务库 JdbcTemplate（ledger MySQL）。
 * 不暴露 DataSource Bean，避免和 Spring Batch 的 H2 元数据库冲突。
 */
@Configuration
public class BusinessDataSourceConfig {

    @Bean(name = "businessJdbcTemplate")
    public JdbcTemplate businessJdbcTemplate(
            @Value("${hakira.business.datasource.url}") String url,
            @Value("${hakira.business.datasource.username}") String username,
            @Value("${hakira.business.datasource.password}") String password) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url, username, password);
        dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
        return new JdbcTemplate(dataSource);
    }
}
