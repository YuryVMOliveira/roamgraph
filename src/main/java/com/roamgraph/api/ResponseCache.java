package com.roamgraph.api;

import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class ResponseCache {

    private record Entry(String body, long expiresAtMillis) {
    }

    public record Stats(long hits, long misses, long size) {
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Clock clock;
    private final Duration ttl;
    private final int maxEntries;
    private final Path cacheFile;
    private long hits;
    private long misses;

    public ResponseCache(Duration ttl, int maxEntries) {
        this(Clock.systemUTC(), ttl, maxEntries, null);
    }

    public ResponseCache(Duration ttl, int maxEntries, Path cacheFile) {
        this(Clock.systemUTC(), ttl, maxEntries, cacheFile);
    }

    public ResponseCache(Clock clock, Duration ttl, int maxEntries) {
        this(clock, ttl, maxEntries, null);
    }

    public ResponseCache(Clock clock, Duration ttl, int maxEntries, Path cacheFile) {
        this.clock = clock;
        this.ttl = ttl;
        this.maxEntries = maxEntries;
        this.cacheFile = cacheFile;
        loadFromDisk();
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
        saveToDisk();
    }

    public synchronized Stats stats() {
        evictExpired();
        return new Stats(hits, misses, entries.size());
    }

    public synchronized void clear() {
        entries.clear();
        hits = 0;
        misses = 0;
        saveToDisk();
    }

    private void loadFromDisk() {
        if (cacheFile == null || !Files.isRegularFile(cacheFile)) return;
        try {
            String data = Files.readString(cacheFile, StandardCharsets.UTF_8);
            for (String line : data.split("\\n")) {
                int separator = line.indexOf('\u001f');
                if (separator <= 0) continue;
                String key = line.substring(0, separator);
                int expirySeparator = line.indexOf('\u001e', separator + 1);
                if (expirySeparator <= separator + 1) continue;
                long expiresAt = Long.parseLong(line.substring(separator + 1, expirySeparator));
                String body = line.substring(expirySeparator + 1);
                if (expiresAt > clock.millis()) entries.put(key, new Entry(body, expiresAt));
                while (entries.size() > maxEntries) {
                    var first = entries.keySet().iterator();
                    if (first.hasNext()) entries.remove(first.next());
                    else break;
                }
            }
        } catch (Exception e) {
            entries.clear();
        }
    }

    private void saveToDisk() {
        if (cacheFile == null) return;
        try {
            Files.createDirectories(cacheFile.toAbsolutePath().getParent());
            StringBuilder data = new StringBuilder();
            evictExpired();
            for (var entry : entries.entrySet()) {
                data.append(entry.getKey())
                        .append('\u001f')
                        .append(entry.getValue().expiresAtMillis)
                        .append('\u001e')
                        .append(entry.getValue().body().replace("\n", " ").replace("\r", " "))
                        .append('\n');
            }
            Files.writeString(cacheFile, data.toString(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            // Cache persistence is optional; keep in-memory behavior on I/O failures.
        }
    }

    private void evictExpired() {
        long now = clock.millis();
        entries.entrySet().removeIf(entry -> entry.getValue().expiresAtMillis <= now);
    }
}
