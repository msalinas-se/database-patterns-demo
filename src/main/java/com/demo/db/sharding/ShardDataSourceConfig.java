package com.demo.db.sharding;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

/**
 * Shard DataSource beans — two separate connection pools pointing to different schemas.
 *
 * <p>In production: {@code shard0Url} and {@code shard1Url} point to separate
 * RDS PostgreSQL instances. In this demo they point to the same instance
 * with different schemas ({@code public} and {@code shard1}) to avoid running
 * multiple DB containers.
 */
@Configuration
public class ShardDataSourceConfig {

    @Value("${app.datasource.shard0.jdbc-url:${app.datasource.primary.jdbc-url}}")
    private String shard0Url;

    @Value("${app.datasource.shard1.jdbc-url:${app.datasource.primary.jdbc-url}?currentSchema=shard1}")
    private String shard1Url;

    @Value("${app.datasource.primary.username:demo}")
    private String username;

    @Value("${app.datasource.primary.password:demo}")
    private String password;

    @Bean("shard0DataSource")
    public DataSource shard0DataSource() {
        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl(shard0Url);
        ds.setUsername(username);
        ds.setPassword(password);
        ds.setPoolName("shard0-pool");
        ds.setMaximumPoolSize(5);
        return ds;
    }

    @Bean("shard1DataSource")
    public DataSource shard1DataSource() {
        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl(shard1Url);
        ds.setUsername(username);
        ds.setPassword(password);
        ds.setPoolName("shard1-pool");
        ds.setMaximumPoolSize(5);
        return ds;
    }
}
