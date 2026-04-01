package com.demo.db.config;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.flyway.FlywayDataSource;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import javax.sql.DataSource;
import java.util.Map;

/**
 * DataSource configuration for Read Replica routing.
 *
 * <p><b>Pattern: Read/Write Splitting</b>
 * All writes (INSERT/UPDATE/DELETE) go to the primary database.
 * All reads ({@code @Transactional(readOnly=true)}) go to the read replica.
 *
 * <p><b>How it works:</b>
 * <ol>
 *   <li>{@link RoutingDataSource} extends {@link org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource}</li>
 *   <li>It overrides {@code determineCurrentLookupKey()} — returns {@code "replica"}
 *       if the current transaction is read-only, {@code "primary"} otherwise</li>
 *   <li>Spring's {@link org.springframework.transaction.annotation.Transactional} sets
 *       the read-only flag before acquiring a connection</li>
 *   <li>{@code AbstractRoutingDataSource} selects the correct underlying HikariCP pool</li>
 * </ol>
 *
 * <p><b>Connection pool strategy:</b>
 * <ul>
 *   <li>Primary pool: smaller (writes are rare, connections are expensive)</li>
 *   <li>Replica pool: larger (reads are frequent, can scale horizontally)</li>
 * </ul>
 *
 * <p><b>Flyway always runs on primary</b> — the {@code @FlywayDataSource} annotation
 * ensures migrations never run against a replica (which is read-only).
 *
 * <p>In the demo Docker Compose, primary and replica are the same PostgreSQL instance
 * (there's no actual replication). In production: primary = RDS writer endpoint,
 * replica = RDS reader endpoint.
 */
@Configuration
public class DataSourceConfig {

    @Bean("primaryDataSource")
    @ConfigurationProperties("app.datasource.primary")
    public HikariDataSource primaryDataSource() {
        return DataSourceBuilder.create().type(HikariDataSource.class).build();
    }

    @Bean("replicaDataSource")
    @ConfigurationProperties("app.datasource.replica")
    public HikariDataSource replicaDataSource() {
        return DataSourceBuilder.create().type(HikariDataSource.class).build();
    }

    /**
     * Primary {@link DataSource} bean — the routing datasource.
     * Spring JPA, Flyway, and all repositories use this bean.
     */
    @Bean
    @Primary
    public DataSource routingDataSource(
            @Qualifier("primaryDataSource") DataSource primary,
            @Qualifier("replicaDataSource") DataSource replica) {

        RoutingDataSource routing = new RoutingDataSource();
        routing.setTargetDataSources(Map.of(
            "primary", primary,
            "replica", replica
        ));
        routing.setDefaultTargetDataSource(primary);
        return routing;
    }

    /**
     * Flyway always uses the primary DataSource.
     * Without this, {@link org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration}
     * would pick up the routing DataSource and might route migrations to a replica.
     */
    @Bean
    @FlywayDataSource
    public DataSource flywayDataSource(
            @Qualifier("primaryDataSource") DataSource primary) {
        return primary;
    }
}
