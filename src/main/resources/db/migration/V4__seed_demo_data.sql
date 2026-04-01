-- V4: Seed data for demos.
-- Uses INSERT ... ON CONFLICT DO NOTHING for idempotency (safe to re-run).

INSERT INTO customers (name, email, tier) VALUES
    ('Alice Chen',     'alice@example.com',   'PREMIUM'),
    ('Bob Martinez',   'bob@example.com',     'STANDARD'),
    ('Carol White',    'carol@example.com',   'PRIVATE_WEALTH'),
    ('David Kim',      'david@example.com',   'STANDARD'),
    ('Emma Davis',     'emma@example.com',    'PREMIUM'),
    ('Frank Johnson',  'frank@example.com',   'STANDARD'),
    ('Grace Lee',      'grace@example.com',   'PREMIUM'),
    ('Henry Brown',    'henry@example.com',   'STANDARD'),
    ('Iris Wilson',    'iris@example.com',    'PRIVATE_WEALTH'),
    ('James Taylor',   'james@example.com',   'STANDARD')
ON CONFLICT (email) DO NOTHING;

-- Accounts for each customer (each customer gets 2 accounts for N+1 demo)
INSERT INTO accounts (customer_id, account_number, balance, currency, status, daily_withdrawal_limit, account_type, version)
SELECT
    c.id,
    'ACC-' || LPAD(c.id::text, 4, '0') || '-CHK',
    (random() * 100000 + 1000)::NUMERIC(19,2),
    'USD',
    'ACTIVE',
    5000.00,
    'CHECKING',
    0
FROM customers c
ON CONFLICT (account_number) DO NOTHING;

INSERT INTO accounts (customer_id, account_number, balance, currency, status, daily_withdrawal_limit, account_type, version)
SELECT
    c.id,
    'ACC-' || LPAD(c.id::text, 4, '0') || '-SAV',
    (random() * 500000 + 10000)::NUMERIC(19,2),
    'USD',
    'ACTIVE',
    10000.00,
    'SAVINGS',
    0
FROM customers c
ON CONFLICT (account_number) DO NOTHING;

-- Hot account for locking demos (known ID, high balance)
INSERT INTO accounts (customer_id, account_number, balance, currency, status, daily_withdrawal_limit, account_type, version)
SELECT id, 'ACC-DEMO-HOT', 999999.00, 'USD', 'ACTIVE', 50000.00, 'CHECKING', 0
FROM customers WHERE email = 'alice@example.com'
ON CONFLICT (account_number) DO NOTHING;
