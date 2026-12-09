package com.roamgraph.engine;

import com.roamgraph.graph.MultimodalGraph;
import com.roamgraph.model.Itinerary;
import com.roamgraph.model.Location;
import com.roamgraph.model.LocationType;
import com.roamgraph.model.TransportMode;
import com.roamgraph.spatial.SpatialIndex;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Multi-criteria time-dependent Pareto search engine over {@link MultimodalGraph}.
 *
 * <p>Computes non-dominated itineraries optimizing total cost and total travel duration
 * simultaneously, while enforcing self-transfer safety buffers and ground-time bounds.
 */
public final class ParetoRouter {

    private final MultimodalGraph graph;

    public ParetoRouter(MultimodalGraph graph) {
        this.graph = graph;
    }

    /**
     * Compact search state stored per non-dominated path prefix.
     */
    private static final class Label {
        final int nodeId;
        final Label parent;
        final int viaEdgeIdx;
        final long tripStartMin;
        final long arriveMin;
        final long costCents;
        final long groundMinutes;
        final long minBufferMinutes;
        final int legs;
        final int flights;
        final TransportMode lastMode;
        boolean dominated;

        Label(
                int nodeId,
                Label parent,
                int viaEdgeIdx,
                long tripStartMin,
                long arriveMin,
                long costCents,
                long groundMinutes,
                long minBufferMinutes,
                int legs,
                int flights,
                TransportMode lastMode
        ) {
            this.nodeId = nodeId;
            this.parent = parent;
            this.viaEdgeIdx = viaEdgeIdx;
            this.tripStartMin = tripStartMin;
            this.arriveMin = arriveMin;
            this.costCents = costCents;
            this.groundMinutes = groundMinutes;
            this.minBufferMinutes = minBufferMinutes;
            this.legs = legs;
            this.flights = flights;
            this.lastMode = lastMode;
        }

        long durationMinutes() {
            return legs == 0 ? 0L : (arriveMin - tripStartMin);
        }
    }

    public record RoundTripOption(
            Location destination,
            Itinerary outbound,
            Itinerary inbound,
            long totalCostCents
    ) {
        public double totalCostBrl() {
            return totalCostCents / 100.0;
        }
    }

    public record GatewayOption(
            Location gatewayAirport,
            double airportToTargetKm,
            Itinerary fullItinerary
    ) {
    }

    /**
     * Finds Pareto-optimal itineraries between a single origin and destination.
     */
    public List<Itinerary> findBestRoutes(String originCode, String destCode, SearchOptions options) {
        int originId = graph.requireId(originCode);
        int destId = graph.requireId(destCode);
        Map<Integer, List<Label>> settled = runMultiLabelSearch(originId, destId, options);
        return extractFinalPareto(settled.getOrDefault(destId, List.of()), options.maxResultsPerDestination(), options);
    }

    /**
     * Single-source exploratory search: finds Pareto-optimal routes from {@code originCode}
     * to all reachable {@link LocationType#CITY} destinations matching the country filter.
     */
    public Map<Location, List<Itinerary>> exploreDestinations(
            String originCode,
            String excludeCountryCode,
            SearchOptions options
    ) {
        int originId = graph.requireId(originCode);
        Map<Integer, List<Label>> settled = runMultiLabelSearch(originId, -1, options);

        Map<Location, List<Itinerary>> results = new HashMap<>();
        String excluded = excludeCountryCode == null ? null : excludeCountryCode.toUpperCase();

        for (Map.Entry<Integer, List<Label>> entry : settled.entrySet()) {
            int nodeId = entry.getKey();
            if (nodeId == originId) {
                continue;
            }
            Location loc = graph.location(nodeId);
            if (loc.type() != LocationType.CITY) {
                continue;
            }
            if (excluded != null && excluded.equals(loc.countryCode())) {
                continue;
            }
            List<Itinerary> pareto = extractFinalPareto(entry.getValue(), options.maxResultsPerDestination(), options);
            if (!pareto.isEmpty()) {
                results.put(loc, pareto);
            }
        }
        return results;
    }

