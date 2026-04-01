-- V1: Base schema — customers and accounts
-- Flyway executes these in version order; each runs in a transaction.
-- On failure: Flyway marks the migration as FAILED in flyway_schema_history.
-- Rollback strategy: V1__create_... is forward-only (DDL).
-- To "undo": apply V2__... that drops or alters the tables.

CREATE TABLE IF NOT EXISTS customers (
    id         BIGSERIAL PRIMARY KEY,
    name       VARCHAR(100) NOT NULL,
    email      VARCHAR(150) NOT NULL UNIQUE,
    tier       VARCHAR(20)  NOT NULL DEFAULT 'STANDARD'
                            CHECK (tier IN ('STANDARD', 'PREMIUM', 'PRIVATE_WEALTH')),
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_customers_email ON customers(email);
CREATE INDEX idx_customers_tier  ON customers(tier);

CREATE TABLE IF NOT EXISTS accounts (
    id                     BIGSERIAL PRIMARY KEY,
    customer_id            BIGINT       NOT NULL REFERENCES customers(id),
    account_number         VARCHAR(20)  NOT NULL UNIQUE,
    balance                NUMERIC(19,2) NOT NULL DEFAULT 0.00,
    currency               CHAR(3)      NOT NULL DEFAULT 'USD',
    status                 VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE'
                                        CHECK (status IN ('ACTIVE', 'FROZEN', 'CLOSED')),
    daily_withdrawal_limit NUMERIC(19,2),
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    -- Optimistic locking version column — Hibernate manages this automatically
    version                BIGINT       NOT NULL DEFAULT 0
);

CREATE INDEX idx_accounts_customer_id ON accounts(customer_id);
CREATE INDEX idx_accounts_status      ON accounts(status);

COMMENT ON COLUMN accounts.version IS
    'Hibernate @Version column — incremented on every UPDATE. '
    'Concurrent update loser gets ObjectOptimisticLockingFailureException '
    'when WHERE version = ? matches 0 rows.';
