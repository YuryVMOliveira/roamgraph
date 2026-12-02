package com.roamgraph.spatial;

/**
 * Geodesic and 3D ECEF (Earth-Centered, Earth-Fixed) math utilities.
 */
public final class GeoMath {
    public static final double EARTH_RADIUS_KM = 6371.0088;

    private GeoMath() {
    }

    /**
     * Computes great-circle Haversine distance in kilometers.
     */
    public static double haversineKm(double lat1Deg, double lon1Deg, double lat2Deg, double lon2Deg) {
        double dLat = Math.toRadians(lat2Deg - lat1Deg);
        double dLon = Math.toRadians(lon2Deg - lon1Deg);
        double lat1 = Math.toRadians(lat1Deg);
        double lat2 = Math.toRadians(lat2Deg);

        double sinLat = Math.sin(dLat * 0.5);
        double sinLon = Math.sin(dLon * 0.5);
        double a = sinLat * sinLat + Math.cos(lat1) * Math.cos(lat2) * sinLon * sinLon;
        double c = 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0.0, 1.0 - a)));
        return EARTH_RADIUS_KM * c;
    }

    /**
     * Converts geodetic (lat, lon) on a spherical Earth into 3D ECEF coordinates (km).
     */
    public static void toEcefKm(double latDeg, double lonDeg, double[] outXyz) {
        double lat = Math.toRadians(latDeg);
        double lon = Math.toRadians(lonDeg);
        double cosLat = Math.cos(lat);
        outXyz[0] = EARTH_RADIUS_KM * cosLat * Math.cos(lon);
        outXyz[1] = EARTH_RADIUS_KM * cosLat * Math.sin(lon);
        outXyz[2] = EARTH_RADIUS_KM * Math.sin(lat);
    }

    /**
     * Converts a spherical surface arc distance (km) to the corresponding 3D Euclidean chord distance (km).
     * Useful for exact pruning in a 3D ECEF KD-Tree without antimeridian wrap-around issues.
     */
    public static double surfaceKmToChordKm(double surfaceKm) {
        if (surfaceKm >= Math.PI * EARTH_RADIUS_KM) {
            return 2.0 * EARTH_RADIUS_KM;
        }
        double centralAngle = surfaceKm / EARTH_RADIUS_KM;
        return 2.0 * EARTH_RADIUS_KM * Math.sin(centralAngle * 0.5);
    }
}
