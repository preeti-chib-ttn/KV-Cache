-- ============================================================
-- Schema: kv_store
-- ============================================================
-- Design decisions:
--   1. `kv_key` is VARCHAR(512) — keys can be paths/namespaced strings
--   2. `kv_value` is MEDIUMTEXT — supports up to 16MB values
--   3. PRIMARY KEY on `kv_key` — clustered index, O(log n) GET/PUT/DEL
--      WHY: InnoDB stores rows in PK order; lookups by key are fastest
--   4. `expires_at` index — TTL cleanup worker queries only expired rows
--      WHY: without this index, cleanup does a full table scan every tick
--   5. No surrogate auto-increment PK — the key IS the identity
--      WHY: avoids a secondary index lookup on every GET (covering index)
-- ============================================================

CREATE TABLE IF NOT EXISTS kv_store (
    kv_key      VARCHAR(512)    NOT NULL,
    kv_value    MEDIUMTEXT      NOT NULL,
    created_at  BIGINT          NOT NULL,   -- epoch millis, avoids timezone issues
    expires_at  BIGINT          NULL,       -- NULL = no expiry

    PRIMARY KEY (kv_key),

    -- Partial-style index on expires_at for TTL cleanup
    -- Covers: WHERE expires_at IS NOT NULL AND expires_at <= ?
    INDEX idx_expires_at (expires_at)
) ENGINE=InnoDB
  DEFAULT CHARSET=utf8mb4
  ROW_FORMAT=DYNAMIC;   -- DYNAMIC handles large VARCHAR/TEXT without overflow pages
