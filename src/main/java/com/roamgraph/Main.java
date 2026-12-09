package com.roamgraph;

import com.roamgraph.data.CsvGraphLoader;
import com.roamgraph.engine.ParetoRouter;
import com.roamgraph.engine.SearchOptions;
import com.roamgraph.graph.MultimodalGraph;
import com.roamgraph.model.Itinerary;

import java.util.List;
import java.util.Locale;

/**
 * CLI demo and micro-benchmark showcasing the three core travel optimization scenarios.
 */
public final class Main {

    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        MultimodalGraph graph = CsvGraphLoader.loadConfiguredOrSample();
        ParetoRouter router = new ParetoRouter(graph);

        System.out.printf("Graph loaded: %d locations, %d scheduled edges%n%n",
                graph.nodeCount(), graph.edgeCount());

        runBerlinToMadrid(router);
        runWroclawExplore(router);
        runMarseilleGateways(router);
        runAricaGateways(router);
        runBenchmark(router);
    }

    private static void runBerlinToMadrid(ParetoRouter router) {
        System.out.println("=== 1) BERLIN -> MADRID (Pareto Frontier: Bus+Flight vs Direct) ===");
        SearchOptions opts = SearchOptions.builder("2026-12-05T05:00:00Z", "2026-12-05T12:00:00Z")
                .latestArrive("2026-12-05T23:59:00Z")
                .build();

        List<Itinerary> routes = router.findBestRoutes("berlin", "madrid", opts);
        printItineraries(routes);
    }

    private static void runWroclawExplore(ParetoRouter router) {
        System.out.println("=== 2) WROCLAW -> OUTRO PAIS BARATO (Ida e Volta: 5 a 10 de Dezembro) ===");
        SearchOptions outbound = SearchOptions.builder("2026-12-05T05:00:00Z", "2026-12-05T14:00:00Z")
                .latestArrive("2026-12-05T23:59:00Z")
                .build();
        SearchOptions inbound = SearchOptions.builder("2026-12-09T06:00:00Z", "2026-12-10T16:00:00Z")
                .latestArrive("2026-12-10T23:59:00Z")
                .build();

        List<ParetoRouter.RoundTripOption> options =
                router.exploreRoundTrips("wroclaw", "PL", outbound, inbound);

        for (ParetoRouter.RoundTripOption opt : options) {
            System.out.printf("Destino: %s (%s) | Total Ida+Volta: R$ %.2f%n",
                    opt.destination().name(), opt.destination().countryCode(), opt.totalCostBrl());
            System.out.print("  [IDA]   ");
            printSummary(opt.outbound());
            System.out.print("  [VOLTA] ");
            printSummary(opt.inbound());
        }
        System.out.println();
    }

    private static void runMarseilleGateways(ParetoRouter router) {
        System.out.println("=== 3A) QUAL AEROPORTO MAIS BARATO PARA CHEGAR EM MARSELHA (saindo de Berlim, raio 220 km) ===");
        SearchOptions opts = SearchOptions.builder("2026-12-05T05:00:00Z", "2026-12-05T12:00:00Z")
                .latestArrive("2026-12-05T23:59:00Z")
                .build();

        List<ParetoRouter.GatewayOption> gateways =
                router.findCheapestGateways("berlin", "marseille", 220.0, opts);
        for (ParetoRouter.GatewayOption g : gateways) {
            System.out.printf("Aeroporto: %s (%s) [%.1f km de Marselha] | Total: R$ %.2f | %s%n",
                    g.gatewayAirport().code(), g.gatewayAirport().name(),
                    g.airportToTargetKm(), g.fullItinerary().totalCostBrl(),
                    formatDuration(g.fullItinerary().totalDurationMinutes()));
        }
        System.out.println();
    }

    private static void runAricaGateways(ParetoRouter router) {
        System.out.println("=== 3B) QUAL AEROPORTO MAIS BARATO PARA CHEGAR EM ARICA (saindo de Santiago, raio 260 km) ===");
        SearchOptions opts = SearchOptions.builder("2026-12-05T05:00:00Z", "2026-12-05T12:00:00Z")
                .latestArrive("2026-12-05T23:59:00Z")
                .build();

        List<ParetoRouter.GatewayOption> gateways =
                router.findCheapestGateways("santiago", "arica", 260.0, opts);
        for (ParetoRouter.GatewayOption g : gateways) {
            System.out.printf("Aeroporto: %s (%s) [%.1f km de Arica] | Total: R$ %.2f | %s%n",
                    g.gatewayAirport().code(), g.gatewayAirport().name(),
                    g.airportToTargetKm(), g.fullItinerary().totalCostBrl(),
                    formatDuration(g.fullItinerary().totalDurationMinutes()));
        }
        System.out.println();
    }

    private static void runBenchmark(ParetoRouter router) {
        SearchOptions opts = SearchOptions.builder("2026-12-05T05:00:00Z", "2026-12-05T14:00:00Z")
                .latestArrive("2026-12-05T23:59:00Z")
                .build();
        // Warmup JIT
        for (int i = 0; i < 2_000; i++) {
            router.findBestRoutes("berlin", "madrid", opts);
        }
        int iterations = 10_000;
        long startNs = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            router.findBestRoutes("berlin", "madrid", opts);
        }
        long elapsedNs = System.nanoTime() - startNs;
        double avgMicros = (elapsedNs / 1_000.0) / iterations;
        System.out.printf("=== BENCHMARK (%d runs after JIT warmup): %.2f us/query ===%n", iterations, avgMicros);
    }

    private static void printItineraries(List<Itinerary> routes) {
        for (int i = 0; i < routes.size(); i++) {
            System.out.printf("Opcao %d: ", i + 1);
            printSummary(routes.get(i));
            for (Itinerary.Leg leg : routes.get(i).legs()) {
                System.out.printf("   - [%s] %s -> %s (%s) | %s | R$ %.2f%n",
                        leg.mode(), leg.from().code(), leg.to().code(),
                        leg.carrier(), leg.formattedSchedule(), leg.costCents() / 100.0);
            }
        }
        System.out.println();
    }

    private static void printSummary(Itinerary it) {
        System.out.printf("R$ %.2f | Duracao: %s | Voos: %d | Min Buffer: %dm%n",
                it.totalCostBrl(),
                formatDuration(it.totalDurationMinutes()),
                it.flightLegsCount(),
                it.minTransferBufferMinutes());
    }

    private static String formatDuration(long minutes) {
        return (minutes / 60) + "h" + String.format("%02dm", minutes % 60);
    }
}