    /**
     * Finds cheapest foreign round-trip options within an overall date window
     * (e.g. "I'm in Wroclaw, free Dec 5-10, want something cheap abroad").
     */
    public List<RoundTripOption> exploreRoundTrips(
            String originCode,
            String excludeCountryCode,
            SearchOptions outboundOptions,
            SearchOptions inboundOptions
    ) {
        Map<Location, List<Itinerary>> outboundByDest =
                exploreDestinations(originCode, excludeCountryCode, outboundOptions);

        List<RoundTripOption> options = new ArrayList<>();
        for (Map.Entry<Location, List<Itinerary>> entry : outboundByDest.entrySet()) {
            Location dest = entry.getKey();
            List<Itinerary> inboundRoutes = findBestRoutes(dest.code(), originCode, inboundOptions);
            if (inboundRoutes.isEmpty()) {
                continue;
            }
            RoundTripOption bestPair = null;
            for (Itinerary out : entry.getValue()) {
                for (Itinerary in : inboundRoutes) {
                    if (in.departureEpochMin() >= out.arrivalEpochMin() + 12L * 60L) {
                        long totalCost = out.totalCostCents() + in.totalCostCents();
                        if (bestPair == null || totalCost < bestPair.totalCostCents()) {
                            bestPair = new RoundTripOption(dest, out, in, totalCost);
                        }
                    }
                }
            }
            if (bestPair != null) {
                options.add(bestPair);
            }
        }

        options.sort(Comparator.comparingLong(RoundTripOption::totalCostCents));
        return options;
    }

    /**
     * Ranks the cheapest arrival airports within {@code maxGatewayRadiusKm} of {@code targetCode}
     * by evaluating full multimodal routes {@code origin -> ... -> gatewayAirport -> ... -> target}.
     */
    public List<GatewayOption> findCheapestGateways(
            String originCode,
            String targetCode,
            double maxGatewayRadiusKm,
            SearchOptions options
    ) {
        Location target = graph.location(graph.requireId(targetCode));
        List<SpatialIndex.NearbyResult> nearbyAirports = graph.spatialIndex().findWithinRadius(
                target.lat(), target.lon(), maxGatewayRadiusKm, LocationType.AIRPORT
        );

        Map<Integer, Double> airportDistMap = new HashMap<>();
        for (SpatialIndex.NearbyResult r : nearbyAirports) {
            airportDistMap.put(r.location().id(), r.distanceKm());
        }

        List<Itinerary> endToEnd = findBestRoutes(originCode, targetCode, options);
        List<GatewayOption> gateways = new ArrayList<>();
        Set<Integer> seenAirports = new HashSet<>();

        for (Itinerary it : endToEnd) {
            Location lastAirport = null;
            for (int i = it.legs().size() - 1; i >= 0; i--) {
                Itinerary.Leg leg = it.legs().get(i);
                if (leg.mode() == TransportMode.FLIGHT) {
                    lastAirport = leg.to();
                    break;
                }
            }
            if (lastAirport != null && airportDistMap.containsKey(lastAirport.id())) {
                if (seenAirports.add(lastAirport.id())) {
                    gateways.add(new GatewayOption(
                            lastAirport,
                            airportDistMap.get(lastAirport.id()),
                            it
                    ));
                }
            }
        }

        gateways.sort(Comparator.comparingLong(g -> g.fullItinerary().totalCostCents()));
        return gateways;
    }

    /**
     * Finds cheapest arrival airports near an arbitrary map coordinate {@code (targetLat, targetLon)}
     * by running a single multi-label search from {@code originCode} and ranking reachable airports
     * inside {@code maxRadiusKm}.
     */
    public List<GatewayOption> findCheapestAirportsNearPoint(
            String originCode,
            double targetLat,
            double targetLon,
            double maxRadiusKm,
            SearchOptions options
    ) {
        int originId = graph.requireId(originCode);
        List<SpatialIndex.NearbyResult> nearbyAirports = graph.spatialIndex().findWithinRadius(
                targetLat, targetLon, maxRadiusKm, LocationType.AIRPORT
        );
        if (nearbyAirports.isEmpty()) {
            return List.of();
        }

        Map<Integer, List<Label>> settled = runMultiLabelSearch(originId, -1, options);
        List<GatewayOption> gateways = new ArrayList<>();

        for (SpatialIndex.NearbyResult nearby : nearbyAirports) {
            int airportId = nearby.location().id();
            List<Itinerary> pareto = extractFinalPareto(settled.getOrDefault(airportId, List.of()), 1, options);
            if (!pareto.isEmpty()) {
                gateways.add(new GatewayOption(nearby.location(), nearby.distanceKm(), pareto.getFirst()));
            }
        }
        gateways.sort(Comparator.comparingLong(g -> g.fullItinerary().totalCostCents()));
        return gateways;
    }

