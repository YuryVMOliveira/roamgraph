package com.roamgraph.spatial;

import com.roamgraph.model.Location;
import com.roamgraph.model.LocationType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 3D ECEF KD-Tree for fast O(log N) global radius and polygon queries over geographic nodes.
 * Using 3D chord distances avoids latitude distortion and antimeridian discontinuity.
 */
public final class SpatialIndex {

    public record NearbyResult(Location location, double distanceKm) {
    }

    private static final class KdNode {
        final Location location;
        final double x;
        final double y;
        final double z;
        final int axis;
        KdNode left;
        KdNode right;

        KdNode(Location location, double x, double y, double z, int axis) {
            this.location = location;
            this.x = x;
            this.y = y;
            this.z = z;
            this.axis = axis;
        }

        double coord(int a) {
            return switch (a) {
                case 0 -> x;
                case 1 -> y;
                default -> z;
            };
        }
    }

    private record Entry(Location loc, double x, double y, double z) {
        double coord(int axis) {
            return switch (axis) {
                case 0 -> x;
                case 1 -> y;
                default -> z;
            };
        }
    }

    private final KdNode root;

    public SpatialIndex(List<Location> locations) {
        List<Entry> entries = new ArrayList<>(locations.size());
        double[] xyz = new double[3];
        for (Location loc : locations) {
            GeoMath.toEcefKm(loc.lat(), loc.lon(), xyz);
            entries.add(new Entry(loc, xyz[0], xyz[1], xyz[2]));
        }
        this.root = build(entries, 0, entries.size(), 0);
    }

    private static KdNode build(List<Entry> entries, int start, int end, int depth) {
        if (start >= end) {
            return null;
        }
        int axis = depth % 3;
        entries.subList(start, end).sort(Comparator.comparingDouble(e -> e.coord(axis)));
        int mid = (start + end) >>> 1;
        Entry median = entries.get(mid);
        KdNode node = new KdNode(median.loc(), median.x(), median.y(), median.z(), axis);
        node.left = build(entries, start, mid, depth + 1);
        node.right = build(entries, mid + 1, end, depth + 1);
        return node;
    }

    /**
     * Finds all locations within {@code maxRadiusKm} of {@code (lat, lon)}, optionally filtered by type.
     */
    public List<NearbyResult> findWithinRadius(double lat, double lon, double maxRadiusKm, LocationType typeFilter) {
        double[] q = new double[3];
        GeoMath.toEcefKm(lat, lon, q);
        double maxChord = GeoMath.surfaceKmToChordKm(maxRadiusKm);
        double maxChordSq = maxChord * maxChord;

        List<NearbyResult> results = new ArrayList<>();
        searchRadius(root, q[0], q[1], q[2], maxChord, maxChordSq, lat, lon, maxRadiusKm, typeFilter, results);
        results.sort(Comparator.comparingDouble(NearbyResult::distanceKm));
        return results;
    }

    /**
     * Finds all locations inside an axis-aligned lat/lon bounding box selected on a map.
     */
    public List<Location> findWithinBoundingBox(
            double minLat, double maxLat,
            double minLon, double maxLon,
            LocationType typeFilter
    ) {
        List<Location> results = new ArrayList<>();
        collectBox(root, minLat, maxLat, minLon, maxLon, typeFilter, results);
        return results;
    }

    private static void collectBox(
            KdNode node,
            double minLat, double maxLat,
            double minLon, double maxLon,
            LocationType typeFilter,
            List<Location> out
    ) {
        if (node == null) {
            return;
        }
        Location loc = node.location;
        if (loc.lat() >= minLat && loc.lat() <= maxLat
                && loc.lon() >= minLon && loc.lon() <= maxLon
                && (typeFilter == null || loc.type() == typeFilter)) {
            out.add(loc);
        }
        collectBox(node.left, minLat, maxLat, minLon, maxLon, typeFilter, out);
        collectBox(node.right, minLat, maxLat, minLon, maxLon, typeFilter, out);
    }

    private static void searchRadius(
            KdNode node,
            double qx, double qy, double qz,
            double maxChord, double maxChordSq,
            double qLat, double qLon,
            double maxSurfaceKm,
            LocationType typeFilter,
            List<NearbyResult> out
    ) {
        if (node == null) {
            return;
        }

        double dx = node.x - qx;
        double dy = node.y - qy;
        double dz = node.z - qz;
        double distSq = dx * dx + dy * dy + dz * dz;

        if (distSq <= maxChordSq && (typeFilter == null || node.location.type() == typeFilter)) {
            double surfaceKm = GeoMath.haversineKm(qLat, qLon, node.location.lat(), node.location.lon());
            if (surfaceKm <= maxSurfaceKm) {
                out.add(new NearbyResult(node.location, surfaceKm));
            }
        }

        double qAxis = switch (node.axis) {
            case 0 -> qx;
            case 1 -> qy;
            default -> qz;
        };
        double diff = qAxis - node.coord(node.axis);

        KdNode near = diff <= 0 ? node.left : node.right;
        KdNode far = diff <= 0 ? node.right : node.left;

        searchRadius(near, qx, qy, qz, maxChord, maxChordSq, qLat, qLon, maxSurfaceKm, typeFilter, out);
        if (Math.abs(diff) <= maxChord) {
            searchRadius(far, qx, qy, qz, maxChord, maxChordSq, qLat, qLon, maxSurfaceKm, typeFilter, out);
        }
    }
}
