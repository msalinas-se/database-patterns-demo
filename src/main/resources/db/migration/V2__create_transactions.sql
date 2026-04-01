-- V2: Transactions table — append-only ledger of account movements.
-- Each debit/credit on an account produces one Transaction row.
-- reference_id UNIQUE enforces idempotency — retried requests with the
-- same reference_id fail at the DB level (duplicate key), not silently double-post.

CREATE TABLE IF NOT EXISTS transactions (
    id            BIGSERIAL PRIMARY KEY,
    account_id    BIGINT        NOT NULL REFERENCES accounts(id),
    type          VARCHAR(10)   NOT NULL CHECK (type IN ('DEBIT', 'CREDIT')),
    amount        NUMERIC(19,2) NOT NULL CHECK (amount > 0),
    balance_after NUMERIC(19,2) NOT NULL,
    reference_id  VARCHAR(64)   NOT NULL UNIQUE,  -- idempotency key
    description   VARCHAR(200),
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE INDEX idx_txn_account_id   ON transactions(account_id);
CREATE INDEX idx_txn_reference_id ON transactions(reference_id);
CREATE INDEX idx_txn_created_at   ON transactions(created_at DESC);

-- Partial index: recent transactions (last 90 days) — covers most query patterns
CREATE INDEX idx_txn_account_recent
    ON transactions(account_id, created_at DESC)
    WHERE created_at > now() - interval '90 days';

COMMENT ON COLUMN transactions.reference_id IS
    'Idempotency key — unique constraint prevents double-posting. '
    'Caller supplies this; retried requests with same reference_id get '
    'a constraint violation instead of a silent duplicate debit.';
