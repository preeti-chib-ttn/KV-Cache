-- ============================================================
-- EXPLAIN ANALYZE Reference Queries
-- Run these in MySQL Workbench or CLI after seeding data
-- ============================================================

-- -------------------------------------------------------
-- 1. GET by key — should use PRIMARY KEY (clustered index)
-- -------------------------------------------------------
EXPLAIN ANALYZE
SELECT kv_key, kv_value, created_at, expires_at
FROM kv_store
WHERE kv_key = 'bench-key-42';

-- Expected output:
--   -> Rows fetched before execution  (cost=1.00 rows=1)
--   -> Index lookup on kv_store using PRIMARY (kv_key='bench-key-42')
--      (cost=0.35 rows=1) (actual time=0.05..0.05 rows=1 loops=1)


-- -------------------------------------------------------
-- 2. BAD: SELECT * — fetches MEDIUMTEXT even when not needed
-- -------------------------------------------------------
EXPLAIN ANALYZE
SELECT * FROM kv_store WHERE kv_key = 'bench-key-42';
-- Same plan but transfers more data per row — visible in actual time


-- -------------------------------------------------------
-- 3. TTL cleanup — should use idx_expires_at index
-- -------------------------------------------------------
EXPLAIN ANALYZE
DELETE FROM kv_store
WHERE expires_at IS NOT NULL AND expires_at <= UNIX_TIMESTAMP() * 1000
LIMIT 1000;

-- Expected: index range scan on idx_expires_at, NOT full table scan
-- If you see "Full table scan" here, the index is missing or not used


-- -------------------------------------------------------
-- 4. BAD: TTL cleanup WITHOUT index (drop index to test)
-- -------------------------------------------------------
-- DROP INDEX idx_expires_at ON kv_store;
EXPLAIN ANALYZE
DELETE FROM kv_store WHERE expires_at <= UNIX_TIMESTAMP() * 1000 LIMIT 1000;
-- Expected: Full table scan — type=ALL, rows=N (entire table)
-- Re-create: CREATE INDEX idx_expires_at ON kv_store (expires_at);


-- -------------------------------------------------------
-- 5. Count — fast with PK, no secondary index needed
-- -------------------------------------------------------
EXPLAIN ANALYZE
SELECT COUNT(kv_key) FROM kv_store;
-- InnoDB uses the smallest index for COUNT; PK is used here


-- -------------------------------------------------------
-- 6. Check index usage on the table
-- -------------------------------------------------------
SHOW INDEX FROM kv_store;

-- -------------------------------------------------------
-- 7. InnoDB lock monitoring (run during concurrent benchmark)
-- -------------------------------------------------------
SELECT * FROM performance_schema.data_locks;
SELECT * FROM information_schema.INNODB_TRX;
