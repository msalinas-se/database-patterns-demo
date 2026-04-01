package com.demo.db.controller;

import com.demo.db.locking.OptimisticLockingService;
import com.demo.db.locking.PessimisticLockingService;
import com.demo.db.nplusone.NPlusOneDemoService;
import com.demo.db.readreplica.ReadReplicaDemoService;
import com.demo.db.sharding.ShardingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * REST API exposing all database pattern demos.
 *
 * <pre>
 * # Optimistic locking
 * POST /db/optimistic/transfer
 * GET  /db/optimistic/race/{accountId}?concurrency=20
 *
 * # Pessimistic locking
 * POST /db/pessimistic/transfer
 * POST /db/pessimistic/deadlock?account1=1&account2=2
 *
 * # Read replica routing
 * GET  /db/routing/demo
 * GET  /db/routing/accounts
 *
 * # N+1 problem
 * GET  /db/nplusone/problem
 * GET  /db/nplusone/fix/join-fetch
 * GET  /db/nplusone/fix/entity-graph
 * GET  /db/nplusone/fix/batch-load
 * GET  /db/nplusone/compare
 *
 * # Sharding
 * GET  /db/sharding/explain?customerIds=1,2,3,4,5
 * GET  /db/sharding/accounts/{customerId}
 * </pre>
 */
@RestController
@RequestMapping("/db")
@RequiredArgsConstructor
@Slf4j
public class DatabasePatternsController {

    private final OptimisticLockingService  optimisticLocking;
    private final PessimisticLockingService pessimisticLocking;
    private final ReadReplicaDemoService    readReplicaDemo;
    private final NPlusOneDemoService       nplusOneDemo;
    private final ShardingService           shardingService;

    // ─── Optimistic Locking ──────────────────────────────────────────────────

    @PostMapping("/optimistic/transfer")
    public ResponseEntity<Map<String, Object>> optimisticTransfer(
            @RequestParam Long fromAccountId,
            @RequestParam Long toAccountId,
            @RequestParam BigDecimal amount) {
        String ref = UUID.randomUUID().toString().substring(0, 12);
        OptimisticLockingService.TransferResult result =
            optimisticLocking.transfer(fromAccountId, toAccountId, amount, ref);
        return ResponseEntity.ok(Map.of(
            "result",       result,
            "referenceId",  ref,
            "pattern",      "optimistic",
            "mechanism",    "Hibernate @Version: WHERE version = ? on UPDATE. Loser retries."
        ));
    }

    @GetMapping("/optimistic/race/{accountId}")
    public CompletableFuture<Map<String, Object>> optimisticRace(
            @PathVariable Long accountId,
            @RequestParam(defaultValue = "20") int concurrency,
            @RequestParam(defaultValue = "10.00") BigDecimal debitAmount) {
        return optimisticLocking.simulateRace(accountId, debitAmount, concurrency)
            .thenApply(race -> Map.of(
                "raceResult",  race,
                "pattern",     "optimistic",
                "explanation", "All " + concurrency + " threads raced to debit the same account. " +
                    "Conflicts triggered retries. Final balance is consistent."
            ));
    }

    // ─── Pessimistic Locking ─────────────────────────────────────────────────

    @PostMapping("/pessimistic/transfer")
    public ResponseEntity<Map<String, Object>> pessimisticTransfer(
            @RequestParam Long fromAccountId,
            @RequestParam Long toAccountId,
            @RequestParam BigDecimal amount) {
        String ref = UUID.randomUUID().toString().substring(0, 12);
        PessimisticLockingService.TransferResult result =
            pessimisticLocking.transfer(fromAccountId, toAccountId, amount, ref);
        return ResponseEntity.ok(Map.of(
            "result",       result,
            "referenceId",  ref,
            "pattern",      "pessimistic",
            "mechanism",    "SELECT FOR UPDATE: exclusive row lock. Lock ordering prevents deadlocks."
        ));
    }

    @PostMapping("/pessimistic/deadlock")
    public ResponseEntity<Map<String, Object>> deadlockDemo(
            @RequestParam Long account1,
            @RequestParam Long account2) throws InterruptedException {
        PessimisticLockingService.DeadlockResult result =
            pessimisticLocking.demonstrateDeadlock(account1, account2);
        return ResponseEntity.ok(Map.of(
            "deadlockResult", result,
            "pattern",        "pessimistic",
            "lesson",         "Thread A locked account1 then account2. " +
                "Thread B locked account2 then account1. " +
                "PostgreSQL detected the cycle and killed one transaction."
        ));
    }

