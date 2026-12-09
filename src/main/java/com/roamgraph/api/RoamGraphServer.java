package com.roamgraph.api;

import com.roamgraph.data.CsvGraphLoader;
import com.roamgraph.engine.ParetoRouter;
import com.roamgraph.engine.SearchOptions;
import com.roamgraph.graph.MultimodalGraph;
import com.roamgraph.model.Itinerary;
import com.roamgraph.model.Location;
import com.roamgraph.model.TransportMode;
import com.roamgraph.providers.ProviderRegistry;
import com.roamgraph.providers.TravelDataProvider;
import com.roamgraph.providers.ProviderStatus;
import com.roamgraph.providers.AmadeusFlightProvider;
import com.roamgraph.providers.GtfsDataProvider;
import java.time.LocalDate;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.concurrent.Executors;
import java.time.Duration;
import java.nio.file.Path;

/**
 * Lightweight JDK 21 REST API server exposing the RoamGraph engine to the interactive map frontend.
 */
public final class RoamGraphServer {

    private static final String DEFAULT_OUT_START = "2026-12-05T05:00:00Z";
    private static final String DEFAULT_OUT_END = "2026-12-05T14:00:00Z";
    private static final String DEFAULT_OUT_ARRIVE = "2026-12-05T23:59:00Z";
    private static final String DEFAULT_IN_START = "2026-12-09T06:00:00Z";
    private static final String DEFAULT_IN_END = "2026-12-10T16:00:00Z";
    private static final String DEFAULT_IN_ARRIVE = "2026-12-10T23:59:00Z";

    private final MultimodalGraph graph;
    private final ParetoRouter router;
    private final ProviderRegistry providers;
    private final ResponseCache searchCache;
    private HttpServer server;

    public RoamGraphServer(MultimodalGraph graph) {
        this(graph, new ProviderRegistry());
    }

    public RoamGraphServer(MultimodalGraph graph, ProviderRegistry providers) {
        this.graph = graph;
        this.router = new ParetoRouter(graph);
        this.providers = providers;
        String cacheFile = System.getenv().getOrDefault("ROAMGRAPH_CACHE_FILE", "cache/search-cache.txt");
        this.searchCache = new ResponseCache(Duration.ofMinutes(5), 500, Path.of(cacheFile));
    }

    public static void main(String[] args) throws IOException {
        Locale.setDefault(Locale.US);
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8080;
        MultimodalGraph graph = CsvGraphLoader.loadConfiguredOrSample();
        RoamGraphServer app = new RoamGraphServer(graph);
        app.start(port);
    }

    public void start(int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress(port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());

        server.createContext("/api/health", ex -> handle(ex, () ->
                String.format(Locale.US, "{\"status\":\"ok\",\"nodes\":%d,\"edges\":%d}",
                        graph.nodeCount(), graph.edgeCount())));

        server.createContext("/api/cache/clear", ex -> handle(ex, () -> {
            if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
                throw new IllegalArgumentException("Cache clear requires POST");
            }
            searchCache.clear();
            return "{\"cleared\":true}";
        }));

        server.createContext("/api/cache/stats", ex -> handle(ex, () -> {
            ResponseCache.Stats stats = searchCache.stats();
            return String.format(Locale.US,
                    "{\"hits\":%d,\"misses\":%d,\"size\":%d}",
                    stats.hits(), stats.misses(), stats.size());
        }));

        server.createContext("/api/providers", ex -> handle(ex, () ->
                JsonUtil.providersToJson(providers.statuses())));

        server.createContext("/api/providers/gtfs/stops", ex -> handle(ex, () -> {
            TravelDataProvider provider = providers.provider("gtfs");
            if (!(provider instanceof GtfsDataProvider gtfs) || !gtfs.enabled()) {
                throw new IllegalArgumentException("GTFS addon is not configured");
            }
            return JsonUtil.gtfsStopsToJson(gtfs.stops());
        }));

