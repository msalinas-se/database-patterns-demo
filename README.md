# Database Patterns Demo

Advanced persistence patterns in Spring Boot + PostgreSQL: Optimistic vs Pessimistic locking with live race condition demonstrations, automatic Read Replica routing, the N+1 query problem with three fixes and comparative metrics, Manual Sharding with scatter-gather queries, and Flyway migrations with a production rollback strategy.

## Patterns

### 1. Optimistic Locking
**When:** Read-heavy entities with infrequent concurrent writes. No DB-level locks.

```sql
-- Hibernate appends this to every UPDATE:
UPDATE accounts SET balance = ?, version = 2 WHERE id = ? AND version = 1
-- If version already incremented → 0 rows affected → OptimisticLockingFailureException
-- Application retries with refreshed state (up to 5 times, exponential backoff)
```

```java
@Version
private Long version;  // Hibernate manages this — never touch it in application code
```

**Race demo:** Fire 20 concurrent debits on the same account. Without locking, all would succeed and overdraw. With `@Version`, only one wins per version increment — others retry. Final balance is always consistent.

```bash
GET /db/optimistic/race/1?concurrency=20&debitAmount=10.00
# → {succeeded: 20, conflicted: 47 (retries), finalBalance: always correct}
```

---

### 2. Pessimistic Locking
**When:** High write contention, long-running transactions, must-not-retry scenarios.

```sql
-- LockModeType.PESSIMISTIC_WRITE:
SELECT * FROM accounts WHERE id = ? FOR UPDATE
-- Blocks all other writers until this transaction commits/rolls back
```

**Deadlock demo:**
```
Thread A: LOCK account 1 → sleep 200ms → LOCK account 2 ← BLOCKED by Thread B
Thread B: LOCK account 2 → sleep 200ms → LOCK account 1 ← BLOCKED by Thread A
                                                           ↑ PostgreSQL kills one
```

**Prevention:** Always acquire locks in ascending ID order. Both threads lock `min(id)` first — no cycle can form.

```bash
POST /db/pessimistic/deadlock?account1=1&account2=2
# → {deadlocked: 1, explanation: "PostgreSQL detected cycle, aborted one transaction"}
```

---

### 3. Read Replica Routing
Automatic routing based on `@Transactional(readOnly)` flag — no code changes needed per query.

```
@Transactional(readOnly=true)  →  RoutingDataSource → replica pool  → RDS reader endpoint
@Transactional                 →  RoutingDataSource → primary pool  → RDS writer endpoint
```

```java
// This is all that changes in service code:
@Transactional(readOnly = true)   // ← routes to replica automatically
public List<Account> getTopAccounts() { ... }

@Transactional                    // ← routes to primary
public Account updateBalance() { ... }
```

**Implementation:** `AbstractRoutingDataSource.determineCurrentLookupKey()` reads `TransactionSynchronizationManager.isCurrentTransactionReadOnly()`.

```bash
GET /db/routing/demo     # logs: [ROUTING] → replica
POST /db/routing/customers?name=Alice&email=a@b.com  # logs: [ROUTING] → primary
```

**Production note:** Point `replica.jdbc-url` to the RDS reader endpoint. Never route writes to the reader — they'll be rejected by PostgreSQL.

---

### 4. N+1 Query Problem

```java
// PROBLEM: 1 query for customers + N queries for accounts
List<Customer> customers = repo.findAll();
customers.forEach(c -> c.getAccounts().size()); // fires N SELECT WHERE customer_id = ?
// With 100 customers: 101 queries instead of 1
```

Three fixes compared:

| Approach | Queries | When to use |
|---|---|---|
| **JOIN FETCH** | 1 (SQL JOIN) | Simple, always needed |
| **@EntityGraph** | 1 (SQL JOIN) | Reusable across methods |
| **Batch Loading** | 2 (IN clause) | Need to filter accounts separately |

```bash
GET /db/nplusone/compare
# Returns all 4 approaches with query count + latency per approach
```

**Detection in production:**
```yaml
# application.yml
spring.jpa.properties.hibernate.generate_statistics: true
# Then alert when queries-per-request > 5 via Micrometer/APM
```

---

### 5. Manual Sharding

Hash-based shard routing: `shard = Math.floorMod(customerId.hashCode(), numShards)`

