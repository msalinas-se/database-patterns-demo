-- Additional PostgreSQL configuration for demos
-- Runs once when the container is first initialized.

-- Enable pg_stat_statements extension (query statistics)
CREATE EXTENSION IF NOT EXISTS pg_stat_statements;

-- Reduce deadlock timeout for faster demo
-- (default is 1s; 200ms makes deadlock demo faster)
-- Set at container level via postgres command args.

-- Create shard1 schema for sharding demo
CREATE SCHEMA IF NOT EXISTS shard1;

-- Grant permissions
GRANT ALL ON SCHEMA shard1 TO demo;
GRANT ALL ON SCHEMA public TO demo;

-- Replicate tables into shard1 schema for sharding demo
-- These will be created by Flyway on the public schema;
-- shard1 gets copies for the sharding simulation.
-- (In production these would be separate DB instances.)