        server.createContext("/api/providers/gtfs/connections", ex -> handle(ex, () -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String date = q.getOrDefault("date", "2026-12-05");
            TravelDataProvider provider = providers.provider("gtfs");
            if (!(provider instanceof GtfsDataProvider gtfs) || !gtfs.enabled()) {
                throw new IllegalArgumentException("GTFS addon is not configured");
            }
            return JsonUtil.gtfsConnectionsToJson(gtfs.connections(LocalDate.parse(date)));
        }));

        server.createContext("/api/providers/amadeus/search", ex -> handle(ex, () -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String origin = requireParam(q, "origin");
            String destination = requireParam(q, "destination");
            String departureDate = requireParam(q, "departureDate");
            TravelDataProvider provider = providers.provider("amadeus");
            if (!(provider instanceof AmadeusFlightProvider amadeus) || !amadeus.enabled()) {
                throw new IllegalArgumentException("Amadeus addon is not configured");
            }
            boolean refresh = Boolean.parseBoolean(q.getOrDefault("refresh", "false"));
            List<AmadeusFlightProvider.FlightOffer> offers =
                    amadeus.search(origin, destination, departureDate, refresh);
            return JsonUtil.amadeusOffersToJson(offers);
        }));

        server.createContext("/api/locations", ex -> handle(ex, () -> {
            List<Location> all = new ArrayList<>(graph.nodeCount());
            for (int i = 0; i < graph.nodeCount(); i++) {
                all.add(graph.location(i));
            }
            return JsonUtil.locationsToJson(all);
        }));

        server.createContext("/api/search", ex -> handle(ex, () -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String origin = requireParam(q, "origin");
            String dest = requireParam(q, "dest");
            SearchOptions opts = buildOutboundOptions(q);
            String cacheKey = "search:" + ex.getRequestURI().getRawQuery();
            var cached = searchCache.get(cacheKey);
            if (cached.isPresent()) {
                return cached.get();
            }
            long t0 = System.nanoTime();
            List<Itinerary> routes = new ArrayList<>(router.findBestRoutes(origin, dest, opts));
            routes.addAll(searchAmadeusOffers(q, origin, dest));
            double ms = (System.nanoTime() - t0) / 1_000_000.0;
            String body = String.format(Locale.US, "{\"latencyMs\":%.3f,\"routes\":%s}",
                    ms, JsonUtil.itinerariesToJson(routes));
            searchCache.put(cacheKey, body);
            return body;
        }));

        server.createContext("/api/explore", ex -> handle(ex, () -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String origin = requireParam(q, "origin");
            String excludeCountry = q.get("excludeCountry");
            SearchOptions outOpts = buildOutboundOptions(q);
            SearchOptions inOpts = buildInboundOptions(q);
            String cacheKey = "explore:" + ex.getRequestURI().getRawQuery();
            var cached = searchCache.get(cacheKey);
            if (cached.isPresent()) return cached.get();
            long t0 = System.nanoTime();
            List<ParetoRouter.RoundTripOption> options =
                    router.exploreRoundTrips(origin, excludeCountry, outOpts, inOpts);
            double ms = (System.nanoTime() - t0) / 1_000_000.0;
            String body = String.format(Locale.US, "{\"latencyMs\":%.3f,\"options\":%s}",
                    ms, JsonUtil.roundTripsToJson(options));
            searchCache.put(cacheKey, body);
            return body;
        }));

        server.createContext("/api/gateways", ex -> handle(ex, () -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String origin = requireParam(q, "origin");
            double radiusKm = parseDoubleBound(q, "radiusKm", 250.0, 50.0, 400.0);
            SearchOptions opts = buildOutboundOptions(q);
            String cacheKey = "gateways:" + ex.getRequestURI().getRawQuery();
            var cached = searchCache.get(cacheKey);
            if (cached.isPresent()) return cached.get();
            long t0 = System.nanoTime();
            List<ParetoRouter.GatewayOption> gateways;
            if (q.containsKey("target")) {
                gateways = router.findCheapestGateways(origin, q.get("target"), radiusKm, opts);
            } else {
                double lat = parseCoordinate(requireParam(q, "lat"), -90.0, 90.0, "lat");
                double lon = parseCoordinate(requireParam(q, "lon"), -180.0, 180.0, "lon");
                gateways = router.findCheapestAirportsNearPoint(origin, lat, lon, radiusKm, opts);
            }
            double ms = (System.nanoTime() - t0) / 1_000_000.0;
            String body = String.format(Locale.US, "{\"latencyMs\":%.3f,\"gateways\":%s}",
                    ms, JsonUtil.gatewaysToJson(gateways));
            searchCache.put(cacheKey, body);
            return body;
        }));

        server.createContext("/api/region", ex -> handle(ex, () -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String origin = requireParam(q, "origin");
            double minLat = parseCoordinate(requireParam(q, "minLat"), -90.0, 90.0, "minLat");
            double maxLat = parseCoordinate(requireParam(q, "maxLat"), -90.0, 90.0, "maxLat");
            double minLon = parseCoordinate(requireParam(q, "minLon"), -180.0, 180.0, "minLon");
            double maxLon = parseCoordinate(requireParam(q, "maxLon"), -180.0, 180.0, "maxLon");
            if (minLat >= maxLat || minLon >= maxLon) {
                throw new IllegalArgumentException("Invalid bounding box: minimum coordinates must be lower than maximum coordinates");
            }
            SearchOptions opts = buildOutboundOptions(q);
            String cacheKey = "region:" + ex.getRequestURI().getRawQuery();
            var cached = searchCache.get(cacheKey);
            if (cached.isPresent()) return cached.get();
            long t0 = System.nanoTime();
            List<Itinerary> routes = router.exploreInBoundingBox(origin, minLat, maxLat, minLon, maxLon, opts);
            double ms = (System.nanoTime() - t0) / 1_000_000.0;
            String body = String.format(Locale.US, "{\"latencyMs\":%.3f,\"routes\":%s}",
                    ms, JsonUtil.itinerariesToJson(routes));
            searchCache.put(cacheKey, body);
            return body;
        }));

        server.start();
        System.out.printf("RoamGraph REST API listening on http://localhost:%d (%d nodes, %d edges)%n",
                port, graph.nodeCount(), graph.edgeCount());
    }

    private List<Itinerary> searchAmadeusOffers(Map<String, String> q, String originCode, String destCode) {
        Set<String> selected = parseProviders(q);
        if (!selected.contains("amadeus")) return List.of();

        TravelDataProvider provider = providers.provider("amadeus");
        if (!(provider instanceof AmadeusFlightProvider amadeus) || !amadeus.enabled()) return List.of();

        String originIata = resolveIata(originCode);
        String destIata = resolveIata(destCode);
        if (originIata == null || destIata == null) return List.of();

        String departureDate = q.getOrDefault("departStart", DEFAULT_OUT_START).substring(0, 10);
        try {
            boolean refresh = Boolean.parseBoolean(q.getOrDefault("refresh", "false"));
            List<AmadeusFlightProvider.FlightOffer> offers =
                    amadeus.search(originIata, destIata, departureDate, refresh);
            List<Itinerary> itineraries = new ArrayList<>();
            for (AmadeusFlightProvider.FlightOffer offer : offers) {
                var from = graph.findByCode(offer.origin()).orElse(null);
                var to = graph.findByCode(offer.destination()).orElse(null);
                if (from == null || to == null) continue;

                long depart = Instant.parse(offer.departIsoUtc()).getEpochSecond() / 60L;
                long arrive = Instant.parse(offer.arriveIsoUtc()).getEpochSecond() / 60L;
                Itinerary.Leg leg = new Itinerary.Leg(
                        from, to, TransportMode.FLIGHT, offer.carrier(),
                        depart, arrive, offer.costCents()
                );
                itineraries.add(new Itinerary(
                        List.of(leg), offer.costCents(), arrive - depart,
                        depart, arrive, 1, 0L, 0L
                ));
            }
            return itineraries;
        } catch (IOException | InterruptedException | RuntimeException e) {
            return List.of();
        }
    }

    private String resolveIata(String code) {
        if (graph.findByCode(code).filter(location -> location.type() == com.roamgraph.model.LocationType.AIRPORT).isPresent()) {
            return code.toUpperCase();
        }
        return switch (code.toLowerCase()) {
            case "wroclaw" -> "WRO";
            case "katowice" -> "KTW";
            case "berlin" -> "BER";
            case "prague" -> "PRG";
            case "madrid" -> "MAD";
            case "milan" -> "BGY";
            case "marseille" -> "MRS";
            case "santiago" -> "SCL";
            case "arica" -> "ARI";
            default -> null;
        };
    }

    public void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @FunctionalInterface
    private interface JsonSupplier {
        String get() throws Exception;
    }

    private static void handle(HttpExchange ex, JsonSupplier bodySupplier) throws IOException {
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");

        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(204, -1);
            ex.close();
            return;
        }

        int status = 200;
        String body;
        try {
            body = bodySupplier.get();
        } catch (IllegalArgumentException e) {
            status = 400;
            body = "{\"error\":" + JsonUtil.escape(e.getMessage()) + "}";
        } catch (Exception e) {
            status = 500;
            body = "{\"error\":" + JsonUtil.escape(e.getMessage()) + "}";
        }

        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static SearchOptions buildOutboundOptions(Map<String, String> q) {
        String start = parseIsoInstant(q, "departStart", DEFAULT_OUT_START);
        String end = parseIsoInstant(q, "departEnd", DEFAULT_OUT_END);
        String arrive = parseIsoInstant(q, "latestArrive", DEFAULT_OUT_ARRIVE);
        validateWindow(start, end, arrive);
        parseProviders(q);
        long maxGround = parseLongBound(q, "maxGroundMinutes", 480L, 60L, 960L);
        long minBuffer = parseLongBound(q, "minAirportBufferMinutes", 120L, 30L, 360L);
        long maxCostCents = parseOptionalCost(q);
        return SearchOptions.builder(start, end)
                .latestArrive(arrive)
                .maxGroundMinutes(maxGround)
                .minAirportTransferMinutes(minBuffer)
                .maxCostCents(maxCostCents)
                .allowedModes(parseAllowedModes(q))
                .preference(parsePreference(q))
                .build();
    }

    private static SearchOptions buildInboundOptions(Map<String, String> q) {
        String start = parseIsoInstant(q, "returnStart", DEFAULT_IN_START);
        String end = parseIsoInstant(q, "returnEnd", DEFAULT_IN_END);
        String arrive = parseIsoInstant(q, "returnLatestArrive", DEFAULT_IN_ARRIVE);
        validateWindow(start, end, arrive);
        parseProviders(q);
        long maxGround = parseLongBound(q, "maxGroundMinutes", 480L, 60L, 960L);
        long minBuffer = parseLongBound(q, "minAirportBufferMinutes", 120L, 30L, 360L);
        long maxCostCents = parseOptionalCost(q);
        return SearchOptions.builder(start, end)
                .latestArrive(arrive)
                .maxGroundMinutes(maxGround)
                .minAirportTransferMinutes(minBuffer)
                .maxCostCents(maxCostCents)
                .allowedModes(parseAllowedModes(q))
                .preference(parsePreference(q))
                .build();
    }

    private static String parseIsoInstant(Map<String, String> q, String name, String defaultValue) {
        String value = q.getOrDefault(name, defaultValue);
        try {
            Instant.parse(value);
            return value;
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Invalid ISO-8601 UTC date for " + name + ": " + value);
        }
    }

    private static void validateWindow(String start, String end, String latestArrive) {
        Instant startInstant = Instant.parse(start);
        Instant endInstant = Instant.parse(end);
        Instant arriveInstant = Instant.parse(latestArrive);
        if (startInstant.isAfter(endInstant)) {
            throw new IllegalArgumentException("Departure window start must be before or equal to departure window end");
        }
        if (endInstant.isAfter(arriveInstant)) {
            throw new IllegalArgumentException("Latest arrival must be after the departure window end");
        }
    }

    private static long parseOptionalCost(Map<String, String> q) {
        String value = q.get("maxCostCents");
        if (value == null || value.isBlank()) return Long.MAX_VALUE;
        try {
            long cents = Long.parseLong(value);
            if (cents < 1 || cents > 100_000_000L) {
                throw new IllegalArgumentException("Parameter maxCostCents must be between 1 and 100000000");
            }
            return cents;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid numeric value for maxCostCents");
        }
    }

    private static long parseLongBound(Map<String, String> q, String name, long defaultValue, long min, long max) {
        try {
            long value = Long.parseLong(q.getOrDefault(name, Long.toString(defaultValue)));
            if (value < min || value > max) {
                throw new IllegalArgumentException("Parameter " + name + " must be between " + min + " and " + max);
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid numeric value for " + name);
        }
    }

    private static double parseDoubleBound(Map<String, String> q, String name, double defaultValue, double min, double max) {
        try {
            double value = Double.parseDouble(q.getOrDefault(name, Double.toString(defaultValue)));
            if (!Double.isFinite(value) || value < min || value > max) {
                throw new IllegalArgumentException("Parameter " + name + " must be between " + min + " and " + max);
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid numeric value for " + name);
        }
    }

    private static double parseCoordinate(String value, double min, double max, String name) {
        try {
            double coordinate = Double.parseDouble(value);
            if (!Double.isFinite(coordinate) || coordinate < min || coordinate > max) {
                throw new IllegalArgumentException("Parameter " + name + " must be between " + min + " and " + max);
            }
            return coordinate;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid coordinate for " + name);
        }
    }

    private static Set<TransportMode> parseAllowedModes(Map<String, String> q) {
        String filter = q.getOrDefault("transport", "ALL").toUpperCase();
        return switch (filter) {
            case "BUS" -> EnumSet.of(TransportMode.BUS, TransportMode.LOCAL_TRANSFER);
            case "TRAIN" -> EnumSet.of(TransportMode.TRAIN, TransportMode.LOCAL_TRANSFER);
            case "GROUND" -> EnumSet.of(TransportMode.BUS, TransportMode.TRAIN, TransportMode.LOCAL_TRANSFER);
            case "FLIGHT" -> EnumSet.of(TransportMode.FLIGHT, TransportMode.LOCAL_TRANSFER);
            case "ALL" -> EnumSet.allOf(TransportMode.class);
            default -> throw new IllegalArgumentException("Invalid transport filter: " + filter);
        };
    }

    private static Set<String> parseProviders(Map<String, String> q) {
        Set<String> known = Set.of("sample", "csv", "amadeus", "flixbus", "gtfs");
        String value = q.get("providers");
        if (value == null || value.isBlank()) {
            return Set.of("sample");
        }
        Set<String> selected = new LinkedHashSet<>();
        for (String id : value.split(",")) {
            String normalized = id.trim().toLowerCase();
            if (!known.contains(normalized)) {
                throw new IllegalArgumentException("Invalid provider id: " + normalized);
            }
            selected.add(normalized);
        }
        if (selected.isEmpty()) {
            throw new IllegalArgumentException("At least one provider must be selected");
        }
        return selected;
    }

    private static SearchOptions.SearchPreference parsePreference(Map<String, String> q) {
        String value = q.getOrDefault("preference", "PARETO").toUpperCase();
        return switch (value) {
            case "CHEAPEST" -> SearchOptions.SearchPreference.CHEAPEST;
            case "FASTEST" -> SearchOptions.SearchPreference.FASTEST;
            case "PARETO" -> SearchOptions.SearchPreference.PARETO;
            default -> throw new IllegalArgumentException("Invalid search preference: " + value);
        };
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> params = new HashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return params;
        }
        for (String pair : rawQuery.split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0) {
                String k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8);
                String v = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
                params.put(k, v);
            }
        }
        return params;
    }

    private static String requireParam(Map<String, String> q, String name) {
        String val = q.get(name);
        if (val == null || val.isBlank()) {
            throw new IllegalArgumentException("Missing required query parameter: " + name);
        }
        return val;
    }
}
