package com.poc.KV_Cache.repository;

import com.poc.KV_Cache.model.KvEntry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class KvRepository {

    private final JdbcTemplate jdbc;

    // RowMapper defined once — reused across queries, avoids lambda allocation per call
    private static final RowMapper<KvEntry> ROW_MAPPER = (rs, rowNum) -> new KvEntry(
            rs.getString("kv_key"),
            rs.getString("kv_value"),
            rs.getLong("created_at"),
            rs.getObject("expires_at", Long.class)
    );

    public KvRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ----------------------------------------------------------------
    // GET
    // ----------------------------------------------------------------
    // BAD:  SELECT * FROM kv_store WHERE kv_key = ?
    //       Fetches all columns including large MEDIUMTEXT even if unused.
    //
    // GOOD: Select only what you need. PK lookup = single B-tree traversal.
    // ----------------------------------------------------------------
    public Optional<KvEntry> findByKey(String key) {
        String sql = "SELECT kv_key, kv_value, created_at, expires_at FROM kv_store WHERE kv_key = ?";
        List<KvEntry> results = jdbc.query(sql, ROW_MAPPER, key);
        return results.stream().findFirst();
    }

    // ----------------------------------------------------------------
    // PUT (upsert)
    // ----------------------------------------------------------------
    // INSERT ... ON DUPLICATE KEY UPDATE avoids a separate SELECT + INSERT round-trip.
    // Why: reduces 2 network calls to 1; InnoDB handles the conflict atomically.
    // ----------------------------------------------------------------
    public void upsert(KvEntry entry) {
        String sql = """
                INSERT INTO kv_store (kv_key, kv_value, created_at, expires_at)
                VALUES (?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                    kv_value   = VALUES(kv_value),
                    created_at = VALUES(created_at),
                    expires_at = VALUES(expires_at)
                """;
        jdbc.update(sql, entry.getKey(), entry.getValue(), entry.getCreatedAt(), entry.getExpiresAt());
    }

    // ----------------------------------------------------------------
    // DEL
    // ----------------------------------------------------------------
    // Returns rows affected so service can distinguish "found" vs "not found".
    // ----------------------------------------------------------------
    public int deleteByKey(String key) {
        return jdbc.update("DELETE FROM kv_store WHERE kv_key = ?", key);
    }

    // ----------------------------------------------------------------
    // SET TTL — only updates expires_at, not the value
    // ----------------------------------------------------------------
    // BAD:  fetch the row, modify in Java, re-save entire row
    //       → 2 round-trips + rewrites MEDIUMTEXT unnecessarily
    //
    // GOOD: targeted UPDATE on a single indexed column
    // ----------------------------------------------------------------
    public int setTtl(String key, long expiresAt) {
        return jdbc.update(
                "UPDATE kv_store SET expires_at = ? WHERE kv_key = ?",
                expiresAt, key
        );
    }

    // ----------------------------------------------------------------
    // TTL Cleanup — called by background worker
    // ----------------------------------------------------------------
    // BAD:  DELETE FROM kv_store WHERE expires_at <= ?
    //       Without the idx_expires_at index this is a full table scan.
    //       With 1M+ rows this kills throughput.
    //
    // GOOD: index on expires_at + LIMIT to batch deletes.
    //       Why LIMIT: large deletes hold row locks for too long,
    //       causing lock contention on concurrent GET/PUT operations.
    // ----------------------------------------------------------------
    public int deleteExpiredBatch(long now, int batchSize) {
        return jdbc.update(
                "DELETE FROM kv_store WHERE expires_at IS NOT NULL AND expires_at <= ? LIMIT ?",
                now, batchSize
        );
    }

    // ----------------------------------------------------------------
    // Count — used by benchmark to verify writes
    // ----------------------------------------------------------------
    public long count() {
        Long result = jdbc.queryForObject("SELECT COUNT(kv_key) FROM kv_store", Long.class);
        return result != null ? result : 0L;
    }

    // ----------------------------------------------------------------
    // Bulk insert for benchmark seeding — uses batch update for efficiency
    // ----------------------------------------------------------------
    public void bulkInsert(List<KvEntry> entries) {
        String sql = """
                INSERT IGNORE INTO kv_store (kv_key, kv_value, created_at, expires_at)
                VALUES (?, ?, ?, ?)
                """;
        jdbc.batchUpdate(sql, entries, entries.size(), (ps, entry) -> {
            ps.setString(1, entry.getKey());
            ps.setString(2, entry.getValue());
            ps.setLong(3, entry.getCreatedAt());
            ps.setObject(4, entry.getExpiresAt());
        });
    }
}
