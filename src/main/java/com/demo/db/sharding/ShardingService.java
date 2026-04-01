package com.demo.db.sharding;

import com.demo.db.entity.Account;
import com.demo.db.entity.Transaction;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Manual Database Sharding — routes data across multiple datasources based on a shard key.
 *
 * <p><b>What is Sharding?</b>
 * Horizontal partitioning of data across multiple database instances.
 * Each shard holds a subset of rows. The application decides which shard
 * to query based on the shard key (e.g., customerId).
 *
 * <p><b>Why Shard?</b>
 * A single PostgreSQL instance hits physical limits:
 * <ul>
 *   <li>Write throughput: ~10K-50K TPS</li>
 *   <li>Storage: practical limit ~10TB for real-time queries</li>
 *   <li>Connection limit: ~500-5000 concurrent connections</li>
 * </ul>
 * Sharding multiplies capacity linearly: 4 shards = 4× throughput.
 *
 * <p><b>Shard strategies implemented:</b>
 * <ol>
 *   <li><b>Hash sharding</b> — {@code shardIndex = hash(customerId) % numShards}
 *       Distributes evenly, but cross-shard queries require scatter-gather</li>
 *   <li><b>Range sharding</b> — {@code shard0: id < 1M, shard1: id >= 1M}
 *       Supports range queries on one shard, but can create hotspots</li>
 * </ol>
 *
 * <p><b>Trade-offs:</b>
 * <ul>
 *   <li>Shard-local queries: O(1) — hit exactly one shard</li>
 *   <li>Cross-shard queries: O(numShards) — scatter to all, gather results</li>
 *   <li>Joins across shards: not possible in SQL → must be done in application</li>
 *   <li>Rebalancing shards: complex (consistent hashing reduces movement)</li>
 * </ul>
 *
 * <p>In the demo, shard0 and shard1 point to the same PostgreSQL instance
 * (different schemas). In production: separate RDS instances per shard.
 *
 * <p><b>Empower use case:</b>
 * User financial data sharded by customerId — each user's accounts, transactions,
 * and portfolio positions live in one shard. 99% of queries are per-user,
 * so cross-shard queries are rare.
 */
@Service
@Slf4j
public class ShardingService {

    private static final int NUM_SHARDS = 2;

    private final List<JdbcTemplate> shardTemplates;

    public ShardingService(
            @Qualifier("shard0DataSource") DataSource shard0,
            @Qualifier("shard1DataSource") DataSource shard1) {
        this.shardTemplates = List.of(
            new JdbcTemplate(shard0),
            new JdbcTemplate(shard1)
        );
    }

    // ─── Hash sharding ────────────────────────────────────────────────────────

    /**
     * Determine shard index using consistent hash of the shard key.
     *
     * <p>Using {@code Math.floorMod} instead of {@code %} to handle negative hashes:
     * Java's {@code hashCode()} can return negative values; {@code % 2} on a negative
     * number returns a negative index. {@code Math.floorMod} always returns non-negative.
     */
    public int getShardIndex(Long customerId) {
        return Math.floorMod(customerId.hashCode(), NUM_SHARDS);
    }

    public JdbcTemplate shardFor(Long customerId) {
        int idx = getShardIndex(customerId);
        log.debug("[SHARDING] customerId={} → shard{}", customerId, idx);
        return shardTemplates.get(idx);
    }

    // ─── Range sharding ───────────────────────────────────────────────────────

    /**
     * Range-based sharding: accounts created before a cutoff date go to shard0,
     * newer accounts go to shard1. Useful for time-series data.
     *
     * <p>Limitation: creates a hotspot — all new writes go to shard1 until
     * the range is split again. Good for archival patterns, bad for writes.
     */
    public int getRangeShardIndex(Long accountId) {
        long SHARD_BOUNDARY = 1_000_000L;
        return accountId < SHARD_BOUNDARY ? 0 : 1;
    }

    // ─── Shard-local queries ──────────────────────────────────────────────────

    /**
     * Get all accounts for a customer — shard-local (fast path).
     * Always hits exactly one shard.
     */
    public List<Map<String, Object>> getAccountsByCustomer(Long customerId) {
        JdbcTemplate shard = shardFor(customerId);
        int shardIdx = getShardIndex(customerId);
        log.info("[SHARDING] GET accounts customerId={} → shard{}", customerId, shardIdx);
        return shard.queryForList(
            "SELECT * FROM accounts WHERE customer_id = ? ORDER BY created_at DESC", customerId);
    }

    /**
     * Insert an account into the correct shard.
     */
    public void insertAccount(Long customerId, String accountNumber, BigDecimal balance) {
        JdbcTemplate shard = shardFor(customerId);
        int shardIdx = getShardIndex(customerId);
        log.info("[SHARDING] INSERT account customerId={} → shard{}", customerId, shardIdx);
        shard.update(
            "INSERT INTO accounts (customer_id, account_number, balance, currency, status, version) " +
            "VALUES (?, ?, ?, 'USD', 'ACTIVE', 0) ON CONFLICT (account_number) DO NOTHING",
            customerId, accountNumber, balance);
    }

    // ─── Cross-shard scatter-gather ───────────────────────────────────────────

    /**
     * Scatter-gather: query ALL shards in parallel, aggregate results.
     *
     * <p>This is expensive — use only for operations that genuinely need all shards
     * (e.g., global reporting, admin dashboards, compliance queries).
     * Per-user queries should always go to a single shard.
     */
    public List<Map<String, Object>> scatterGatherQuery(String sql, Object... params) {
        log.info("[SHARDING] Scatter-gather query across {} shards: {}", NUM_SHARDS, sql);
        long start = System.currentTimeMillis();

        // Fire queries to all shards in parallel
        List<CompletableFuture<List<Map<String, Object>>>> futures = new ArrayList<>();
        for (int i = 0; i < shardTemplates.size(); i++) {
            final JdbcTemplate shard = shardTemplates.get(i);
            final int shardIdx = i;
            futures.add(CompletableFuture.supplyAsync(() -> {
                log.debug("[SHARDING] Querying shard{}", shardIdx);
                return shard.queryForList(sql, params);
            }));
        }

        List<Map<String, Object>> results = new ArrayList<>();
        for (CompletableFuture<List<Map<String, Object>>> future : futures) {
            results.addAll(future.join());
        }

        log.info("[SHARDING] Scatter-gather complete: {} rows from {} shards in {}ms",
            results.size(), NUM_SHARDS, System.currentTimeMillis() - start);
        return results;
    }

    /**
     * Demonstration: shows which shard each customerId maps to and why.
     */
    public Map<String, Object> explainSharding(List<Long> customerIds) {
        Map<Long, Integer> shardMap = new java.util.LinkedHashMap<>();
        Map<Integer, List<Long>> shardGroups = new java.util.TreeMap<>();

        for (Long id : customerIds) {
            int shard = getShardIndex(id);
            shardMap.put(id, shard);
            shardGroups.computeIfAbsent(shard, k -> new ArrayList<>()).add(id);
        }

        return Map.of(
            "numShards",    NUM_SHARDS,
            "algorithm",    "Math.floorMod(customerId.hashCode(), numShards)",
            "distribution", shardMap,
            "shardGroups",  shardGroups,
            "balance",      String.format("shard0: %d customers, shard1: %d customers",
                shardGroups.getOrDefault(0, List.of()).size(),
                shardGroups.getOrDefault(1, List.of()).size())
        );
    }
}
