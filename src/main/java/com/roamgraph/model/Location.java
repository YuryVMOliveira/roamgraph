package com.roamgraph.model;

/**
 * Immutable geographic location indexed by the graph and spatial KD-Tree.
 *
 * @param id          dense node index in [0, N-1] used for O(1) CSR array lookups
 * @param code        canonical identifier (IATA code for airports, e.g. "WRO", or city slug e.g. "wroclaw")
 * @param name        human-readable display name
 * @param countryCode ISO-3166 alpha-2 country code (e.g. "PL", "DE", "FR", "CL")
 * @param lat         latitude in decimal degrees
 * @param lon         longitude in decimal degrees
 * @param type        node category (CITY, AIRPORT, GROUND_HUB)
 */
public record Location(
        int id,
        String code,
        String name,
        String countryCode,
        double lat,
        double lon,
        LocationType type
) {
}
