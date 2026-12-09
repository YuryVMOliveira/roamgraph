package com.roamgraph.data;

import com.roamgraph.graph.MultimodalGraph;
import com.roamgraph.graph.MultimodalGraphBuilder;
import com.roamgraph.model.LocationType;
import com.roamgraph.model.TransportMode;

/**
 * Builds a realistic multimodal dataset covering Central/Western Europe and Northern Chile
 * for validating point-to-point hacking, exploratory round-trips, and gateway airport discovery.
 */
public final class SampleData {

    private SampleData() {
    }

    public static MultimodalGraph buildSampleGraph() {
        return buildSampleBuilder().build();
    }

    public static MultimodalGraphBuilder buildSampleBuilder() {
        MultimodalGraphBuilder b = new MultimodalGraphBuilder();

        // Cities (Europe)
        b.addLocation("wroclaw", "Wroclaw", "PL", 51.1079, 17.0385, LocationType.CITY);
        b.addLocation("katowice", "Katowice", "PL", 50.2649, 19.0238, LocationType.CITY);
        b.addLocation("berlin", "Berlin", "DE", 52.5200, 13.4050, LocationType.CITY);
        b.addLocation("prague", "Prague", "CZ", 50.0755, 14.4378, LocationType.CITY);
        b.addLocation("madrid", "Madrid", "ES", 40.4168, -3.7038, LocationType.CITY);
        b.addLocation("milan", "Milan", "IT", 45.4642, 9.1900, LocationType.CITY);
        b.addLocation("marseille", "Marseille", "FR", 43.2965, 5.3698, LocationType.CITY);

        // Airports (Europe)
        b.addLocation("WRO", "Wroclaw Airport", "PL", 51.1027, 16.8858, LocationType.AIRPORT);
        b.addLocation("KTW", "Katowice Pyrzowice", "PL", 50.4743, 19.0800, LocationType.AIRPORT);
        b.addLocation("BER", "Berlin Brandenburg", "DE", 52.3667, 13.5033, LocationType.AIRPORT);
        b.addLocation("PRG", "Prague Vaclav Havel", "CZ", 50.1008, 14.2600, LocationType.AIRPORT);
        b.addLocation("MAD", "Madrid Barajas", "ES", 40.4983, -3.5676, LocationType.AIRPORT);
        b.addLocation("BGY", "Milan Bergamo", "IT", 45.6739, 9.7042, LocationType.AIRPORT);
        b.addLocation("MRS", "Marseille Provence", "FR", 43.4393, 5.2214, LocationType.AIRPORT);
        b.addLocation("NCE", "Nice Cote d'Azur", "FR", 43.6584, 7.2159, LocationType.AIRPORT);
        b.addLocation("MPL", "Montpellier Airport", "FR", 43.5762, 3.9630, LocationType.AIRPORT);

        // Cities & Airports (South America - Chile / Peru border)
        b.addLocation("santiago", "Santiago", "CL", -33.4489, -70.6693, LocationType.CITY);
        b.addLocation("arica", "Arica", "CL", -18.4783, -70.3126, LocationType.CITY);
        b.addLocation("SCL", "Santiago Arturo Merino", "CL", -33.3930, -70.7858, LocationType.AIRPORT);
        b.addLocation("ARI", "Arica Chacalluta", "CL", -18.3485, -70.3387, LocationType.AIRPORT);
        b.addLocation("IQQ", "Iquique Diego Aracena", "CL", -20.5352, -70.1813, LocationType.AIRPORT);
        b.addLocation("TAC", "Tacna Airport", "PE", -18.0533, -70.2758, LocationType.AIRPORT);

        // Frequent local shuttles City <-> Local Airport (Dec 5 - Dec 10, 2026)
        b.addHourlyLocalShuttle("wroclaw", "WRO", "2026-12-05T04:00:00Z", 140, 25, 1_000, "MPK Shuttle");
        b.addHourlyLocalShuttle("katowice", "KTW", "2026-12-05T04:00:00Z", 140, 35, 1_500, "ZTM AP");
        b.addHourlyLocalShuttle("berlin", "BER", "2026-12-05T04:00:00Z", 140, 30, 2_000, "FEX Train");
        b.addHourlyLocalShuttle("prague", "PRG", "2026-12-05T04:00:00Z", 140, 30, 1_500, "Airport Express");
        b.addHourlyLocalShuttle("madrid", "MAD", "2026-12-05T04:00:00Z", 140, 25, 2_500, "Metro L8");
        b.addHourlyLocalShuttle("milan", "BGY", "2026-12-05T04:00:00Z", 140, 50, 5_000, "Terravision");
        b.addHourlyLocalShuttle("marseille", "MRS", "2026-12-05T04:00:00Z", 140, 25, 4_500, "Navette");
        b.addHourlyLocalShuttle("santiago", "SCL", "2026-12-05T04:00:00Z", 140, 30, 2_000, "Centropuerto");
        b.addHourlyLocalShuttle("arica", "ARI", "2026-12-05T04:00:00Z", 140, 25, 2_000, "Transfer Arica");

        // --- SCENARIO 1: Berlin -> Madrid (Direct ~R$ 1000 vs Bus to Prague + Flight ~R$ 300) ---
        b.addEdge("BER", "MAD", "2026-12-05T10:00:00Z", "2026-12-05T13:05:00Z", 95_500, TransportMode.FLIGHT, "Iberia");
        // Ground Berlin -> Prague (R$ 90 = 9000 cents)
        b.addEdge("berlin", "prague", "2026-12-05T06:00:00Z", "2026-12-05T10:15:00Z", 9_000, TransportMode.BUS, "FlixBus");
        b.addEdge("prague", "berlin", "2026-12-09T14:00:00Z", "2026-12-09T18:15:00Z", 9_000, TransportMode.BUS, "FlixBus");
        // Cheap flight Prague -> Madrid after safe buffer (13:30Z departure, arrives PRG by ~11:00Z -> 2h30 buffer)
        b.addEdge("PRG", "MAD", "2026-12-05T13:30:00Z", "2026-12-05T16:20:00Z", 17_000, TransportMode.FLIGHT, "Ryanair");
        // Return Madrid -> Prague -> Berlin
        b.addEdge("MAD", "PRG", "2026-12-09T07:30:00Z", "2026-12-09T10:20:00Z", 18_000, TransportMode.FLIGHT, "Ryanair");

        // --- SCENARIO 2: Wroclaw Dec 5-10 Exploratory Foreign Destinations ---
        // Pure ground options to Prague & Berlin
        b.addEdge("wroclaw", "prague", "2026-12-05T07:00:00Z", "2026-12-05T11:30:00Z", 7_500, TransportMode.BUS, "FlixBus");
        b.addEdge("prague", "wroclaw", "2026-12-10T10:00:00Z", "2026-12-10T14:30:00Z", 7_500, TransportMode.BUS, "FlixBus");

        b.addEdge("wroclaw", "berlin", "2026-12-05T08:00:00Z", "2026-12-05T12:15:00Z", 9_500, TransportMode.BUS, "FlixBus");
        b.addEdge("berlin", "wroclaw", "2026-12-10T12:00:00Z", "2026-12-10T16:15:00Z", 9_500, TransportMode.BUS, "FlixBus");

        // Expensive direct flight Wroclaw -> Milan Bergamo vs cheap bus to Katowice + flight
        b.addEdge("WRO", "BGY", "2026-12-05T11:00:00Z", "2026-12-05T12:50:00Z", 62_000, TransportMode.FLIGHT, "WizzAir");
        b.addEdge("BGY", "WRO", "2026-12-10T13:30:00Z", "2026-12-10T15:20:00Z", 60_000, TransportMode.FLIGHT, "WizzAir");

        // Bus Wroclaw -> Katowice (2h20, R$ 45) + Cheap flight KTW -> BGY (R$ 110)
        b.addEdge("wroclaw", "katowice", "2026-12-05T05:30:00Z", "2026-12-05T07:50:00Z", 4_500, TransportMode.BUS, "FlixBus");
        b.addEdge("KTW", "BGY", "2026-12-05T12:00:00Z", "2026-12-05T13:50:00Z", 11_000, TransportMode.FLIGHT, "Ryanair");
        b.addEdge("BGY", "KTW", "2026-12-10T09:00:00Z", "2026-12-10T10:50:00Z", 11_500, TransportMode.FLIGHT, "Ryanair");
        b.addEdge("katowice", "wroclaw", "2026-12-10T14:00:00Z", "2026-12-10T16:20:00Z", 4_500, TransportMode.BUS, "FlixBus");

        // --- SCENARIO 3A: Cheapest Gateway Airport to Marseille (MRS vs NCE vs MPL) ---
        // Direct flight BER -> MRS (fast, expensive)
        b.addEdge("BER", "MRS", "2026-12-05T09:00:00Z", "2026-12-05T11:10:00Z", 74_000, TransportMode.FLIGHT, "Lufthansa");
        // Cheap flight BER -> NCE (Nice) + Bus/Train Nice Airport -> Marseille
        b.addEdge("BER", "NCE", "2026-12-05T09:00:00Z", "2026-12-05T11:00:00Z", 18_000, TransportMode.FLIGHT, "easyJet");
        b.addEdge("NCE", "marseille", "2026-12-05T13:30:00Z", "2026-12-05T16:00:00Z", 7_000, TransportMode.BUS, "FlixBus");
        // Medium flight BER -> MPL (Montpellier) + Train MPL -> Marseille
        b.addEdge("BER", "MPL", "2026-12-05T09:30:00Z", "2026-12-05T11:45:00Z", 31_000, TransportMode.FLIGHT, "Transavia");
        b.addEdge("MPL", "marseille", "2026-12-05T14:00:00Z", "2026-12-05T15:50:00Z", 8_000, TransportMode.TRAIN, "SNCF");

        // --- SCENARIO 3B: Cheapest Gateway Airport to Arica (ARI vs IQQ vs TAC) ---
        b.addEdge("SCL", "ARI", "2026-12-05T10:00:00Z", "2026-12-05T12:45:00Z", 87_000, TransportMode.FLIGHT, "LATAM");
        b.addEdge("SCL", "IQQ", "2026-12-05T09:00:00Z", "2026-12-05T11:20:00Z", 24_000, TransportMode.FLIGHT, "Sky Airline");
        b.addEdge("IQQ", "arica", "2026-12-05T13:45:00Z", "2026-12-05T17:45:00Z", 8_500, TransportMode.BUS, "Turbus");
        b.addEdge("SCL", "TAC", "2026-12-05T08:00:00Z", "2026-12-05T11:00:00Z", 41_000, TransportMode.FLIGHT, "Sky Airline");
        b.addEdge("TAC", "arica", "2026-12-05T13:30:00Z", "2026-12-05T15:00:00Z", 3_500, TransportMode.BUS, "Colectivo");

        return b;
    }
}
