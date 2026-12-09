package com.roamgraph.api;

import com.roamgraph.engine.ParetoRouter;
import com.roamgraph.model.Itinerary;
import com.roamgraph.model.Location;
import com.roamgraph.providers.ProviderStatus;
import com.roamgraph.providers.AmadeusFlightProvider;
import com.roamgraph.providers.GtfsDataProvider;

import java.util.List;
import java.util.Locale;

/**
 * Lightweight zero-dependency JSON serializer for the RoamGraph REST API.
 */
public final class JsonUtil {

    private JsonUtil() {
    }

    public static String escape(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(s.length() + 8);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format(Locale.US, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    public static String locationToJson(Location l) {
        return String.format(
                Locale.US,
                "{\"id\":%d,\"code\":%s,\"name\":%s,\"countryCode\":%s,\"lat\":%.6f,\"lon\":%.6f,\"type\":%s}",
                l.id(),
                escape(l.code()),
                escape(l.name()),
                escape(l.countryCode()),
                l.lat(),
                l.lon(),
                escape(l.type().name())
        );
    }

    public static String locationsToJson(List<Location> locations) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < locations.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(locationToJson(locations.get(i)));
        }
        return sb.append(']').toString();
    }

    public static String itineraryToJson(Itinerary it) {
        StringBuilder sb = new StringBuilder(512);
        sb.append('{');
        sb.append("\"origin\":").append(locationToJson(it.origin())).append(',');
        sb.append("\"destination\":").append(locationToJson(it.destination())).append(',');
        sb.append("\"totalCostCents\":").append(it.totalCostCents()).append(',');
        sb.append(String.format(Locale.US, "\"totalCostBrl\":%.2f,", it.totalCostBrl()));
        sb.append("\"totalDurationMinutes\":").append(it.totalDurationMinutes()).append(',');
        sb.append("\"departureEpochMin\":").append(it.departureEpochMin()).append(',');
        sb.append("\"arrivalEpochMin\":").append(it.arrivalEpochMin()).append(',');
        sb.append("\"flightLegsCount\":").append(it.flightLegsCount()).append(',');
        sb.append("\"groundDurationMinutes\":").append(it.groundDurationMinutes()).append(',');
        sb.append("\"minTransferBufferMinutes\":").append(it.minTransferBufferMinutes()).append(',');
        sb.append("\"legs\":[");
        List<Itinerary.Leg> legs = it.legs();
        for (int i = 0; i < legs.size(); i++) {
            if (i > 0) sb.append(',');
            Itinerary.Leg leg = legs.get(i);
            sb.append('{');
            sb.append("\"from\":").append(locationToJson(leg.from())).append(',');
            sb.append("\"to\":").append(locationToJson(leg.to())).append(',');
            sb.append("\"mode\":").append(escape(leg.mode().name())).append(',');
            sb.append("\"carrier\":").append(escape(leg.carrier())).append(',');
            sb.append("\"departEpochMin\":").append(leg.departEpochMin()).append(',');
            sb.append("\"arriveEpochMin\":").append(leg.arriveEpochMin()).append(',');
            sb.append("\"durationMinutes\":").append(leg.durationMinutes()).append(',');
            sb.append("\"schedule\":").append(escape(leg.formattedSchedule())).append(',');
            sb.append("\"costCents\":").append(leg.costCents()).append(',');
            sb.append(String.format(Locale.US, "\"costBrl\":%.2f", leg.costCents() / 100.0));
            sb.append('}');
        }
        sb.append("]}");
        return sb.toString();
    }