```
customerId=1  → hashCode=1    → shard0
customerId=2  → hashCode=2    → shard1
customerId=3  → hashCode=3    → shard0
```

**Shard-local query (fast):** Always hits exactly 1 shard.
**Scatter-gather (slow):** Queries all shards in parallel, merges in application.

```bash
GET /db/sharding/explain?customerIds=1,2,3,4,5,6
# Shows which shard each customer maps to and why

GET /db/sharding/accounts/1
# Hits only shard0, returns Alice's accounts

GET /db/sharding/scatter-gather
# Queries ALL shards in parallel, returns aggregate
```

---

### 6. Flyway Migrations + Rollback Strategy

```
V1__create_customers_and_accounts.sql  ← CREATE TABLE (additive)
V2__create_transactions.sql            ← CREATE TABLE with FK
V3__add_audit_and_indexes.sql          ← ADD COLUMN + partial indexes
V4__seed_demo_data.sql                 ← INSERT ON CONFLICT (idempotent)
```

**Rollback strategy (Flyway Community = no undo migrations):**
1. Always write additive migrations (ADD COLUMN with DEFAULT, never DROP immediately)
2. On failure: `flyway repair` clears the FAILED entry, fix script, redeploy
3. To "undo" a feature: write a new V5__ that reverts the change
4. Blue/Green column rename: V5a (add new col) → deploy → V5b (backfill) → V5c (set NOT NULL) → V6 (drop old col)

```bash
GET /actuator/flyway  # shows migration history and status
```

---

## Quick Start

```bash
cd docker
docker-compose up --build

# Seed and verify
curl http://localhost:8080/actuator/health
curl http://localhost:8080/actuator/flyway   # check migration history
```

## API Reference

```bash
# ── Optimistic Locking ───────────────────────────────────────────────────────
POST "/db/optimistic/transfer?fromAccountId=1&toAccountId=2&amount=100"
GET  "/db/optimistic/race/1?concurrency=20&debitAmount=10"

# ── Pessimistic Locking ──────────────────────────────────────────────────────
POST "/db/pessimistic/transfer?fromAccountId=1&toAccountId=2&amount=100"
POST "/db/pessimistic/deadlock?account1=1&account2=2"

# ── Read Replica Routing ─────────────────────────────────────────────────────
GET  "/db/routing/demo"
GET  "/db/routing/accounts"
POST "/db/routing/customers?name=Bob&email=bob@test.com"

# ── N+1 Problem ──────────────────────────────────────────────────────────────
GET  "/db/nplusone/problem"         # watch queryCount explode
GET  "/db/nplusone/fix/join-fetch"  # queryCount = 1
GET  "/db/nplusone/fix/entity-graph"
GET  "/db/nplusone/fix/batch-load"
GET  "/db/nplusone/compare"         # all 4 side by side

# ── Sharding ─────────────────────────────────────────────────────────────────
GET  "/db/sharding/explain?customerIds=1,2,3,4,5"
GET  "/db/sharding/accounts/1"
GET  "/db/sharding/scatter-gather"

# ── Observability ────────────────────────────────────────────────────────────
GET  "/actuator/flyway"
GET  "/actuator/prometheus"
```

## Key Design Decisions

| Decision | Choice | Reason |
|---|---|---|
| `open-in-view: false` | Disabled | Never hold DB connections across HTTP serialization |
| Connection pool | HikariCP | Fastest JVM pool; primary (10 conns) + replica (20 conns) |
| `@Version` type | `Long` | Numeric; never overflows in practice |
| Lock ordering | Ascending ID | Prevents deadlocks at the DB layer without application coordination |
| Flyway on primary only | `@FlywayDataSource` | Replicas reject DDL; migrations must run on writer |
| `show_sql` + `generate_statistics` | enabled in dev | Makes N+1 visible immediately in logs |

## Tech Stack

- **Java 21** / Spring Boot 3.3
- **Spring Data JPA** / Hibernate 6
- **PostgreSQL 16** — `FOR UPDATE`, `FOR SHARE`, deadlock detection
- **HikariCP** — separate pools per datasource (primary + replica + 2 shards)
- **Flyway** — versioned migrations, `flyway_schema_history` table
- **Micrometer + Prometheus + Grafana** — query latency, lock contention metrics
- **Docker Compose** — PostgreSQL, app, Prometheus, Grafana
