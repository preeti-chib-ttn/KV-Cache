package com.poc.KV_Cache.benchmark;

import com.poc.KV_Cache.model.KvEntry;
import com.poc.KV_Cache.repository.KvRepository;
import com.poc.KV_Cache.service.KvService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class BenchmarkRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BenchmarkRunner.class);

    private static final int SEED_COUNT    = 100_000;  // rows to pre-seed
    private static final int THREAD_COUNT  = 50;       // concurrent threads
    private static final int OPS_PER_THREAD = 1_000;  // ops each thread performs

    // false during tests (set via TestPropertySource), true by default
    @Value("${benchmark.enabled:true}")
    private boolean enabled;

    private final KvRepository repository;
    private final KvService service;

    public BenchmarkRunner(KvRepository repository, KvService service) {
        this.repository = repository;
        this.service = service;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!enabled) {
            log.info("Benchmark skipped (benchmark.enabled=false)");
            return;
        }

        log.info("=== Benchmark Start ===");

        // Phase 1: Seed 100K rows via bulk insert
        log.info("Seeding {} rows...", SEED_COUNT);
        long seedStart = System.currentTimeMillis();
        seedData(SEED_COUNT);
        log.info("Seed complete in {}ms | total rows: {}", System.currentTimeMillis() - seedStart, repository.count());

        // Phase 2: Concurrent GET benchmark
        runBenchmark("GET", () -> {
            String key = "bench-key-" + ThreadLocalRandom.current().nextInt(SEED_COUNT);
            service.get(key);
        });

        // Phase 3: Concurrent PUT benchmark
        runBenchmark("PUT", () -> {
            String key = "bench-key-" + ThreadLocalRandom.current().nextInt(SEED_COUNT);
            service.put(key, "value-" + UUID.randomUUID());
        });

        // Phase 4: Mixed GET/PUT (80/20 read-heavy — realistic workload)
        runBenchmark("MIXED(80R/20W)", () -> {
            int r = ThreadLocalRandom.current().nextInt(100);
            String key = "bench-key-" + ThreadLocalRandom.current().nextInt(SEED_COUNT);
            if (r < 80) service.get(key);
            else        service.put(key, "v-" + r);
        });

        log.info("=== Benchmark End ===");
    }

    private void runBenchmark(String name, Runnable op) throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(THREAD_COUNT);
        AtomicLong errors = new AtomicLong();
        CountDownLatch latch = new CountDownLatch(THREAD_COUNT);

        long start = System.currentTimeMillis();

        for (int t = 0; t < THREAD_COUNT; t++) {
            pool.submit(() -> {
                try {
                    for (int i = 0; i < OPS_PER_THREAD; i++) {
                        try { op.run(); }
                        catch (Exception e) { errors.incrementAndGet(); }
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        latch.await();
        pool.shutdown();

        long elapsed = System.currentTimeMillis() - start;
        long totalOps = (long) THREAD_COUNT * OPS_PER_THREAD;
        long throughput = totalOps * 1000 / elapsed;

        log.info("[{}] threads={} ops={} time={}ms throughput={} ops/sec errors={}",
                name, THREAD_COUNT, totalOps, elapsed, throughput, errors.get());
    }

    private void seedData(int count) {
        long now = System.currentTimeMillis();
        int batchSize = 5000;
        List<KvEntry> batch = new ArrayList<>(batchSize);

        for (int i = 0; i < count; i++) {
            batch.add(new KvEntry("bench-key-" + i, "bench-value-" + i, now, null));
            if (batch.size() == batchSize) {
                repository.bulkInsert(batch);
                batch.clear();
            }
        }
        if (!batch.isEmpty()) repository.bulkInsert(batch);
    }
}
