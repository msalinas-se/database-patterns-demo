-- V3: Audit columns + covering indexes for common query patterns.
--
-- Demonstrates Flyway best practices:
-- 1. Each migration is additive and non-destructive (no DROP, no data loss)
-- 2. New NOT NULL columns use DEFAULT to avoid locking the whole table
-- 3. Indexes are created CONCURRENTLY in PostgreSQL to avoid table lock
--    (NOTE: Flyway runs in a transaction; CONCURRENTLY requires no active transaction.
--     For large tables in production, run these manually outside Flyway.)

-- Add updated_by audit column (nullable — populated by application)
ALTER TABLE accounts  ADD COLUMN IF NOT EXISTS updated_by VARCHAR(100);
ALTER TABLE customers ADD COLUMN IF NOT EXISTS updated_by VARCHAR(100);

-- Account type — used in sharding demo (shard by account_type hash)
ALTER TABLE accounts ADD COLUMN IF NOT EXISTS account_type VARCHAR(20)
    NOT NULL DEFAULT 'CHECKING'
    CHECK (account_type IN ('CHECKING', 'SAVINGS', 'INVESTMENT', 'CREDIT'));

-- Compound index: customer's accounts by type — covers the most common API query
CREATE INDEX IF NOT EXISTS idx_accounts_customer_type
    ON accounts(customer_id, account_type);

-- Partial index: only ACTIVE accounts (most queries filter by status=ACTIVE)
CREATE INDEX IF NOT EXISTS idx_accounts_active_balance
    ON accounts(balance DESC)
    WHERE status = 'ACTIVE';

COMMENT ON COLUMN accounts.account_type IS
    'Used by the sharding demo to route to the correct shard: '
    'hash(customerId) % numShards determines the target datasource.';