    /**
     * Explores cheapest reachable cities or airports inside a map bounding box.
     */
    public List<Itinerary> exploreInBoundingBox(
            String originCode,
            double minLat,
            double maxLat,
            double minLon,
            double maxLon,
            SearchOptions options
    ) {
        int originId = graph.requireId(originCode);
        List<Location> inBox = graph.spatialIndex().findWithinBoundingBox(minLat, maxLat, minLon, maxLon, null);
        if (inBox.isEmpty()) {
            return List.of();
        }

        Map<Integer, List<Label>> settled = runMultiLabelSearch(originId, -1, options);
        List<Itinerary> bestPerDest = new ArrayList<>();
        for (Location loc : inBox) {
            if (loc.id() == originId) {
                continue;
            }
            List<Itinerary> pareto = extractFinalPareto(settled.getOrDefault(loc.id(), List.of()), 1, options);
            if (!pareto.isEmpty()) {
                bestPerDest.add(pareto.getFirst());
            }
        }
        bestPerDest.sort(Comparator.comparingLong(Itinerary::totalCostCents));
        return bestPerDest;
    }

    private Map<Integer, List<Label>> runMultiLabelSearch(int originId, int targetId, SearchOptions options) {
        PriorityQueue<Label> pq = new PriorityQueue<>(
                Comparator.comparingLong((Label l) -> l.costCents)
                        .thenComparingLong(Label::durationMinutes)
                        .thenComparingLong(l -> l.arriveMin)
        );

        Map<Integer, List<Label>> nodeLabels = new HashMap<>();
        Label seed = new Label(
                originId, null, -1,
                0L, options.earliestDepartEpochMin(),
                0L, 0L, Long.MAX_VALUE,
                0, 0, null
        );
        pq.add(seed);

        long bestTargetFastCost = Long.MAX_VALUE;

        while (!pq.isEmpty()) {
            Label cur = pq.poll();
            if (cur.dominated) {
                continue;
            }
            if (cur.costCents > options.maxCostCents()) {
                continue;
            }
            if (targetId >= 0 && cur.nodeId == targetId) {
                continue; // Do not expand beyond the single point-to-point destination
            }
            if (cur.legs >= options.maxLegs()) {
                continue;
            }

            long minAllowedDepart;
            long maxAllowedDepart;
            if (cur.legs == 0) {
                minAllowedDepart = options.earliestDepartEpochMin();
                maxAllowedDepart = options.latestDepartEpochMin();
            } else {
                minAllowedDepart = cur.arriveMin;
                maxAllowedDepart = Math.min(
                        options.latestArriveEpochMin(),
                        cur.arriveMin + options.maxLayoverMinutes()
                );
            }

            int startEdge = graph.firstEdgeAtOrAfter(cur.nodeId, minAllowedDepart);
            int endEdge = graph.edgeEnd(cur.nodeId);

            for (int e = startEdge; e < endEdge; e++) {
                long dep = graph.departMin(e);
                if (dep > maxAllowedDepart) {
                    break; // Edges are sorted by departure time ascending
                }
                long arr = graph.arriveMin(e);
                if (arr > options.latestArriveEpochMin()) {
                    continue;
                }

                TransportMode mode = graph.mode(e);
                if (!options.allowedModes().contains(mode)) {
                    continue;
                }
                long requiredBuffer = 0L;
                long actualBuffer = Long.MAX_VALUE;

                if (cur.legs > 0) {
                    if (mode == TransportMode.FLIGHT) {
                        requiredBuffer = options.minAirportTransferMinutes();
                    } else if (cur.lastMode == TransportMode.FLIGHT) {
                        requiredBuffer = (mode == TransportMode.LOCAL_TRANSFER)
                                ? options.minGroundTransferMinutes()
                                : options.minAirportTransferMinutes();
                    } else {
                        requiredBuffer = options.minGroundTransferMinutes();
                    }
                    actualBuffer = dep - cur.arriveMin;
                    if (actualBuffer < requiredBuffer) {
                        continue;
                    }
                }

                int nextNode = graph.target(e);
                if (containsNode(cur, nextNode)) {
                    continue; // Avoid cycles
                }

                long edgeDuration = arr - dep;
                long newGround = cur.groundMinutes + (mode.isGround() ? edgeDuration : 0L);
                if (newGround > options.maxGroundMinutes()) {
                    continue;
                }

                long newCost = cur.costCents + graph.costCents(e);
                if (newCost > options.maxCostCents()) {
                    continue;
                }

                long newStart = (cur.legs == 0) ? dep : cur.tripStartMin;
                long newMinBuffer = Math.min(cur.minBufferMinutes, actualBuffer);
                int newFlights = cur.flights + (mode == TransportMode.FLIGHT ? 1 : 0);

                Label candidate = new Label(
                        nextNode, cur, e,
                        newStart, arr, newCost,
                        newGround, newMinBuffer,
                        cur.legs + 1, newFlights, mode
                );

                List<Label> existing = nodeLabels.computeIfAbsent(nextNode, k -> new ArrayList<>(4));
                if (isDominated(candidate, existing)) {
                    continue;
                }
                pruneDominatedBy(candidate, existing);
                existing.add(candidate);
                pq.add(candidate);

                if (nextNode == targetId && newCost < bestTargetFastCost) {
                    bestTargetFastCost = newCost;
                }
            }
        }
        return nodeLabels;
    }

