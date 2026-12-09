package com.roamgraph.data;

import com.roamgraph.graph.MultimodalGraphBuilder;
import com.roamgraph.model.LocationType;
import com.roamgraph.providers.GtfsDataProvider;

import java.io.IOException;
import java.time.LocalDate;

public final class GtfsGraphMerger {

    private GtfsGraphMerger() {
    }

    public static void merge(MultimodalGraphBuilder builder, GtfsDataProvider gtfs, LocalDate serviceDate)
            throws IOException {
        for (GtfsDataProvider.GtfsStop stop : gtfs.stops()) {
            String code = gtfsLocationCode(stop.id());
            if (!builder.hasLocation(code)) {
                builder.addLocation(code, stop.name(), "", stop.lat(), stop.lon(), LocationType.GROUND_HUB);
            }
        }

        for (GtfsDataProvider.GtfsConnection connection : gtfs.connections(serviceDate)) {
            String fromCode = gtfsLocationCode(connection.fromStopId());
            String toCode = gtfsLocationCode(connection.toStopId());
            if (builder.hasLocation(fromCode) && builder.hasLocation(toCode)) {
                builder.addEdge(
                        fromCode,
                        toCode,
                        connection.departIsoUtc(),
                        connection.arriveIsoUtc(),
                        connection.costCents(),
                        connection.mode(),
                        connection.carrier()
                );
            }
        }
    }

    public static String gtfsLocationCode(String stopId) {
        return "gtfs:" + stopId;
    }
}
