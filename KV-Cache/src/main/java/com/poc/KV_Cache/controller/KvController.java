package com.poc.KV_Cache.controller;

import com.poc.KV_Cache.service.KvService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/kv")
public class KvController {

    private final KvService service;

    public KvController(KvService service) {
        this.service = service;
    }

    // GET /kv/{key}
    @GetMapping("/{key}")
    public ResponseEntity<Map<String, String>> get(@PathVariable String key) {
        return service.get(key)
                .map(v -> ResponseEntity.ok(Map.of("key", key, "value", v)))
                .orElse(ResponseEntity.notFound().build());
    }

    // PUT /kv/{key}   body: { "value": "..." }
    @PutMapping("/{key}")
    public ResponseEntity<Void> put(@PathVariable String key,
                                    @RequestBody Map<String, String> body) {
        String value = body.get("value");
        if (value == null) return ResponseEntity.badRequest().build();
        service.put(key, value);
        return ResponseEntity.ok().build();
    }

    // DELETE /kv/{key}
    @DeleteMapping("/{key}")
    public ResponseEntity<Void> delete(@PathVariable String key) {
        return service.delete(key)
                ? ResponseEntity.noContent().build()
                : ResponseEntity.notFound().build();
    }

    // POST /kv/{key}/ttl   body: { "ttlSeconds": 60 }
    // Why POST not PUT: TTL is a side-effect operation, not a full resource replacement
    @PostMapping("/{key}/ttl")
    public ResponseEntity<Void> setTtl(@PathVariable String key,
                                       @RequestBody Map<String, Long> body) {
        Long ttl = body.get("ttlSeconds");
        if (ttl == null) return ResponseEntity.badRequest().build();
        return service.setTtl(key, ttl)
                ? ResponseEntity.ok().build()
                : ResponseEntity.notFound().build();
    }
}
