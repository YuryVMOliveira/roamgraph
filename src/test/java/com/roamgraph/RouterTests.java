package com.roamgraph;

import com.roamgraph.data.SampleData;
import com.roamgraph.engine.ParetoRouter;
import com.roamgraph.engine.SearchOptions;
import com.roamgraph.graph.MultimodalGraph;
import com.roamgraph.graph.MultimodalGraphBuilder;
import com.roamgraph.model.Itinerary;
import com.roamgraph.model.LocationType;
import com.roamgraph.model.TransportMode;
import com.roamgraph.spatial.SpatialIndex;

import java.util.EnumSet;
import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import com.roamgraph.data.CsvGraphLoader;
import com.roamgraph.api.RoamGraphServer;
import com.roamgraph.providers.AmadeusFlightProvider;
import com.roamgraph.providers.GtfsDataProvider;
import com.roamgraph.providers.AmadeusResponseCache;
import com.roamgraph.api.ResponseCache;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import com.roamgraph.data.GtfsGraphMerger;
import com.roamgraph.graph.MultimodalGraphBuilder;
import java.time.LocalDate;

/**
 * Unit tests verifying Pareto dominance, transfer safety buffers, spatial KD-Tree queries,
 * exploratory foreign round-trips, and gateway airport discovery. Run with {@code java -ea}.
 */
public final class RouterTests {

    public static void main(String[] args) {
        testSpatialRadiusSearch();
        testBerlinMadridHackingVsDirectPareto();
        testRejectsUnsafeSelfTransferBuffer();
        testWroclawExploreExcludesPolandAndIncludesGroundOnly();
        testCheapestGatewaysForMarseilleAndArica();
        testBoundingBoxAndMapPointSearch();
        testBusOnlyFilterAndCheapestPreference();
        try {
            testCsvGraphLoader();
            testAmadeusOfferParser();
            testAmadeusResponseCache();
            testGtfsLoader();
            testGtfsGraphMerger();
            testResponseCache();
            testParetoSumsMultipleGroundLegCosts();
        testMaximumCostFilter();
            testHttpApi();
        } catch (IOException | InterruptedException e) {
            throw new AssertionError("CSV loader test failed", e);
        }
        System.out.println("ALL TESTS PASSED.");
    }

    private static void testSpatialRadiusSearch() {
        MultimodalGraph graph = SampleData.buildSampleGraph();
        var marseille = graph.findByCode("marseille").orElseThrow();
        List<SpatialIndex.NearbyResult> airports = graph.spatialIndex().findWithinRadius(
                marseille.lat(), marseille.lon(), 220.0, LocationType.AIRPORT
        );
        List<String> codes = airports.stream().map(r -> r.location().code()).toList();
        assert codes.contains("MRS") : "Expected MRS within 220 km of Marseille";
        assert codes.contains("NCE") : "Expected NCE within 220 km of Marseille";
        assert codes.contains("MPL") : "Expected MPL within 220 km of Marseille";
        assert !codes.contains("BER") : "BER must not be within 220 km of Marseille";
    }

    private static void testBerlinMadridHackingVsDirectPareto() {
        MultimodalGraph graph = SampleData.buildSampleGraph();
        ParetoRouter router = new ParetoRouter(graph);
        SearchOptions opts = SearchOptions.builder("2026-12-05T05:00:00Z", "2026-12-05T12:00:00Z")
                .latestArrive("2026-12-05T23:59:00Z")
                .build();

        List<Itinerary> routes = router.findBestRoutes("berlin", "madrid", opts);
        assert routes.size() == 2 : "Expected 2 Pareto-optimal routes (cheapest multimodal + fastest direct), got " + routes.size();

        Itinerary cheapest = routes.get(0);
        Itinerary fastest = routes.get(1);
        assert cheapest.totalCostCents() < fastest.totalCostCents() : "Cheapest must cost less than fastest";
        assert cheapest.totalDurationMinutes() > fastest.totalDurationMinutes() : "Pareto invariant: cheaper must take longer";
        assert cheapest.totalCostCents() == 30_000 : "Expected R$ 300.00 (30000 cents) via Prague, got " + cheapest.totalCostCents();
        for (int i = 1; i < cheapest.legs().size(); i++) {
            Itinerary.Leg prev = cheapest.legs().get(i - 1);
            Itinerary.Leg next = cheapest.legs().get(i);
            long gap = next.departEpochMin() - prev.arriveEpochMin();
            if (next.mode() == TransportMode.FLIGHT) {
                assert gap >= 120 : "Boarding flight transfer buffer must be >= 120 min, got " + gap;
            } else {
                assert gap >= 30 : "Ground transfer buffer must be >= 30 min, got " + gap;
            }
        }
    }

