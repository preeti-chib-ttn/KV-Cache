# SQL-Backed KV Store — POC

A performance-focused Key-Value store built on Spring Boot + MySQL using JDBC (not JPA).
The goal is to learn and observe MySQL performance tuning: indexing, query optimization, transactions, locking, and concurrency.

---

## Project Structure

```
src/main/java/com/poc/KV_Cache/
├── KvCacheApplication.java       # Entry point, enables @Scheduled
├── model/
│   └── KvEntry.java              # Plain data model (no JPA)
├── repository/
│   └── KvRepository.java         # All SQL — JDBC only, optimized queries
├── service/
│   └── KvService.java            # Transaction boundaries, business rules
├── controller/
│   └── KvController.java         # HTTP API: GET / PUT / DEL / TTL
├── worker/
│   └── TtlCleanupWorker.java     # Background job, deletes expired keys
└── benchmark/
    └── BenchmarkRunner.java      # Runs on startup, multi-threaded load test

src/main/resources/
├── application.properties        # MySQL + HikariCP config
├── schema.sql                    # MySQL table + index definitions
└── explain_analyze.sql           # Reference queries to run in MySQL Workbench

src/test/
├── java/.../KvCacheApplicationTests.java   # Context load test (uses H2)
└── resources/schema.sql                    # H2-compatible schema for tests
```

---

## Prerequisites

- Java 21
- MySQL 8+ running locally
- No Docker required

### MySQL Setup

```sql
CREATE DATABASE kvstore;
-- Update credentials in application.properties if yours differ from root/root
```

---

## How to Run

```bash
./gradlew bootRun
```

On startup the app will:
1. Run `schema.sql` to create the `kv_store` table (idempotent — uses `CREATE TABLE IF NOT EXISTS`)
2. Start the TTL cleanup worker (fires every 10 seconds)
3. Run the benchmark automatically (seeds 100K rows, then runs GET / PUT / MIXED phases)

To skip the benchmark:
```bash
./gradlew bootRun --args='--benchmark.enabled=false'
```

---

## Code Flow

### Request path (GET as example)

```
HTTP GET /kv/{key}
  └── KvController.get()
        └── KvService.get()                    ← @Transactional(readOnly, READ_COMMITTED)
              └── KvRepository.findByKey()     ← SELECT kv_key, kv_value, created_at, expires_at ...
                    └── KvEntry.isExpired()    ← lazy TTL check in Java (catches keys between cleanup ticks)
                          └── 200 OK { key, value }  or  404 Not Found
```

### PUT flow

```
HTTP PUT /kv/{key}  { "value": "..." }
  └── KvController.put()
        └── KvService.put()                    ← @Transactional
              └── KvRepository.upsert()        ← INSERT ... ON DUPLICATE KEY UPDATE
                                                  (1 round-trip, atomic at DB level)
```

### TTL flow

```
HTTP POST /kv/{key}/ttl  { "ttlSeconds": 60 }
  └── KvController.setTtl()
        └── KvService.setTtl()                 ← validates ttl > 0, computes expiresAt epoch millis
              └── KvRepository.setTtl()        ← UPDATE kv_store SET expires_at = ? WHERE kv_key = ?
                                                  (touches only expires_at, not the value column)
```

### Background TTL cleanup

```
TtlCleanupWorker  (every 10 seconds)
  └── loop:
        └── KvRepository.deleteExpiredBatch(now, 1000)
              ← DELETE ... WHERE expires_at IS NOT NULL AND expires_at <= ? LIMIT 1000
              ← uses idx_expires_at index — NOT a full table scan
        └── break when batch returns < 1000 rows
```

---

## API Reference

| Method | Endpoint | Body | Success | Failure |
|--------|----------|------|---------|---------|
| GET | `/kv/{key}` | — | `200 { "key": "...", "value": "..." }` | `404` |
| PUT | `/kv/{key}` | `{ "value": "..." }` | `200` | `400` if value missing |
| DELETE | `/kv/{key}` | — | `204` | `404` |
| POST | `/kv/{key}/ttl` | `{ "ttlSeconds": 60 }` | `200` | `404` key not found, `400` if ttl missing |

### Quick curl examples

```bash
# PUT
curl -X PUT http://localhost:8080/kv/foo \
  -H "Content-Type: application/json" \
  -d '{"value": "bar"}'

# GET
curl http://localhost:8080/kv/foo
# Expected: {"key":"foo","value":"bar"}

# SET TTL (expires in 30 seconds)
curl -X POST http://localhost:8080/kv/foo/ttl \
  -H "Content-Type: application/json" \
  -d '{"ttlSeconds": 30}'

# Wait 30s, then GET — should return 404
curl http://localhost:8080/kv/foo

# DELETE
curl -X DELETE http://localhost:8080/kv/foo
# Expected: 204 No Content

# DELETE again — key gone
curl -X DELETE http://localhost:8080/kv/foo
# Expected: 404 Not Found
```

---

## What to Observe

### 1. Benchmark output in logs

