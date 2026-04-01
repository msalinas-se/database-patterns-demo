package com.demo.db;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Database Patterns Demo.
 *
 * <p>Demonstrates six production-grade persistence patterns:
 * <ol>
 *   <li><b>Optimistic Locking</b> — {@code @Version} column; concurrent updates race,
 *       loser retries. Zero DB locks, maximum throughput.</li>
 *   <li><b>Pessimistic Locking</b> — {@code SELECT FOR UPDATE}; one writer at a time.
 *       Deadlock demo and detection.</li>
 *   <li><b>Read Replica Routing</b> — {@link com.demo.db.config.RoutingDataSource} sends
 *       {@code @Transactional(readOnly=true)} to replica, writes to primary.</li>
 *   <li><b>N+1 Problem</b> — demo of the anti-pattern, fix with JOIN FETCH / EntityGraph,
 *       before/after query count and latency metrics.</li>
 *   <li><b>Manual Sharding</b> — hash-based shard routing across 2 datasources,
 *       cross-shard query scatter-gather.</li>
 *   <li><b>Flyway Migrations</b> — versioned forward migrations + undo/rollback strategy
 *       (V-scripts + repair flow for failed migrations).</li>
 * </ol>
 */
@SpringBootApplication
@EnableAsync
public class DatabasePatternsApplication {
    public static void main(String[] args) {
        SpringApplication.run(DatabasePatternsApplication.class, args);
    }
}
