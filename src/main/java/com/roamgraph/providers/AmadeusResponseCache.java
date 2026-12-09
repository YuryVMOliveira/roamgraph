package com.roamgraph.providers;

import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class AmadeusResponseCache {

    private record Entry(List<AmadeusFlightProvider.FlightOffer> offers, long expiresAtMillis) {
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Clock clock;
    private final Duration ttl;
    private final int maxEntries;

    public AmadeusResponseCache(Duration ttl, int maxEntries) {
        this(Clock.systemUTC(), ttl, maxEntries);
    }

    public AmadeusResponseCache(Clock clock, Duration ttl, int maxEntries) {
        this.clock = clock;
        this.ttl = ttl;
        this.maxEntries = maxEntries;
    }

    public synchronized Optional<List<AmadeusFlightProvider.FlightOffer>> get(
            String origin,
            String destination,
            String departureDate
    ) {
        String key = key(origin, destination, departureDate);
        Entry entry = entries.get(key);
        if (entry == null) return Optional.empty();
        if (entry.expiresAtMillis <= clock.millis()) {
            entries.remove(key);
            return Optional.empty();
        }
        return Optional.of(List.copyOf(entry.offers()));
    }

    public synchronized void put(
            String origin,
            String destination,
            String departureDate,
            List<AmadeusFlightProvider.FlightOffer> offers
    ) {
        if (offers == null || offers.isEmpty()) return;
        String key = key(origin, destination, departureDate);
        entries.remove(key);
        entries.put(key, new Entry(List.copyOf(offers), clock.millis() + ttl.toMillis()));
        while (entries.size() > maxEntries) {
            var first = entries.keySet().iterator();
            if (!first.hasNext()) break;
            entries.remove(first.next());
        }
    }

    public synchronized void clear() {
        entries.clear();
    }

    public synchronized int size() {
        evictExpired();
        return entries.size();
    }

    private void evictExpired() {
        long now = clock.millis();
        entries.entrySet().removeIf(entry -> entry.getValue().expiresAtMillis <= now);
    }

    private static String key(String origin, String destination, String departureDate) {
        return origin.toUpperCase() + "|" + destination.toUpperCase() + "|" + departureDate;
    }
}
