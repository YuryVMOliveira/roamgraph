package com.roamgraph.engine;

import java.time.Instant;

/**
 * Search constraints and transfer safety parameters for {@link ParetoRouter}.
 */
public record SearchOptions(
        long earliestDepartEpochMin,
        long latestDepartEpochMin,
        long latestArriveEpochMin,
        int maxLegs,
        long maxGroundMinutes,
        long maxLayoverMinutes,
        long minAirportTransferMinutes,
        long minGroundTransferMinutes,
        long maxCostCents,
        int maxResultsPerDestination
) {
    public static Builder builder(String earliestDepartIsoUtc, String latestDepartIsoUtc) {
        return new Builder(
                Instant.parse(earliestDepartIsoUtc).getEpochSecond() / 60L,
                Instant.parse(latestDepartIsoUtc).getEpochSecond() / 60L
        );
    }

    public static final class Builder {
        private final long earliestDepartEpochMin;
        private final long latestDepartEpochMin;
        private long latestArriveEpochMin;
        private int maxLegs = 4;
        private long maxGroundMinutes = 480;          // 8h max ground travel
        private long maxLayoverMinutes = 720;         // 12h max waiting at transfer hub
        private long minAirportTransferMinutes = 120; // 2h safety buffer for self-transfer involving a flight
        private long minGroundTransferMinutes = 30;   // 30m buffer between ground legs
        private long maxCostCents = Long.MAX_VALUE;
        private int maxResultsPerDestination = 5;

        private Builder(long earliestDepartEpochMin, long latestDepartEpochMin) {
            this.earliestDepartEpochMin = earliestDepartEpochMin;
            this.latestDepartEpochMin = latestDepartEpochMin;
            this.latestArriveEpochMin = latestDepartEpochMin + 24L * 60L;
        }

        public Builder latestArrive(String latestArriveIsoUtc) {
            this.latestArriveEpochMin = Instant.parse(latestArriveIsoUtc).getEpochSecond() / 60L;
            return this;
        }

        public Builder maxLegs(int maxLegs) {
            this.maxLegs = maxLegs;
            return this;
        }

        public Builder maxGroundMinutes(long maxGroundMinutes) {
            this.maxGroundMinutes = maxGroundMinutes;
            return this;
        }

        public Builder maxLayoverMinutes(long maxLayoverMinutes) {
            this.maxLayoverMinutes = maxLayoverMinutes;
            return this;
        }

        public Builder minAirportTransferMinutes(long minAirportTransferMinutes) {
            this.minAirportTransferMinutes = minAirportTransferMinutes;
            return this;
        }

        public Builder minGroundTransferMinutes(long minGroundTransferMinutes) {
            this.minGroundTransferMinutes = minGroundTransferMinutes;
            return this;
        }

        public Builder maxCostCents(long maxCostCents) {
            this.maxCostCents = maxCostCents;
            return this;
        }

        public Builder maxResultsPerDestination(int maxResultsPerDestination) {
            this.maxResultsPerDestination = maxResultsPerDestination;
            return this;
        }

        public SearchOptions build() {
            return new SearchOptions(
                    earliestDepartEpochMin,
                    latestDepartEpochMin,
                    latestArriveEpochMin,
                    maxLegs,
                    maxGroundMinutes,
                    maxLayoverMinutes,
                    minAirportTransferMinutes,
                    minGroundTransferMinutes,
                    maxCostCents,
                    maxResultsPerDestination
            );
        }
    }
}
