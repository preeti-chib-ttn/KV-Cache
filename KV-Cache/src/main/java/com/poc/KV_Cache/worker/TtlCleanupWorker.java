package com.poc.KV_Cache.worker;

import com.poc.KV_Cache.repository.KvRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class TtlCleanupWorker {

    private static final Logger log = LoggerFactory.getLogger(TtlCleanupWorker.class);

    private final KvRepository repository;

    // Batch size: delete 1000 rows per tick to avoid long-running transactions
    // Why: large deletes hold row locks, blocking concurrent GET/PUT operations.
    // Trade-off: smaller batches = more frequent cleanup ticks, but less contention.
    private static final int BATCH_SIZE = 1000;

    public TtlCleanupWorker(KvRepository repository) {
        this.repository = repository;
    }

    // ----------------------------------------------------------------
    // Runs every 10 seconds
    // ----------------------------------------------------------------
    // Why not every second: cleanup is not latency-critical; expired keys
    // are also lazily filtered on GET. This reduces DB load.
    //
    // Why not every minute: with high write throughput, expired keys
    // accumulate fast; 10s is a good balance.
    // ----------------------------------------------------------------
    @Scheduled(fixedRate = 10_000)
    public void cleanupExpiredKeys() {
        long now = System.currentTimeMillis();
        int deleted = 0;

        // Loop until no more expired rows in this batch window
        // Why loop: if there are 10K expired rows, we delete 1K per iteration
        // to avoid a single massive DELETE that locks the table.
        while (true) {
            int batchDeleted = repository.deleteExpiredBatch(now, BATCH_SIZE);
            deleted += batchDeleted;
            if (batchDeleted < BATCH_SIZE) break;  // no more expired rows
        }

        if (deleted > 0) {
            log.info("TTL cleanup: deleted {} expired keys", deleted);
        }
    }
}
