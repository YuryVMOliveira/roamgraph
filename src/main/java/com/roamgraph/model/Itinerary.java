package com.roamgraph.model;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Represents a single Pareto-optimal multimodal itinerary and its component legs.
 */
public record Itinerary(
        List<Leg> legs,
        long totalCostCents,
        long totalDurationMinutes,
        long departureEpochMin,
        long arrivalEpochMin,
        int flightLegsCount,
        long groundDurationMinutes,
        long minTransferBufferMinutes
) {
    private static final DateTimeFormatter UTC_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC);

    /**
     * Single scheduled leg inside an itinerary.
     */
    public record Leg(
            Location from,
            Location to,
            TransportMode mode,
            String carrier,
            long departEpochMin,
            long arriveEpochMin,
            long costCents
    ) {
        public long durationMinutes() {
            return arriveEpochMin - departEpochMin;
        }

        public String formattedSchedule() {
            String dep = UTC_FMT.format(Instant.ofEpochSecond(departEpochMin * 60));
            String arr = UTC_FMT.format(Instant.ofEpochSecond(arriveEpochMin * 60));
            return dep + "Z -> " + arr + "Z";
        }
    }

    public Location origin() {
        return legs.getFirst().from();
    }

    public Location destination() {
        return legs.getLast().to();
    }

    public double totalCostBrl() {
        return totalCostCents / 100.0;
    }
}