    public static String itinerariesToJson(List<Itinerary> list) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(itineraryToJson(list.get(i)));
        }
        return sb.append(']').toString();
    }

    public static String roundTripsToJson(List<ParetoRouter.RoundTripOption> list) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            ParetoRouter.RoundTripOption opt = list.get(i);
            sb.append('{');
            sb.append("\"destination\":").append(locationToJson(opt.destination())).append(',');
            sb.append("\"totalCostCents\":").append(opt.totalCostCents()).append(',');
            sb.append(String.format(Locale.US, "\"totalCostBrl\":%.2f,", opt.totalCostBrl()));
            sb.append("\"outbound\":").append(itineraryToJson(opt.outbound())).append(',');
            sb.append("\"inbound\":").append(itineraryToJson(opt.inbound()));
            sb.append('}');
        }
        return sb.append(']').toString();
    }

    public static String gtfsStopsToJson(List<GtfsDataProvider.GtfsStop> stops) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < stops.size(); i++) {
            if (i > 0) sb.append(',');
            var stop = stops.get(i);
            sb.append('{');
            sb.append("\"id\":").append(escape(stop.id())).append(',');
            sb.append("\"name\":").append(escape(stop.name())).append(',');
            sb.append(String.format(Locale.US, "\"lat\":%.6f,\"lon\":%.6f", stop.lat(), stop.lon()));
            sb.append('}');
        }
        return sb.append(']').toString();
    }

    public static String gtfsConnectionsToJson(List<GtfsDataProvider.GtfsConnection> connections) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < connections.size(); i++) {
            if (i > 0) sb.append(',');
            var connection = connections.get(i);
            sb.append('{');
            sb.append("\"routeId\":").append(escape(connection.routeId())).append(',');
            sb.append("\"routeName\":").append(escape(connection.routeName())).append(',');
            sb.append("\"fromStopId\":").append(escape(connection.fromStopId())).append(',');
            sb.append("\"toStopId\":").append(escape(connection.toStopId())).append(',');
            sb.append("\"departIsoUtc\":").append(escape(connection.departIsoUtc())).append(',');
            sb.append("\"arriveIsoUtc\":").append(escape(connection.arriveIsoUtc())).append(',');
            sb.append("\"mode\":").append(escape(connection.mode().name())).append(',');
            sb.append("\"costCents\":").append(connection.costCents()).append(',');
            sb.append("\"carrier\":").append(escape(connection.carrier()));
            sb.append('}');
        }
        return sb.append(']').toString();
    }

    public static String amadeusOffersToJson(List<AmadeusFlightProvider.FlightOffer> offers) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < offers.size(); i++) {
            if (i > 0) sb.append(',');
            var offer = offers.get(i);
            sb.append('{');
            sb.append("\"origin\":").append(escape(offer.origin())).append(',');
            sb.append("\"destination\":").append(escape(offer.destination())).append(',');
            sb.append("\"departIsoUtc\":").append(escape(offer.departIsoUtc())).append(',');
            sb.append("\"arriveIsoUtc\":").append(escape(offer.arriveIsoUtc())).append(',');
            sb.append("\"costCents\":").append(offer.costCents()).append(',');
            sb.append("\"currency\":").append(escape(offer.currency())).append(',');
            sb.append("\"carrier\":").append(escape(offer.carrier()));
            sb.append('}');
        }
        return sb.append(']').toString();
    }

    public static String providersToJson(List<ProviderStatus> list) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            ProviderStatus provider = list.get(i);
            sb.append('{');
            sb.append("\"id\":").append(escape(provider.id())).append(',');
            sb.append("\"name\":").append(escape(provider.name())).append(',');
            sb.append("\"description\":").append(escape(provider.description())).append(',');
            sb.append("\"transportModes\":[");
            for (int m = 0; m < provider.transportModes().size(); m++) {
                if (m > 0) sb.append(',');
                sb.append(escape(provider.transportModes().get(m).name()));
            }
            sb.append("],\"configured\":").append(provider.configured());
            sb.append(",\"enabled\":").append(provider.enabled());
            sb.append('}');
        }
        return sb.append(']').toString();
    }

    public static String gatewaysToJson(List<ParetoRouter.GatewayOption> list) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            ParetoRouter.GatewayOption g = list.get(i);
            sb.append('{');
            sb.append("\"gatewayAirport\":").append(locationToJson(g.gatewayAirport())).append(',');
            sb.append(String.format(Locale.US, "\"airportToTargetKm\":%.2f,", g.airportToTargetKm()));
            sb.append("\"fullItinerary\":").append(itineraryToJson(g.fullItinerary()));
            sb.append('}');
        }
        return sb.append(']').toString();
    }
}