Look for lines like:
```
[GET]           threads=50 ops=50000 time=3200ms throughput=15625 ops/sec errors=0
[PUT]           threads=50 ops=50000 time=5800ms throughput=8620  ops/sec errors=0
[MIXED(80R/20W)] threads=50 ops=50000 time=4100ms throughput=12195 ops/sec errors=0
```

- `throughput` is your baseline — re-run after tuning to compare
- `errors=0` means no transaction failures or connection pool exhaustion
- If `errors > 0`, check HikariCP pool size vs thread count in `application.properties`

### 2. TTL cleanup in logs

```
TTL cleanup: deleted 3000 expired keys
```

- Only appears when there are expired keys
- If you see this looping rapidly, it means a large burst of TTL keys expired at once — the batching is working correctly

### 3. EXPLAIN ANALYZE (run in MySQL Workbench after seeding)

Open `src/main/resources/explain_analyze.sql` and run each query. Here is what to look for:

**GET by key — expected (good):**
```
-> Index lookup on kv_store using PRIMARY (kv_key='bench-key-42')
   (cost=0.35 rows=1) (actual time=0.05..0.05 rows=1 loops=1)
```

**TTL cleanup — expected (good):**
```
-> Index range scan on kv_store using idx_expires_at
```

**TTL cleanup without index — what bad looks like:**
```
-> Table scan on kv_store  (cost=10234.00 rows=100000)
```
Drop the index (`DROP INDEX idx_expires_at ON kv_store`) and re-run to see this yourself, then recreate it.

### 4. Lock monitoring during benchmark

While the benchmark is running, open a second MySQL session and run:

```sql
-- See active row locks
SELECT * FROM performance_schema.data_locks;

-- See active transactions
SELECT * FROM information_schema.INNODB_TRX;
```

- During PUT-heavy phases you will see row-level locks on `kv_store`
- You should NOT see table-level locks — if you do, it means a query is doing a full scan and escalating

---

## What is Expected vs What is Not

### Expected

| Scenario | Expected behaviour |
|----------|--------------------|
| GET existing key | `200` with value, PK index used |
| GET expired key | `404` — lazy check in `KvService.get()` catches it before DB returns |
| GET missing key | `404` |
| PUT new key | `200`, row inserted |
| PUT existing key | `200`, row updated in-place (upsert, 1 round-trip) |
| DELETE existing key | `204` |
| Delete missing key | `404` |
| TTL on existing key | `200`, `expires_at` updated without touching `kv_value` |
| TTL on missing key | `404` |
| TTL = 0 or negative | `400` — rejected in `KvService.setTtl()` before hitting DB |
| Expired key auto-deleted | Within ~10s of expiry by `TtlCleanupWorker` |
| Benchmark errors=0 | Normal — pool size (50) matches thread count (50) |

### Not Expected (things that should not happen)

| Scenario | Why it should not happen |
|----------|--------------------------|
| Full table scan on GET | `kv_key` is the PRIMARY KEY — always a clustered index lookup |
| Full table scan on TTL cleanup | `idx_expires_at` covers the `WHERE expires_at <= ?` clause |
| Table-level lock during cleanup | `LIMIT 1000` batching keeps deletes short, row-level locks only |
| Dirty reads on GET | `READ_COMMITTED` isolation prevents reading uncommitted writes |
| Double round-trip on PUT | `ON DUPLICATE KEY UPDATE` handles insert+update atomically in 1 query |
| Large value rewrite on TTL update | `setTtl()` only updates `expires_at` column, never touches `kv_value` |
| Context load failure in tests | H2 in-memory DB + test-scoped `schema.sql` handles this without MySQL |

---

## Schema Design Summary

```sql
CREATE TABLE kv_store (
    kv_key     VARCHAR(512) NOT NULL,   -- clustered PK, O(log n) lookups
    kv_value   MEDIUMTEXT   NOT NULL,   -- up to 16MB per value
    created_at BIGINT       NOT NULL,   -- epoch millis, no timezone issues
    expires_at BIGINT       NULL,       -- NULL = no expiry

    PRIMARY KEY (kv_key),               -- clustered index, fastest GET path
    INDEX idx_expires_at (expires_at)   -- range scan for TTL cleanup worker
)
```

Key decisions:
- No surrogate auto-increment ID — `kv_key` is the identity, eliminates secondary index lookup on every GET
- `BIGINT` for timestamps — avoids MySQL timezone conversion overhead vs `DATETIME`
- `MEDIUMTEXT` over `TEXT` — TEXT is 64KB max, MEDIUMTEXT is 16MB
- `ROW_FORMAT=DYNAMIC` — prevents InnoDB overflow pages for large VARCHAR/TEXT columns

---

## HikariCP Pool Tuning

Configured in `application.properties`:

```properties
spring.datasource.hikari.maximum-pool-size=50   # matches benchmark thread count
spring.datasource.hikari.minimum-idle=10
spring.datasource.hikari.connection-timeout=3000 # fail fast if pool exhausted
```

The formula used: `pool size = (CPU cores × 2) + spindle count`
For a 4-core machine with SSD: `(4 × 2) + 1 = 9` minimum, 50 for high concurrency POC.

If you see `connection-timeout` errors in logs, increase `maximum-pool-size` or reduce `THREAD_COUNT` in `BenchmarkRunner`.
