-- H2-compatible schema for tests
CREATE TABLE IF NOT EXISTS kv_store (
    kv_key      VARCHAR(512)    NOT NULL,
    kv_value    MEDIUMTEXT      NOT NULL,
    created_at  BIGINT          NOT NULL,
    expires_at  BIGINT          NULL,
    PRIMARY KEY (kv_key)
);

CREATE INDEX IF NOT EXISTS idx_expires_at ON kv_store (expires_at);