    private static void testRejectsUnsafeSelfTransferBuffer() {
        MultimodalGraphBuilder b = new MultimodalGraphBuilder();
        b.addLocation("cityA", "City A", "DE", 52.5, 13.4, LocationType.CITY);
        b.addLocation("APT", "Airport X", "DE", 52.4, 13.5, LocationType.AIRPORT);
        b.addLocation("cityB", "City B", "ES", 40.4, -3.7, LocationType.CITY);

        // Bus arrives at 10:00, flight leaves at 11:00 -> only 60m buffer (< 120m required)
        b.addEdge("cityA", "APT", "2026-12-05T08:00:00Z", "2026-12-05T10:00:00Z", 2_000, TransportMode.BUS, "Bus");
        b.addEdge("APT", "cityB", "2026-12-05T11:00:00Z", "2026-12-05T14:00:00Z", 10_000, TransportMode.FLIGHT, "Air");

        ParetoRouter router = new ParetoRouter(b.build());
        SearchOptions opts = SearchOptions.builder("2026-12-05T07:00:00Z", "2026-12-05T12:00:00Z")
                .minAirportTransferMinutes(120)
                .build();

        List<Itinerary> routes = router.findBestRoutes("cityA", "cityB", opts);
        assert routes.isEmpty() : "Unsafe 60m transfer before flight must be rejected";
    }

    private static void testWroclawExploreExcludesPolandAndIncludesGroundOnly() {
        MultimodalGraph graph = SampleData.buildSampleGraph();
        ParetoRouter router = new ParetoRouter(graph);
        SearchOptions outbound = SearchOptions.builder("2026-12-05T05:00:00Z", "2026-12-05T14:00:00Z")
                .latestArrive("2026-12-05T23:59:00Z")
                .build();
        SearchOptions inbound = SearchOptions.builder("2026-12-09T06:00:00Z", "2026-12-10T16:00:00Z")
                .latestArrive("2026-12-10T23:59:00Z")
                .build();

        List<ParetoRouter.RoundTripOption> options =
                router.exploreRoundTrips("wroclaw", "PL", outbound, inbound);

        assert !options.isEmpty() : "Expected foreign round-trip options from Wroclaw";
        assert options.stream().noneMatch(o -> "PL".equals(o.destination().countryCode()))
                : "Polish destinations must be excluded";
        assert options.getFirst().destination().code().equals("prague")
                : "Expected Prague ground trip to be cheapest option";
        assert options.stream().anyMatch(o -> o.destination().code().equals("milan")
                && o.outbound().totalCostCents() < 62_000)
                : "Expected Milan via Katowice bus+flight hack to beat direct WRO->BGY flight";
    }

    private static void testCheapestGatewaysForMarseilleAndArica() {
        MultimodalGraph graph = SampleData.buildSampleGraph();
        ParetoRouter router = new ParetoRouter(graph);
        SearchOptions opts = SearchOptions.builder("2026-12-05T05:00:00Z", "2026-12-05T12:00:00Z")
                .latestArrive("2026-12-05T23:59:00Z")
                .build();

        List<ParetoRouter.GatewayOption> mrsGateways =
                router.findCheapestGateways("berlin", "marseille", 220.0, opts);
        assert !mrsGateways.isEmpty();
        assert mrsGateways.getFirst().gatewayAirport().code().equals("NCE")
                : "Expected NCE (Nice) + bus to be cheapest gateway to Marseille";

        List<ParetoRouter.GatewayOption> aricaGateways =
                router.findCheapestGateways("santiago", "arica", 260.0, opts);
        assert !aricaGateways.isEmpty();
        assert aricaGateways.getFirst().gatewayAirport().code().equals("IQQ")
                : "Expected IQQ (Iquique) + bus to be cheapest gateway to Arica";
    }

