package com.demo.db.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Routes DB connections to primary or read replica based on transaction read-only flag.
 *
 * <p><b>Routing logic:</b>
 * <pre>
 * @Transactional(readOnly = true)  →  replica  (SELECT-only queries)
 * @Transactional                   →  primary  (INSERT/UPDATE/DELETE + SELECT)
 * No active transaction            →  primary  (safe default)
 * </pre>
 *
 * <p><b>Key constraint:</b>
 * The routing decision is made when the connection is acquired — at the start of the
 * transaction. {@code AbstractRoutingDataSource.determineCurrentLookupKey()} is called
 * once per connection checkout. Do NOT change datasource within a transaction.
 *
 * <p><b>LazyConnectionDataSourceProxy recommendation:</b>
 * In production, wrap each datasource with {@link org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy}
 * so the physical connection is only acquired when the first SQL statement runs.
 * This allows the routing key to be determined after Spring sets the transaction's
 * read-only flag but before the first query executes, avoiding an ordering issue
 * where the routing happens before {@code @Transactional} sets the read-only flag.
 *
 * <pre>
 * // production-grade setup:
 * routing.setTargetDataSources(Map.of(
 *     "primary", new LazyConnectionDataSourceProxy(primary),
 *     "replica", new LazyConnectionDataSourceProxy(replica)
 * ));
 * </pre>
 */
@Slf4j
public class RoutingDataSource extends AbstractRoutingDataSource {

    @Override
    protected Object determineCurrentLookupKey() {
        boolean isReadOnly = TransactionSynchronizationManager.isCurrentTransactionReadOnly();
        boolean isActive   = TransactionSynchronizationManager.isActualTransactionActive();

        String target = (isActive && isReadOnly) ? "replica" : "primary";

        log.debug("[ROUTING] → {} (readOnly={} txActive={})", target, isReadOnly, isActive);
        return target;
    }
}
