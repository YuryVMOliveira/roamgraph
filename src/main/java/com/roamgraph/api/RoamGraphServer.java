package com.roamgraph.api;

import com.roamgraph.data.SampleData;
import com.roamgraph.engine.ParetoRouter;
import com.roamgraph.engine.SearchOptions;
import com.roamgraph.graph.MultimodalGraph;
import com.roamgraph.model.Itinerary;
import com.roamgraph.model.Location;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;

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

    public RoamGraphServer(MultimodalGraph graph) {
        this.graph = graph;
        this.router = new ParetoRouter(graph);
    }

    public static void main(String[] args) throws IOException {
        Locale.setDefault(Locale.US);
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8080;
        MultimodalGraph graph = SampleData.buildSampleGraph();
        RoamGraphServer app = new RoamGraphServer(graph);
        app.start(port);
    }

    public void start(int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());

        server.createContext("/api/health", ex -> handle(ex, () ->
                String.format(Locale.US, "{\"status\":\"ok\",\"nodes\":%d,\"edges\":%d}",
                        graph.nodeCount(), graph.edgeCount())));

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
            long t0 = System.nanoTime();
            List<Itinerary> routes = router.findBestRoutes(origin, dest, opts);
            double ms = (System.nanoTime() - t0) / 1_000_000.0;
            return String.format(Locale.US, "{\"latencyMs\":%.3f,\"routes\":%s}",
                    ms, JsonUtil.itinerariesToJson(routes));
        }));

        server.createContext("/api/explore", ex -> handle(ex, () -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String origin = requireParam(q, "origin");
            String excludeCountry = q.get("excludeCountry");
            SearchOptions outOpts = buildOutboundOptions(q);
            SearchOptions inOpts = buildInboundOptions(q);
            long t0 = System.nanoTime();
            List<ParetoRouter.RoundTripOption> options =
                    router.exploreRoundTrips(origin, excludeCountry, outOpts, inOpts);
            double ms = (System.nanoTime() - t0) / 1_000_000.0;
            return String.format(Locale.US, "{\"latencyMs\":%.3f,\"options\":%s}",
                    ms, JsonUtil.roundTripsToJson(options));
        }));

        server.createContext("/api/gateways", ex -> handle(ex, () -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String origin = requireParam(q, "origin");
            double radiusKm = Double.parseDouble(q.getOrDefault("radiusKm", "250"));
            SearchOptions opts = buildOutboundOptions(q);
            long t0 = System.nanoTime();
            List<ParetoRouter.GatewayOption> gateways;
            if (q.containsKey("target")) {
                gateways = router.findCheapestGateways(origin, q.get("target"), radiusKm, opts);
            } else {
                double lat = Double.parseDouble(requireParam(q, "lat"));
                double lon = Double.parseDouble(requireParam(q, "lon"));
                gateways = router.findCheapestAirportsNearPoint(origin, lat, lon, radiusKm, opts);
            }
            double ms = (System.nanoTime() - t0) / 1_000_000.0;
            return String.format(Locale.US, "{\"latencyMs\":%.3f,\"gateways\":%s}",
                    ms, JsonUtil.gatewaysToJson(gateways));
        }));

        server.createContext("/api/region", ex -> handle(ex, () -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String origin = requireParam(q, "origin");
            double minLat = Double.parseDouble(requireParam(q, "minLat"));
            double maxLat = Double.parseDouble(requireParam(q, "maxLat"));
            double minLon = Double.parseDouble(requireParam(q, "minLon"));
            double maxLon = Double.parseDouble(requireParam(q, "maxLon"));
            SearchOptions opts = buildOutboundOptions(q);
            long t0 = System.nanoTime();
            List<Itinerary> routes = router.exploreInBoundingBox(origin, minLat, maxLat, minLon, maxLon, opts);
            double ms = (System.nanoTime() - t0) / 1_000_000.0;
            return String.format(Locale.US, "{\"latencyMs\":%.3f,\"routes\":%s}",
                    ms, JsonUtil.itinerariesToJson(routes));
        }));

        server.start();
        System.out.printf("RoamGraph REST API listening on http://localhost:%d (%d nodes, %d edges)%n",
                port, graph.nodeCount(), graph.edgeCount());
    }

    @FunctionalInterface
    private interface JsonSupplier {
        String get() throws Exception;
    }

    private static void handle(HttpExchange ex, JsonSupplier bodySupplier) throws IOException {
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, OPTIONS");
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
        String start = q.getOrDefault("departStart", DEFAULT_OUT_START);
        String end = q.getOrDefault("departEnd", DEFAULT_OUT_END);
        String arrive = q.getOrDefault("latestArrive", DEFAULT_OUT_ARRIVE);
        long maxGround = Long.parseLong(q.getOrDefault("maxGroundMinutes", "480"));
        long minBuffer = Long.parseLong(q.getOrDefault("minAirportBufferMinutes", "120"));
        return SearchOptions.builder(start, end)
                .latestArrive(arrive)
                .maxGroundMinutes(maxGround)
                .minAirportTransferMinutes(minBuffer)
                .build();
    }

    private static SearchOptions buildInboundOptions(Map<String, String> q) {
        String start = q.getOrDefault("returnStart", DEFAULT_IN_START);
        String end = q.getOrDefault("returnEnd", DEFAULT_IN_END);
        String arrive = q.getOrDefault("returnLatestArrive", DEFAULT_IN_ARRIVE);
        long maxGround = Long.parseLong(q.getOrDefault("maxGroundMinutes", "480"));
        long minBuffer = Long.parseLong(q.getOrDefault("minAirportBufferMinutes", "120"));
        return SearchOptions.builder(start, end)
                .latestArrive(arrive)
                .maxGroundMinutes(maxGround)
                .minAirportTransferMinutes(minBuffer)
                .build();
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