    private static boolean containsNode(Label label, int nodeId) {
        Label p = label;
        while (p != null) {
            if (p.nodeId == nodeId) {
                return true;
            }
            p = p.parent;
        }
        return false;
    }

    /**
     * Exact time-dependent dominance: {@code a} dominates {@code b} at an intermediate node
     * only if {@code a} costs no more, arrives no later (preserving all future departures),
     * and departed no earlier ({@code a.tripStartMin >= b.tripStartMin}, guaranteeing shorter
     * or equal duration for every possible future extension), with no more ground time or legs.
     */
    private static boolean dominates(Label a, Label b) {
        return a.costCents <= b.costCents
                && a.arriveMin <= b.arriveMin
                && a.tripStartMin >= b.tripStartMin
                && a.groundMinutes <= b.groundMinutes
                && a.legs <= b.legs;
    }

    private static boolean isDominated(Label candidate, List<Label> existing) {
        for (Label e : existing) {
            if (!e.dominated && dominates(e, candidate)) {
                return true;
            }
        }
        return false;
    }

    private static void pruneDominatedBy(Label candidate, List<Label> existing) {
        for (Label e : existing) {
            if (!e.dominated && dominates(candidate, e)) {
                e.dominated = true;
            }
        }
        existing.removeIf(l -> l.dominated);
    }

    /**
     * At the final destination, arrival time no longer constrains onward transfers,
     * so we collapse labels to the clean 2D Pareto frontier (Total Cost vs Total Duration).
     */
    private List<Itinerary> extractFinalPareto(List<Label> rawLabels, int limit, SearchOptions options) {
        if (rawLabels.isEmpty()) {
            return List.of();
        }
        List<Label> sorted = new ArrayList<>(rawLabels);
        if (options.preference() == SearchOptions.SearchPreference.CHEAPEST) {
            sorted.sort(Comparator.comparingLong((Label l) -> l.costCents)
                    .thenComparingLong(Label::durationMinutes));
        } else if (options.preference() == SearchOptions.SearchPreference.FASTEST) {
            sorted.sort(Comparator.comparingLong(Label::durationMinutes)
                    .thenComparingLong((Label l) -> l.costCents));
        } else {
            sorted.sort(Comparator.comparingLong((Label l) -> l.costCents)
                    .thenComparingLong(Label::durationMinutes));
        }

        List<Label> frontier = new ArrayList<>();
        if (options.preference() != SearchOptions.SearchPreference.PARETO) {
            for (Label l : sorted) {
                frontier.add(l);
                if (frontier.size() >= limit) break;
            }
        } else {
            long bestDurationSoFar = Long.MAX_VALUE;
            for (Label l : sorted) {
                long dur = l.durationMinutes();
                if (dur < bestDurationSoFar) {
                    frontier.add(l);
                    bestDurationSoFar = dur;
                    if (frontier.size() >= limit) break;
                }
            }
        }

        List<Itinerary> result = new ArrayList<>(frontier.size());
        for (Label l : frontier) {
            result.add(reconstruct(l));
        }
        return result;
    }

    private Itinerary reconstruct(Label tail) {
        List<Itinerary.Leg> reversed = new ArrayList<>(tail.legs);
        Label cur = tail;
        while (cur.parent != null) {
            int e = cur.viaEdgeIdx;
            reversed.add(new Itinerary.Leg(
                    graph.location(cur.parent.nodeId),
                    graph.location(cur.nodeId),
                    graph.mode(e),
                    graph.carrier(e),
                    graph.departMin(e),
                    graph.arriveMin(e),
                    graph.costCents(e)
            ));
            cur = cur.parent;
        }
        List<Itinerary.Leg> legs = reversed.reversed();
        long minBuffer = tail.minBufferMinutes == Long.MAX_VALUE ? 0L : tail.minBufferMinutes;
        return new Itinerary(
                legs,
                tail.costCents,
                tail.durationMinutes(),
                tail.tripStartMin,
                tail.arriveMin,
                tail.flights,
                tail.groundMinutes,
                minBuffer
        );
    }
}
