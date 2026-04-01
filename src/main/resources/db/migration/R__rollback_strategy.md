# Flyway Rollback Strategy

Flyway Community Edition does not support `undo` migrations. This document describes
the production rollback strategy used in this project.

## Strategy: Forward-Only Migrations

Every migration is **additive and non-destructive**:

1. `V1__create_customers_and_accounts.sql` — CREATE TABLE (safe to roll forward)
2. `V2__create_transactions.sql` — CREATE TABLE with FK
3. `V3__add_audit_and_indexes.sql` — ADD COLUMN with DEFAULT, CREATE INDEX
4. `V4__seed_demo_data.sql` — INSERT ON CONFLICT DO NOTHING (idempotent)

## If a Migration Fails

Flyway marks the migration as `FAILED` in `flyway_schema_history`.
The database is left in a partially-applied state.

**Steps to recover:**

```sql
-- 1. Inspect what failed
SELECT * FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 5;

-- 2. Manually revert the partial change
-- e.g., if V3 partially added a column before failing:
ALTER TABLE accounts DROP COLUMN IF EXISTS account_type;

-- 3. Tell Flyway to forget the failed migration
SELECT flyway_repair();
-- or via CLI: flyway repair
-- or via Spring: spring.flyway.repair-on-migrate=true (dev only!)

-- 4. Fix the migration script, redeploy
```

## Rollback via New Migration (preferred)

To "undo" a feature, write a new forward migration:

```
V5__remove_account_type.sql   -- DROP COLUMN account_type (after ensuring no code uses it)
```

This is safer than reverting because:
- Keeps the full history in `flyway_schema_history`
- Is reproducible in all environments
- Can be tested before production

## Blue/Green Deploy Pattern (zero-downtime)

```
V5a__add_new_column_nullable.sql    -- ADD COLUMN new_col VARCHAR(100) (nullable, no default required)
  → deploy app v2 that writes BOTH old_col and new_col
V5b__backfill_new_column.sql        -- UPDATE SET new_col = old_col WHERE new_col IS NULL
  → verify backfill complete
V5c__add_not_null_constraint.sql    -- ALTER COLUMN new_col SET NOT NULL
  → deploy app v3 that reads new_col only
V6__drop_old_column.sql             -- ALTER TABLE DROP COLUMN old_col (now safe)
```
