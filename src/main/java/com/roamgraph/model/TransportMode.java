package com.roamgraph.model;

/**
 * Mode of transportation for a scheduled graph edge.
 */
public enum TransportMode {
    FLIGHT,
    BUS,
    TRAIN,
    /**
     * Local transfer between a city center and its local airport/station or estimated last-mile link.
     */
    LOCAL_TRANSFER;

    public boolean isGround() {
        return this != FLIGHT;
    }
}
