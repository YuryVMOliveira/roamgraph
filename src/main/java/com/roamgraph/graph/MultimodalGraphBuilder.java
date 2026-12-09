package com.roamgraph.graph;

import com.roamgraph.model.Location;
import com.roamgraph.model.LocationType;
import com.roamgraph.model.TransportMode;
import com.roamgraph.spatial.SpatialIndex;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builder that constructs an immutable, departure-sorted {@link MultimodalGraph} in CSR format.
 */
public final class MultimodalGraphBuilder {

    private record RawEdge(
            int from,
            int to,
            long departMin,
            long arriveMin,
            long costCents,
            TransportMode mode,
            String carrier
    ) {
    }

    private final List<Location> locations = new ArrayList<>();
    private final Map<String, Integer> codeToId = new HashMap<>();
    private final List<RawEdge> rawEdges = new ArrayList<>();

    public boolean hasLocation(String code) {
        return codeToId.containsKey(code.toLowerCase());
    }

    public Location addLocation(
            String code,
            String name,
            String countryCode,
            double lat,
            double lon,
            LocationType type
    ) {
        String key = code.toLowerCase();
        if (codeToId.containsKey(key)) {
            throw new IllegalArgumentException("Duplicate location code: " + code);
        }
        int id = locations.size();
        Location loc = new Location(id, code, name, countryCode.toUpperCase(), lat, lon, type);
        locations.add(loc);
        codeToId.put(key, id);
        return loc;
    }

    public MultimodalGraphBuilder addEdge(
            String fromCode,
            String toCode,
            String departIsoUtc,
            String arriveIsoUtc,
            long costCents,
            TransportMode mode,
            String carrier
    ) {
        long depMin = Instant.parse(departIsoUtc).getEpochSecond() / 60L;
        long arrMin = Instant.parse(arriveIsoUtc).getEpochSecond() / 60L;
        return addEdgeEpochMinutes(fromCode, toCode, depMin, arrMin, costCents, mode, carrier);
    }

    public MultimodalGraphBuilder addEdgeEpochMinutes(
            String fromCode,
            String toCode,
            long departEpochMin,
            long arriveEpochMin,
            long costCents,
            TransportMode mode,
            String carrier
    ) {
        if (arriveEpochMin < departEpochMin) {
            throw new IllegalArgumentException("Arrival cannot precede departure: " + fromCode + " -> " + toCode);
        }
        if (costCents < 0) {
            throw new IllegalArgumentException("Cost cannot be negative");
        }
        int from = requireId(fromCode);
        int to = requireId(toCode);
        rawEdges.add(new RawEdge(from, to, departEpochMin, arriveEpochMin, costCents, mode, carrier));
        return this;
    }

    /**
     * Adds frequent hourly local transfers in both directions over a time horizon
     * (useful for City <-> Local Airport shuttle/train links).
     */
    public MultimodalGraphBuilder addHourlyLocalShuttle(
            String codeA,
            String codeB,
            String firstDepartIsoUtc,
            int count,
            int durationMinutes,
            long costCents,
            String carrier
    ) {
        long startMin = Instant.parse(firstDepartIsoUtc).getEpochSecond() / 60L;
        for (int i = 0; i < count; i++) {
            long dep = startMin + i * 60L;
            addEdgeEpochMinutes(codeA, codeB, dep, dep + durationMinutes, costCents, TransportMode.LOCAL_TRANSFER, carrier);
            addEdgeEpochMinutes(codeB, codeA, dep, dep + durationMinutes, costCents, TransportMode.LOCAL_TRANSFER, carrier);
        }
        return this;
    }

    private int requireId(String code) {
        Integer id = codeToId.get(code.toLowerCase());
        if (id == null) {
            throw new IllegalArgumentException("Unknown location code: " + code);
        }
        return id;
    }

    public MultimodalGraph build() {
        int n = locations.size();
        int e = rawEdges.size();

        List<List<RawEdge>> buckets = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            buckets.add(new ArrayList<>());
        }
        for (RawEdge edge : rawEdges) {
            buckets.get(edge.from()).add(edge);
        }

        Comparator<RawEdge> byDepartThenCost = Comparator
                .comparingLong(RawEdge::departMin)
                .thenComparingLong(RawEdge::costCents);

        int[] rowOffsets = new int[n + 1];
        int[] edgeTarget = new int[e];
        long[] edgeDepartMin = new long[e];
        long[] edgeArriveMin = new long[e];
        long[] edgeCostCents = new long[e];
        byte[] edgeModeOrdinal = new byte[e];
        String[] edgeCarrier = new String[e];

        int cursor = 0;
        for (int u = 0; u < n; u++) {
            rowOffsets[u] = cursor;
            List<RawEdge> out = buckets.get(u);
            out.sort(byDepartThenCost);
            for (RawEdge edge : out) {
                edgeTarget[cursor] = edge.to();
                edgeDepartMin[cursor] = edge.departMin();
                edgeArriveMin[cursor] = edge.arriveMin();
                edgeCostCents[cursor] = edge.costCents();
                edgeModeOrdinal[cursor] = (byte) edge.mode().ordinal();
                edgeCarrier[cursor] = edge.carrier();
                cursor++;
            }
        }
        rowOffsets[n] = cursor;

        Location[] locArray = locations.toArray(Location[]::new);
        SpatialIndex spatialIndex = new SpatialIndex(locations);
        return new MultimodalGraph(
                locArray,
                new HashMap<>(codeToId),
                spatialIndex,
                rowOffsets,
                edgeTarget,
                edgeDepartMin,
                edgeArriveMin,
                edgeCostCents,
                edgeModeOrdinal,
                edgeCarrier
        );
    }
}
