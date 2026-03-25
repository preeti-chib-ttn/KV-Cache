package com.poc.KV_Cache.service;

import com.poc.KV_Cache.model.KvEntry;
import com.poc.KV_Cache.repository.KvRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
public class KvService {

    private final KvRepository repository;

    public KvService(KvRepository repository) {
        this.repository = repository;
    }

    // ----------------------------------------------------------------
    // GET
    // ----------------------------------------------------------------
    // READ_COMMITTED isolation: avoids dirty reads without the overhead
    // of REPEATABLE_READ (default in MySQL InnoDB).
    // Why not REPEATABLE_READ here: we don't need snapshot consistency
    // for a single-row point lookup — it just adds gap lock overhead.
    // ----------------------------------------------------------------
    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public Optional<String> get(String key) {
        return repository.findByKey(key)
                .filter(e -> !e.isExpired())   // lazy expiry check on read path
                .map(KvEntry::getValue);
    }

    // ----------------------------------------------------------------
    // PUT
    // ----------------------------------------------------------------
    // Default isolation (READ_COMMITTED) is fine for upserts.
    // The ON DUPLICATE KEY UPDATE in the repo handles atomicity at DB level.
    // ----------------------------------------------------------------
    @Transactional
    public void put(String key, String value) {
        long now = System.currentTimeMillis();
        repository.upsert(new KvEntry(key, value, now, null));
    }

    // ----------------------------------------------------------------
    // DEL
    // ----------------------------------------------------------------
    @Transactional
    public boolean delete(String key) {
        return repository.deleteByKey(key) > 0;
    }

    // ----------------------------------------------------------------
    // TTL
    // ----------------------------------------------------------------
    // Why separate TTL operation instead of PUT with TTL param:
    //   - Allows setting/updating TTL on existing keys without touching value
    //   - Avoids rewriting MEDIUMTEXT column (expensive for large values)
    // ----------------------------------------------------------------
    @Transactional
    public boolean setTtl(String key, long ttlSeconds) {
        if (ttlSeconds <= 0) throw new IllegalArgumentException("TTL must be positive");
        long expiresAt = System.currentTimeMillis() + (ttlSeconds * 1000L);
        return repository.setTtl(key, expiresAt) > 0;
    }

    public long count() {
        return repository.count();
    }
}