    // ─── Read Replica Routing ─────────────────────────────────────────────────

    @GetMapping("/routing/demo")
    public ResponseEntity<Map<String, Object>> routingDemo() {
        return ResponseEntity.ok(readReplicaDemo.routingDemo());
    }

    @GetMapping("/routing/accounts")
    public ResponseEntity<Map<String, Object>> replicaRead() {
        var accounts = readReplicaDemo.getTopAccountsByBalance();
        return ResponseEntity.ok(Map.of(
            "accounts",    accounts,
            "routedTo",    "replica",
            "pattern",     "read-replica",
            "mechanism",   "@Transactional(readOnly=true) → RoutingDataSource.determineCurrentLookupKey() → 'replica'"
        ));
    }

    @PostMapping("/routing/customers")
    public ResponseEntity<Map<String, Object>> primaryWrite(
            @RequestParam String name,
            @RequestParam String email,
            @RequestParam(defaultValue = "STANDARD") String tier) {
        var customer = readReplicaDemo.createCustomer(name, email, tier);
        return ResponseEntity.ok(Map.of(
            "customer",  customer,
            "routedTo",  "primary",
            "pattern",   "read-replica",
            "mechanism", "@Transactional (write) → RoutingDataSource.determineCurrentLookupKey() → 'primary'"
        ));
    }

    // ─── N+1 Problem ─────────────────────────────────────────────────────────

    @GetMapping("/nplusone/problem")
    public ResponseEntity<Map<String, Object>> nplusOneProblem() {
        NPlusOneDemoService.QueryResult result = nplusOneDemo.demonstrateNPlusOne();
        return ResponseEntity.ok(Map.of(
            "result",      result,
            "pattern",     "n+1-problem",
            "warning",     "Look at queryCount! 1 for customers + N for accounts = N+1 total",
            "detection",   "Enable hibernate.generate_statistics=true to count queries per request"
        ));
    }

    @GetMapping("/nplusone/fix/join-fetch")
    public ResponseEntity<Map<String, Object>> joinFetchFix() {
        return ResponseEntity.ok(Map.of("result", nplusOneDemo.fixWithJoinFetch(),
            "fix", "JOIN FETCH", "queryCount", "always 1"));
    }

    @GetMapping("/nplusone/fix/entity-graph")
    public ResponseEntity<Map<String, Object>> entityGraphFix() {
        return ResponseEntity.ok(Map.of("result", nplusOneDemo.fixWithEntityGraph(),
            "fix", "@EntityGraph", "queryCount", "always 1"));
    }

    @GetMapping("/nplusone/fix/batch-load")
    public ResponseEntity<Map<String, Object>> batchLoadFix() {
        return ResponseEntity.ok(Map.of("result", nplusOneDemo.fixWithBatchLoading(),
            "fix", "Batch Loading (2 queries)", "queryCount", "always 2"));
    }

    @GetMapping("/nplusone/compare")
    public ResponseEntity<Map<String, Object>> compareAll() {
        return ResponseEntity.ok(nplusOneDemo.compareAll());
    }

    // ─── Sharding ────────────────────────────────────────────────────────────

    @GetMapping("/sharding/explain")
    public ResponseEntity<Map<String, Object>> explainSharding(
            @RequestParam List<Long> customerIds) {
        return ResponseEntity.ok(shardingService.explainSharding(customerIds));
    }

    @GetMapping("/sharding/accounts/{customerId}")
    public ResponseEntity<Map<String, Object>> shardedAccountLookup(
            @PathVariable Long customerId) {
        int shardIdx = shardingService.getShardIndex(customerId);
        var accounts = shardingService.getAccountsByCustomer(customerId);
        return ResponseEntity.ok(Map.of(
            "customerId",  customerId,
            "shard",       "shard" + shardIdx,
            "accounts",    accounts,
            "pattern",     "sharding",
            "algorithm",   "Math.floorMod(customerId.hashCode(), 2)"
        ));
    }

    @GetMapping("/sharding/scatter-gather")
    public ResponseEntity<Map<String, Object>> scatterGather() {
        var results = shardingService.scatterGatherQuery(
            "SELECT customer_id, COUNT(*) as account_count FROM accounts GROUP BY customer_id");
        return ResponseEntity.ok(Map.of(
            "results",     results,
            "pattern",     "scatter-gather",
            "explanation", "Query sent to ALL shards in parallel. Results merged in application."
        ));
    }
}
