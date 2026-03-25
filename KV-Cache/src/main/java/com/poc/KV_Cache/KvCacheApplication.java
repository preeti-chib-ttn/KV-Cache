package com.poc.KV_Cache;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling  // required for TtlCleanupWorker @Scheduled to fire
public class KvCacheApplication {

    public static void main(String[] args) {
        SpringApplication.run(KvCacheApplication.class, args);
    }
}
