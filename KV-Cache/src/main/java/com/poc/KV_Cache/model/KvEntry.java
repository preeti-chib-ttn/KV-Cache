package com.poc.KV_Cache.model;

// Plain model — no JPA annotations intentionally.
// JPA adds reflection overhead on every read; JDBC maps rows manually.
public class KvEntry {

    private final String key;
    private final String value;
    private final long createdAt;
    private final Long expiresAt; // null = no TTL

    public KvEntry(String key, String value, long createdAt, Long expiresAt) {
        this.key = key;
        this.value = value;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public String getKey()       { return key; }
    public String getValue()     { return value; }
    public long getCreatedAt()   { return createdAt; }
    public Long getExpiresAt()   { return expiresAt; }

    public boolean isExpired() {
        return expiresAt != null && expiresAt <= System.currentTimeMillis();
    }
}