    private static void testBusOnlyFilterAndCheapestPreference() {
        MultimodalGraph graph = SampleData.buildSampleGraph();
        ParetoRouter router = new ParetoRouter(graph);
        SearchOptions opts = SearchOptions.builder("2026-12-05T05:00:00Z", "2026-12-05T14:00:00Z")
                .latestArrive("2026-12-05T23:59:00Z")
                .allowedModes(EnumSet.of(TransportMode.BUS, TransportMode.LOCAL_TRANSFER))
                .preference(SearchOptions.SearchPreference.CHEAPEST)
                .build();

        List<Itinerary> routes = router.findBestRoutes("wroclaw", "prague", opts);
        assert !routes.isEmpty() : "Expected at least one ground-only route";
        assert routes.stream().allMatch(it -> it.legs().stream()
                .noneMatch(leg -> leg.mode() == TransportMode.FLIGHT || leg.mode() == TransportMode.TRAIN))
                : "Bus-only mode must exclude flights and trains";
    }

    private static void testHttpApi() throws IOException, InterruptedException {
        int port = 18081;
        RoamGraphServer app = new RoamGraphServer(SampleData.buildSampleGraph());
        Thread serverThread = Thread.ofPlatform().daemon().start(() -> {
            try {
                app.start(port);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        });

        HttpClient client = HttpClient.newHttpClient();
        String base = "http://localhost:" + port;
        HttpResponse<String> health = null;
        for (int i = 0; i < 30; i++) {
            try {
                health = get(client, base + "/api/health");
                if (health.statusCode() == 200) break;
            } catch (IOException | InterruptedException e) {
                Thread.sleep(50);
            }
        }

        assert health != null && health.statusCode() == 200 : "API health endpoint must return 200";
        assert health.body().contains("\"status\":\"ok\"") : "API health body must report ok";

        HttpResponse<String> providers = get(client, base + "/api/providers");
        assert providers.statusCode() == 200 : "Provider catalog endpoint must return 200";
        assert providers.body().contains("\"id\":\"sample\"") : "Sample provider must be listed";
        assert providers.body().contains("\"id\":\"amadeus\"") : "Amadeus provider addon must be discoverable";

        HttpResponse<String> cleared = post(client, base + "/api/cache/clear");
        assert cleared.statusCode() == 200 : "Cache clear must return 200";

        HttpResponse<String> bus = get(client, base
                + "/api/search?origin=wroclaw&dest=prague&transport=BUS&preference=CHEAPEST"
                + "&departStart=2026-12-05T05%3A00%3A00Z"
                + "&departEnd=2026-12-05T14%3A00%3A00Z"
                + "&latestArrive=2026-12-05T23%3A59%3A00Z");
        assert bus.statusCode() == 200 : "Bus search must return 200";
        assert bus.body().contains("\"mode\":\"BUS\"") : "Bus filter must exclude flight-only routes";

        HttpResponse<String> busCached = get(client, base
                + "/api/search?origin=wroclaw&dest=prague&transport=BUS&preference=CHEAPEST"
                + "&departStart=2026-12-05T05%3A00%3A00Z"
                + "&departEnd=2026-12-05T14%3A00%3A00Z"
                + "&latestArrive=2026-12-05T23%3A59%3A00Z");
        assert busCached.statusCode() == 200 : "Cached bus search must return 200";
        HttpResponse<String> cacheStats = get(client, base + "/api/cache/stats");
        assert cacheStats.body().contains("\"hits\":1") : "Identical search must produce one cache hit";
        assert cacheStats.body().contains("\"misses\":1") : "First search must produce one cache miss";

        HttpResponse<String> invalid = get(client, base
                + "/api/search?origin=wroclaw&dest=prague&departStart=2026-12-06T05%3A00%3A00Z"
                + "&departEnd=2026-12-05T14%3A00%3A00Z");
        assert invalid.statusCode() == 400 : "Invalid date window must return 400";

        HttpResponse<String> unknownProvider = get(client, base
                + "/api/search?origin=wroclaw&dest=prague&providers=unknown");
        assert unknownProvider.statusCode() == 400 : "Unknown provider id must return 400";

        HttpResponse<String> amadeusDisabled = get(client, base
                + "/api/search?origin=berlin&dest=madrid&providers=amadeus");
        assert amadeusDisabled.statusCode() == 200
                : "Disabled Amadeus addon must not break the normal search";

        app.stop();
        serverThread.join(1000);
    }

    private static HttpResponse<String> post(HttpClient client, String url)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).POST(HttpRequest.BodyPublishers.noBody()).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> get(HttpClient client, String url)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static void testAmadeusResponseCache() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-05T10:00:00Z"));
        AmadeusResponseCache cache = new AmadeusResponseCache(clock, Duration.ofMinutes(15), 10);

