package com.roamgraph.api;

import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

public final class ResponseCache {

    private record Entry(String body, long expiresAtMillis) {
    }

    public record Stats(long hits, long misses, long size) {
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Clock clock;
    private final Duration ttl;
    private final int maxEntries;
    private long hits;
    private long misses;

    public ResponseCache(Duration ttl, int maxEntries) {
        this(Clock.systemUTC(), ttl, maxEntries);
    }

    public ResponseCache(Clock clock, Duration ttl, int maxEntries) {
        this.clock = clock;
        this.ttl = ttl;
        this.maxEntries = maxEntries;
    }

    public synchronized Optional<String> get(String key) {
        Entry entry = entries.get(key);
        if (entry == null) {
            misses++;
            return Optional.empty();
        }
        if (entry.expiresAtMillis <= clock.millis()) {
            entries.remove(key);
            misses++;
            return Optional.empty();
        }
        hits++;
        return Optional.of(entry.body());
    }

    public synchronized void put(String key, String body) {
        evictExpired();
        entries.remove(key);
        entries.put(key, new Entry(body, clock.millis() + ttl.toMillis()));
        while (entries.size() > maxEntries) {
            var first = entries.keySet().iterator();
            if (first.hasNext()) {
                entries.remove(first.next());
            } else {
                break;
            }
        }
    }

    public synchronized Stats stats() {
        evictExpired();
        return new Stats(hits, misses, entries.size());
    }

    public synchronized void clear() {
        entries.clear();
        hits = 0;
        misses = 0;
    }

    private void evictExpired() {
        long now = clock.millis();
        entries.entrySet().removeIf(entry -> entry.getValue().expiresAtMillis <= now);
    }
}
