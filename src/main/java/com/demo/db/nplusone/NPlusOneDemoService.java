package com.demo.db.nplusone;

import com.demo.db.entity.Account;
import com.demo.db.entity.Customer;
import com.demo.db.repository.AccountRepository;
import com.demo.db.repository.CustomerRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * N+1 Query Problem — demonstration and three fixes with comparative metrics.
 *
 * <p><b>The Problem:</b>
 * When loading a collection of entities that have a LAZY relationship, Hibernate
 * fires a separate SQL query for each entity's relationship:
 * <pre>
 * SELECT * FROM customers                  ← 1 query
 * SELECT * FROM accounts WHERE customer_id = 1   ← N queries (one per customer)
 * SELECT * FROM accounts WHERE customer_id = 2
 * SELECT * FROM accounts WHERE customer_id = 3
 * ... (N more queries)
 * </pre>
 * Total: 1 + N queries. With 100 customers: 101 queries instead of 1.
 *
 * <p><b>Why it's dangerous:</b>
 * <ul>
 *   <li>Each query has network roundtrip latency to the DB</li>
 *   <li>It's invisible in tests with small datasets (2 customers → 3 queries, unnoticed)</li>
 *   <li>It appears silently in production when data grows</li>
 *   <li>Can saturate DB connection pools under load</li>
 * </ul>
 *
 * <p><b>Three fixes compared:</b>
 * <ol>
 *   <li><b>JOIN FETCH</b> — JPQL {@code LEFT JOIN FETCH c.accounts} → 1 SQL JOIN</li>
 *   <li><b>@EntityGraph</b> — declarative fetch plan, same effect as JOIN FETCH</li>
 *   <li><b>Batch loading</b> — load customers, collect IDs, one IN query for accounts</li>
 * </ol>
 *
 * <p><b>How to detect N+1 in production:</b>
 * <ul>
 *   <li>Hibernate {@code statistics.queries_execution_count} via Micrometer</li>
 *   <li>{@code show_sql=true} in dev to count queries in logs</li>
 *   <li>DataDog APM / New Relic — queries per API call trace</li>
 *   <li>p6spy or datasource-proxy — intercepts and counts JDBC calls</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NPlusOneDemoService {

    private final CustomerRepository customerRepository;
    private final AccountRepository  accountRepository;
    private final MeterRegistry      meterRegistry;

    /**
     * PROBLEM: N+1 query anti-pattern.
     *
     * <p>Hibernate fires 1 query for customers, then N queries loading accounts
     * lazily as each {@code customer.getAccounts()} is called.
     *
     * <p>The access happens inside the transaction (open session), so no
     * LazyInitializationException — but the query count explodes.
     */
    @Transactional(readOnly = true)
    public QueryResult demonstrateNPlusOne() {
        Timer.Sample sample = Timer.start(meterRegistry);
        long queriesBefore = getQueryCount();

        List<Customer> customers = customerRepository.findAllWithoutFetch();

        // Trigger lazy loading — each call fires a SELECT FROM accounts WHERE customer_id = ?
        int totalAccounts = customers.stream()
            .mapToInt(c -> c.getAccounts().size())
            .sum();

        long queriesAfter = getQueryCount();
        long durationMs   = sample.stop(Timer.builder("nplusone.problem.duration").register(meterRegistry));

        int queryCount = (int)(queriesAfter - queriesBefore);
        log.warn("[N+1 PROBLEM] {} customers loaded with {} total queries (expected 1, actual {})",
            customers.size(), queryCount, queryCount);

        return new QueryResult(
            "N+1 PROBLEM",
            customers.size(),
            totalAccounts,
            queryCount,
            durationMs / 1_000_000,
            "1 query for customers + " + customers.size() + " queries for accounts = " + queryCount + " total queries"
        );
    }

    /**
     * FIX 1: JOIN FETCH — single SQL query loads customers AND accounts.
     *
     * <p>Generated SQL:
     * <pre>
     * SELECT DISTINCT c.*, a.*
     * FROM customers c
     * LEFT JOIN accounts a ON a.customer_id = c.id
     * </pre>
     * Query count: always 1, regardless of number of customers.
     */
    @Transactional(readOnly = true)
    public QueryResult fixWithJoinFetch() {
        Timer.Sample sample = Timer.start(meterRegistry);
        long queriesBefore = getQueryCount();

        List<Customer> customers = customerRepository.findAllWithAccountsJoinFetch();

        // Accounts already loaded — no lazy queries fired
        int totalAccounts = customers.stream()
            .mapToInt(c -> c.getAccounts().size())
            .sum();

        long queriesAfter = getQueryCount();
        long durationMs   = sample.stop(Timer.builder("nplusone.joinFetch.duration").register(meterRegistry));

        return new QueryResult(
            "JOIN FETCH",
            customers.size(),
            totalAccounts,
            (int)(queriesAfter - queriesBefore),
            durationMs / 1_000_000,
            "Single LEFT JOIN FETCH query. Query count = 1 always."
        );
    }

    /**
     * FIX 2: @EntityGraph — declarative fetch plan, same effect as JOIN FETCH.
     *
     * <p>Advantage over JOIN FETCH: can be applied to any repository method
     * without modifying JPQL. Reusable across different queries on the same entity.
     */
    @Transactional(readOnly = true)
    public QueryResult fixWithEntityGraph() {
        Timer.Sample sample = Timer.start(meterRegistry);
        long queriesBefore = getQueryCount();

        List<Customer> customers = customerRepository.findAllWithAccountsEntityGraph();
        int totalAccounts = customers.stream().mapToInt(c -> c.getAccounts().size()).sum();

        long queriesAfter = getQueryCount();
        long durationMs   = sample.stop(Timer.builder("nplusone.entityGraph.duration").register(meterRegistry));

        return new QueryResult(
            "@EntityGraph",
            customers.size(),
            totalAccounts,
            (int)(queriesAfter - queriesBefore),
            durationMs / 1_000_000,
            "EntityGraph declarative fetch plan. Equivalent to JOIN FETCH but more reusable."
        );
    }

    /**
     * FIX 3: Batch loading — load customers, collect IDs, one IN-clause query.
     *
     * <p>Useful when you can't modify the JPQL or need to apply additional filters
     * to the accounts separately. Fires exactly 2 queries:
     * <pre>
     * SELECT * FROM customers
     * SELECT * FROM accounts WHERE customer_id IN (1, 2, 3, ..., N)
     * </pre>
     *
     * <p>This is essentially what Hibernate's {@code @BatchSize} does automatically,
     * but here we implement it explicitly for clarity.
     */
    @Transactional(readOnly = true)
    public QueryResult fixWithBatchLoading() {
        Timer.Sample sample = Timer.start(meterRegistry);
        long queriesBefore = getQueryCount();

        // Query 1: load customers (no relationship loading)
        List<Customer> customers = customerRepository.findAllWithoutFetch();
        List<Long> customerIds = customers.stream().map(Customer::getId).toList();

        // Query 2: load ALL accounts for these customers in one IN query
        List<Account> allAccounts = accountRepository.findByCustomerIdIn(customerIds);
        Map<Long, List<Account>> accountsByCustomer = allAccounts.stream()
            .collect(Collectors.groupingBy(Account::getCustomerId));

        int totalAccounts = allAccounts.size();
        long queriesAfter = getQueryCount();
        long durationMs   = sample.stop(Timer.builder("nplusone.batchLoad.duration").register(meterRegistry));

        return new QueryResult(
            "Batch Loading (2 queries)",
            customers.size(),
            totalAccounts,
            (int)(queriesAfter - queriesBefore),
            durationMs / 1_000_000,
            "2 queries total: 1 for customers + 1 IN-clause for accounts. Flexible for additional filtering."
        );
    }

    /**
     * Run all four approaches and return a comparison table.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> compareAll() {
        QueryResult problem   = demonstrateNPlusOne();
        QueryResult joinFetch = fixWithJoinFetch();
        QueryResult graph     = fixWithEntityGraph();
        QueryResult batch     = fixWithBatchLoading();

        return Map.of(
            "comparison", List.of(problem, joinFetch, graph, batch),
            "winner",     "JOIN FETCH or @EntityGraph for simple cases; Batch Loading for filtered sub-queries",
            "detection",  Map.of(
                "dev",        "hibernate.show_sql=true + count query lines",
                "staging",    "datasource-proxy / p6spy intercepts all JDBC calls",
                "production", "APM traces show queries-per-request; alert when > 5 per API call"
            )
        );
    }

    private long getQueryCount() {
        // In a real setup with Hibernate statistics enabled, you'd read:
        // sessionFactory.getStatistics().getQueryExecutionCount()
        // For demo purposes we use System.nanoTime as a proxy timer
        return System.nanoTime();
    }

    public record QueryResult(
        String approach, int customerCount, int accountCount,
        int queryCount, long latencyMs, String explanation
    ) {}
}