        assert cache.get("BER", "MAD", "2026-12-05").isEmpty()
                : "First Amadeus lookup must be a miss";
        var offer = new AmadeusFlightProvider.FlightOffer(
                "BER", "MAD", "2026-12-05T10:00:00Z", "2026-12-05T13:05:00Z",
                95550, "BRL", "IB"
        );
        cache.put("BER", "MAD", "2026-12-05", List.of(offer));
        assert cache.get("BER", "MAD", "2026-12-05").orElseThrow().size() == 1
                : "Amadeus offer must be returned from cache";
        cache.clear();
        assert cache.get("BER", "MAD", "2026-12-05").isEmpty()
                : "Manual refresh must clear Amadeus offers";
        clock.advance(Duration.ofMinutes(16));
        assert cache.get("BER", "MAD", "2026-12-05").isEmpty()
                : "Amadeus cached offer must expire after TTL";
    }

    private static void testAmadeusOfferParser() {
        String json = """
                {"data":[{"itineraries":[{"segments":[{"departure":{"iataCode":"BER","at":"2026-12-05T10:00:00"},"arrival":{"iataCode":"MAD","at":"2026-12-05T13:05:00"},"carrierCode":"IB","number":"123"}]}],"price":{"total":"955.50","currency":"BRL"}}]}
                """;
        var offers = AmadeusFlightProvider.parseOffers(json);
        assert offers.size() == 1 : "Amadeus fixture must produce 1 flight offer";
        assert offers.getFirst().origin().equals("BER") : "Expected BER origin";
        assert offers.getFirst().destination().equals("MAD") : "Expected MAD destination";
        assert offers.getFirst().carrier().equals("IB") : "Expected IB carrier";
        assert offers.getFirst().costCents() == 95_550 : "Expected 955.50 BRL in cents";
    }

    private static void testGtfsLoader() throws IOException {
        Path dir = Files.createTempDirectory("roamgraph-gtfs-");
        Files.writeString(dir.resolve("stops.txt"), "stop_id,stop_name,stop_lat,stop_lon\nA,Alpha,51.1,17.0\nB,Beta,50.1,14.4\n");
        Files.writeString(dir.resolve("routes.txt"), "route_id,route_short_name,route_long_name,route_type\nR1,Bus 1,Example Bus,3\n");
        Files.writeString(dir.resolve("trips.txt"), "route_id,service_id,trip_id\nR1,S1,T1\n");
        Files.writeString(dir.resolve("stop_times.txt"), "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nT1,08:00:00,08:00:00,A,1\nT1,09:30:00,09:30:00,B,2\n");
        Files.writeString(dir.resolve("calendar.txt"), "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nS1,0,0,0,0,0,1,0,20261201,20261231\n");

        GtfsDataProvider gtfs = new GtfsDataProvider(dir);
        assert gtfs.stops().size() == 2 : "GTFS fixture must load 2 stops";
        var connections = gtfs.connections(LocalDate.of(2026, 12, 5));
        assert connections.size() == 1 : "GTFS fixture must create 1 connection";
        assert connections.getFirst().fromStopId().equals("A") : "Expected stop A";
        assert connections.getFirst().toStopId().equals("B") : "Expected stop B";
        assert connections.getFirst().mode() == TransportMode.BUS : "Route type 3 must be BUS";
        Files.writeString(dir.resolve("fare_attributes.txt"), "fare_id,price,currency_type\nF1,4.50,BRL\n");
        Files.writeString(dir.resolve("fare_rules.txt"), "fare_id,route_id,origin_id,destination_id\nF1,R1,,\n");
        var priced = gtfs.connections(LocalDate.of(2026, 12, 5));
        assert !priced.isEmpty() : "Priced GTFS connections must not be empty";
        assert priced.getFirst().costCents() == 450 : "GTFS fare 4.50 BRL must become 450 cents";

        var sunday = gtfs.connections(LocalDate.of(2026, 12, 6));
        assert sunday.isEmpty() : "Service S1 must be inactive on Sunday";
    }

    private static void testGtfsGraphMerger() throws IOException {
        Path dir = Files.createTempDirectory("roamgraph-gtfs-merge-");
        Files.writeString(dir.resolve("stops.txt"), "stop_id,stop_name,stop_lat,stop_lon\nA,Alpha,51.1,17.0\nB,Beta,50.1,14.4\n");
        Files.writeString(dir.resolve("routes.txt"), "route_id,route_short_name,route_long_name,route_type\nR1,Bus 1,Example Bus,3\n");
        Files.writeString(dir.resolve("trips.txt"), "route_id,service_id,trip_id\nR1,S1,T1\n");
        Files.writeString(dir.resolve("stop_times.txt"), "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nT1,08:00:00,08:00:00,A,1\nT1,09:30:00,09:30:00,B,2\n");

        MultimodalGraphBuilder builder = new MultimodalGraphBuilder();
        GtfsDataProvider gtfs = new GtfsDataProvider(dir);
        GtfsGraphMerger.merge(builder, gtfs, LocalDate.of(2026, 12, 5));
        MultimodalGraph graph = builder.build();

        assert graph.nodeCount() == 2 : "GTFS merge must add 2 ground-hub nodes";
        assert graph.edgeCount() == 1 : "GTFS merge must add 1 scheduled edge";
        assert graph.findByCode("gtfs:A").isPresent() : "GTFS stop A must use gtfs:A code";
        assert graph.findByCode("gtfs:B").isPresent() : "GTFS stop B must use gtfs:B code";
    }

    private static void testMaximumCostFilter() {
        MultimodalGraph graph = SampleData.buildSampleGraph();
        ParetoRouter router = new ParetoRouter(graph);
        SearchOptions options = SearchOptions.builder("2026-12-05T05:00:00Z", "2026-12-05T12:00:00Z")
                .latestArrive("2026-12-05T23:59:00Z")
                .maxCostCents(50_000)
                .build();

        List<Itinerary> routes = router.findBestRoutes("berlin", "madrid", options);
        assert routes.size() == 1 : "Budget filter must leave only the R$300 route";
        assert routes.getFirst().totalCostCents() <= 50_000 : "Returned itinerary exceeds budget";
    }

    private static void testResponseCache() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-05T10:00:00Z"));
        ResponseCache cache = new ResponseCache(clock, Duration.ofSeconds(30), 10);

        assert cache.get("A").isEmpty() : "First cache lookup must be a miss";
        cache.put("A", "result-a");
        assert cache.get("A").orElseThrow().equals("result-a") : "Cached body must be returned";
        clock.advance(Duration.ofSeconds(31));
        assert cache.get("A").isEmpty() : "Entry must expire after TTL";

        ResponseCache.Stats stats = cache.stats();
        assert stats.hits() == 1 : "Expected one cache hit";
        assert stats.misses() == 2 : "Expected two cache misses";

        try {
            Path cachePath = Files.createTempFile("roamgraph-cache-", ".txt");
            MutableClock persistentClock = new MutableClock(Instant.parse("2026-12-05T10:00:00Z"));
            ResponseCache persistent = new ResponseCache(persistentClock, Duration.ofMinutes(5), 10, cachePath);
            persistent.put("PERSISTED", "body-after-restart");

            ResponseCache reloaded = new ResponseCache(persistentClock, Duration.ofMinutes(5), 10, cachePath);
            assert reloaded.get("PERSISTED").orElseThrow().equals("body-after-restart")
                    : "Cache must reload valid entries from disk";
        } catch (IOException e) {
            throw new AssertionError("Persistent cache test failed", e);
        }
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    private static void testParetoSumsMultipleGroundLegCosts() {
        MultimodalGraphBuilder builder = new MultimodalGraphBuilder();
        builder.addLocation("A", "Alpha", "BR", -23.0, -46.0, LocationType.CITY);
        builder.addLocation("B", "Beta", "BR", -22.9, -46.1, LocationType.CITY);
        builder.addLocation("C", "Gamma", "BR", -22.8, -46.2, LocationType.CITY);
        builder.addEdge("A", "B", "2026-12-05T08:00:00Z", "2026-12-05T09:00:00Z", 450, TransportMode.BUS, "Bus 1");
        builder.addEdge("B", "C", "2026-12-05T09:30:00Z", "2026-12-05T10:30:00Z", 300, TransportMode.BUS, "Bus 2");

        ParetoRouter router = new ParetoRouter(builder.build());
        SearchOptions options = SearchOptions.builder("2026-12-05T07:00:00Z", "2026-12-05T12:00:00Z")
                .latestArrive("2026-12-05T23:59:00Z")
                .build();
        List<Itinerary> routes = router.findBestRoutes("A", "C", options);

        assert routes.size() == 1 : "Expected one bus itinerary";
        assert routes.getFirst().legs().size() == 2 : "Expected two ground legs";
        assert routes.getFirst().totalCostCents() == 750 : "Two GTFS-like legs must sum to 750 cents";
        assert routes.getFirst().legs().stream().mapToLong(Itinerary.Leg::costCents).sum() == 750
                : "Leg costs must sum to itinerary total";
    }

    private static void testCsvGraphLoader() throws IOException {
        Path dir = Files.createTempDirectory("roamgraph-csv-");
        Path locations = dir.resolve("locations.csv");
        Path edges = dir.resolve("edges.csv");

        Files.writeString(locations, "code,name,countryCode,lat,lon,type\n"
                + "A,Alpha City,BR,-23.5,-46.6,CITY\n"
                + "B,\"Beta, City\",BR,-22.9,-47.1,CITY\n");
        Files.writeString(edges, "from,to,departIsoUtc,arriveIsoUtc,costCents,mode,carrier\n"
                + "A,B,2026-12-05T08:00:00Z,2026-12-05T10:00:00Z,4500,BUS,CSV Bus\n");

        MultimodalGraph graph = CsvGraphLoader.load(locations, edges);
        assert graph.nodeCount() == 2 : "CSV locations must create 2 nodes";
        assert graph.edgeCount() == 1 : "CSV edges must create 1 edge";
        assert graph.location(1).name().equals("Beta, City") : "CSV quoted names must be preserved";
    }

    private static void testBoundingBoxAndMapPointSearch() {
        MultimodalGraph graph = SampleData.buildSampleGraph();
        ParetoRouter router = new ParetoRouter(graph);
        SearchOptions opts = SearchOptions.builder("2026-12-05T05:00:00Z", "2026-12-05T12:00:00Z")
                .latestArrive("2026-12-05T23:59:00Z")
                .build();

        // Box around Southern France (Montpellier, Marseille, Nice)
        List<Itinerary> boxRoutes = router.exploreInBoundingBox("berlin", 42.8, 44.2, 3.5, 7.6, opts);
        assert !boxRoutes.isEmpty() : "Expected reachable destinations inside Southern France box";
        assert boxRoutes.stream().anyMatch(it -> it.destination().code().equals("NCE"))
                : "Expected NCE inside Southern France bounding box";

        // Arbitrary point near Marseille (43.30, 5.37)
        List<ParetoRouter.GatewayOption> nearPoint =
                router.findCheapestAirportsNearPoint("berlin", 43.30, 5.37, 220.0, opts);
        assert !nearPoint.isEmpty() && nearPoint.getFirst().gatewayAirport().code().equals("NCE")
                : "Expected NCE to be cheapest airport near Marseille coordinates";
    }
}
