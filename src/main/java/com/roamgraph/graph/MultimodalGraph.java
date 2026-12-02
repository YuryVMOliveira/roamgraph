package com.roamgraph.graph;

import com.roamgraph.model.Location;
import com.roamgraph.model.TransportMode;
import com.roamgraph.spatial.SpatialIndex;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;

/**
 * Cache-friendly Compressed Sparse Row (CSR) time-dependent multimodal graph.
 *
 * <p>Outgoing edges for each node {@code u} occupy a contiguous slice
 * {@code [rowOffsets[u], rowOffsets[u + 1])} sorted by departure time ascending.
 * This enables O(log deg(u)) binary search to skip missed departures and sequential
 * primitive-array scans in the Pareto search loop.
 */
public final class MultimodalGraph {
    private final Location[] locations;
    private final Map<String, Integer> codeToId;
    private final SpatialIndex spatialIndex;

    // CSR primitive arrays
    private final int[] rowOffsets;
    private final int[] edgeTarget;
    private final long[] edgeDepartMin;
    private final long[] edgeArriveMin;
    private final long[] edgeCostCents;
    private final byte[] edgeModeOrdinal;
    private final String[] edgeCarrier;

    MultimodalGraph(
            Location[] locations,
            Map<String, Integer> codeToId,
            SpatialIndex spatialIndex,
            int[] rowOffsets,
            int[] edgeTarget,
            long[] edgeDepartMin,
            long[] edgeArriveMin,
            long[] edgeCostCents,
            byte[] edgeModeOrdinal,
            String[] edgeCarrier
    ) {
        this.locations = locations;
        this.codeToId = Collections.unmodifiableMap(codeToId);
        this.spatialIndex = spatialIndex;
        this.rowOffsets = rowOffsets;
        this.edgeTarget = edgeTarget;
        this.edgeDepartMin = edgeDepartMin;
        this.edgeArriveMin = edgeArriveMin;
        this.edgeCostCents = edgeCostCents;
        this.edgeModeOrdinal = edgeModeOrdinal;
        this.edgeCarrier = edgeCarrier;
    }

    public int nodeCount() {
        return locations.length;
    }

    public int edgeCount() {
        return edgeTarget.length;
    }

    public Location location(int id) {
        return locations[id];
    }

    public Optional<Location> findByCode(String code) {
        Integer id = codeToId.get(code.toLowerCase());
        return id == null ? Optional.empty() : Optional.of(locations[id]);
    }

    public int requireId(String code) {
        Integer id = codeToId.get(code.toLowerCase());
        if (id == null) {
            throw new IllegalArgumentException("Unknown location code: " + code);
        }
        return id;
    }

    public SpatialIndex spatialIndex() {
        return spatialIndex;
    }

    public int edgeStart(int nodeId) {
        return rowOffsets[nodeId];
    }

    public int edgeEnd(int nodeId) {
        return rowOffsets[nodeId + 1];
    }

    /**
     * Binary search for the first outgoing edge from {@code nodeId} departing at or after {@code minDepartEpochMin}.
     */
    public int firstEdgeAtOrAfter(int nodeId, long minDepartEpochMin) {
        int lo = rowOffsets[nodeId];
        int hi = rowOffsets[nodeId + 1];
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (edgeDepartMin[mid] < minDepartEpochMin) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    public int target(int edgeIdx) {
        return edgeTarget[edgeIdx];
    }

    public long departMin(int edgeIdx) {
        return edgeDepartMin[edgeIdx];
    }

    public long arriveMin(int edgeIdx) {
        return edgeArriveMin[edgeIdx];
    }

    public long costCents(int edgeIdx) {
        return edgeCostCents[edgeIdx];
    }

    public TransportMode mode(int edgeIdx) {
        return TransportMode.values()[edgeModeOrdinal[edgeIdx]];
    }

    public String carrier(int edgeIdx) {
        return edgeCarrier[edgeIdx];
    }
}
