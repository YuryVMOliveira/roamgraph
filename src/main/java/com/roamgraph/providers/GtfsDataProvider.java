package com.roamgraph.providers;

import com.roamgraph.model.TransportMode;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class GtfsDataProvider implements TravelDataProvider {

    public record GtfsConnection(
            String routeId,
            String routeName,
            String fromStopId,
            String toStopId,
            String departIsoUtc,
            String arriveIsoUtc,
            TransportMode mode,
            String carrier,
            long costCents
    ) {
    }

    public record GtfsStop(String id, String name, double lat, double lon) {
    }

    private final Path dataDir;

    public GtfsDataProvider() {
        this(envDir());
    }

    public GtfsDataProvider(Path dataDir) {
        this.dataDir = dataDir;
    }

    @Override
    public String id() {
        return "gtfs";
    }

    @Override
    public String name() {
        return "GTFS";
    }

    @Override
    public String description() {
        return "Ônibus e trens locais carregados de feeds GTFS; requer GTFS_DATA_DIR.";
    }

    @Override
    public Set<TransportMode> transportModes() {
        return Set.of(TransportMode.BUS, TransportMode.TRAIN, TransportMode.LOCAL_TRANSFER);
    }

    @Override
    public boolean configured() {
        return dataDir != null && Files.isDirectory(dataDir);
    }

    @Override
    public boolean enabled() {
        return configured();
    }

    @Override
    public ProviderStatus status() {
        return new ProviderStatus(id(), name(), description(), List.copyOf(transportModes()), configured(), enabled());
    }

    public List<GtfsStop> stops() throws IOException {
        if (!configured()) {
            throw new IllegalStateException("GTFS addon is not configured");
        }
        List<String[]> rows = readCsv(dataDir.resolve("stops.txt"));
        if (rows.isEmpty()) return List.of();
        Map<String, Integer> headers = headers(rows.getFirst());
        List<GtfsStop> stops = new ArrayList<>();
        for (int i = 1; i < rows.size(); i++) {
            String[] row = rows.get(i);
            String id = value(row, headers, "stop_id");
            String name = value(row, headers, "stop_name");
            double lat = parseDouble(value(row, headers, "stop_lat"), dataDir.resolve("stops.txt"));
            double lon = parseDouble(value(row, headers, "stop_lon"), dataDir.resolve("stops.txt"));
            stops.add(new GtfsStop(id, name, lat, lon));
        }
        return stops;
    }

    public List<GtfsConnection> connections(LocalDate serviceDate) throws IOException {
        if (!configured()) {
            throw new IllegalStateException("GTFS addon is not configured");
        }

        Map<String, String> routeNames = readRouteNames();
        Map<String, GtfsTripMode> tripModes = readTrips(routeNames);
        Map<String, GtfsStopTime> stopTimesByStop = new HashMap<>();

        List<String[]> stopTimeRows = readCsv(dataDir.resolve("stop_times.txt"));
        if (stopTimeRows.isEmpty()) return List.of();
        Map<String, Integer> headers = headers(stopTimeRows.getFirst());
        Map<String, List<GtfsStopTime>> timesByTrip = new LinkedHashMap<>();
        for (int i = 1; i < stopTimeRows.size(); i++) {
            String[] row = stopTimeRows.get(i);
            GtfsStopTime time = new GtfsStopTime(
                    value(row, headers, "trip_id"),
                    value(row, headers, "stop_id"),
                    parseSequence(value(row, headers, "stop_sequence")),
                    value(row, headers, "arrival_time"),
                    value(row, headers, "departure_time")
            );
            timesByTrip.computeIfAbsent(time.tripId(), key -> new ArrayList<>()).add(time);
        }

        List<GtfsConnection> connections = new ArrayList<>();
        for (Map.Entry<String, List<GtfsStopTime>> entry : timesByTrip.entrySet()) {
            GtfsTripMode trip = tripModes.get(entry.getKey());
            if (trip == null || !serviceActive(trip.serviceId(), serviceDate)) continue;
            List<GtfsStopTime> times = entry.getValue();
            times.sort(Comparator.comparingInt(GtfsStopTime::sequence));
            for (int i = 0; i < times.size() - 1; i++) {
                GtfsStopTime from = times.get(i);
                GtfsStopTime to = times.get(i + 1);
                String depart = gtfsTimeToIso(serviceDate, from.departureTime());
                String arrive = gtfsTimeToIso(serviceDate, to.arrivalTime());
                if (depart == null || arrive == null) continue;
                long costCents = fareFor(trip.routeId(), from.stopId(), to.stopId());
                connections.add(new GtfsConnection(
                        trip.routeId(), trip.routeName(), from.stopId(), to.stopId(),
                        depart, arrive, trip.mode(), trip.routeName(), costCents
                ));
            }
        }
        return connections;
    }

    private Map<String, String> readRouteNames() throws IOException {
        List<String[]> rows = readCsv(dataDir.resolve("routes.txt"));
        Map<String, String> names = new HashMap<>();
        if (rows.isEmpty()) return names;
        Map<String, Integer> headers = headers(rows.getFirst());
        for (int i = 1; i < rows.size(); i++) {
            String[] row = rows.get(i);
            String routeId = value(row, headers, "route_id");
            String shortName = value(row, headers, "route_short_name");
            String longName = value(row, headers, "route_long_name");
            names.put(routeId, !shortName.isBlank() ? shortName : longName);
        }
        return names;
    }

    private Map<String, GtfsTripMode> readTrips(Map<String, String> routeNames) throws IOException {
        List<String[]> rows = readCsv(dataDir.resolve("trips.txt"));
        Map<String, GtfsTripMode> trips = new HashMap<>();
        if (rows.isEmpty()) return trips;
        Map<String, Integer> headers = headers(rows.getFirst());
        Map<String, TransportMode> routes = readRouteModes();
        for (int i = 1; i < rows.size(); i++) {
            String[] row = rows.get(i);
            String tripId = value(row, headers, "trip_id");
            String routeId = value(row, headers, "route_id");
            String serviceId = value(row, headers, "service_id");
            TransportMode mode = routes.getOrDefault(routeId, TransportMode.BUS);
            trips.put(tripId, new GtfsTripMode(routeId, serviceId, routeNames.getOrDefault(routeId, routeId), mode));
        }
        return trips;
    }

    private long fareFor(String routeId, String originStopId, String destinationStopId) throws IOException {
        Map<String, Long> farePrices = readFareAttributes();
        if (farePrices.isEmpty()) return 0L;

        Path rulesPath = dataDir.resolve("fare_rules.txt");
        if (Files.isRegularFile(rulesPath)) {
            List<String[]> rules = readCsv(rulesPath);
            if (!rules.isEmpty()) {
                Map<String, Integer> headers = headers(rules.getFirst());
                long fallback = 0L;
                for (int i = 1; i < rules.size(); i++) {
                    String[] row = rules.get(i);
                    String fareId = value(row, headers, "fare_id");
                    Long price = farePrices.get(fareId);
                    if (price == null) continue;
                    String ruleRoute = value(row, headers, "route_id");
                    String origin = value(row, headers, "origin_id");
                    String destination = value(row, headers, "destination_id");

                    if (!routeId.isBlank() && routeId.equals(ruleRoute)
                            && (origin.isBlank() || origin.equals(originStopId))
                            && (destination.isBlank() || destination.equals(destinationStopId))) {
                        return price;
                    }
                    if (!ruleRoute.isBlank() && ruleRoute.equals(routeId) && origin.isBlank() && destination.isBlank()) {
                        fallback = price;
                    }
                }
                if (fallback > 0L) return fallback;
            }
        }

        if (farePrices.size() == 1) return farePrices.values().iterator().next();
        return 0L;
    }

    private Map<String, Long> readFareAttributes() throws IOException {
        Path farePath = dataDir.resolve("fare_attributes.txt");
        Map<String, Long> prices = new HashMap<>();
        if (!Files.isRegularFile(farePath)) return prices;

        List<String[]> rows = readCsv(farePath);
        if (rows.isEmpty()) return prices;
        Map<String, Integer> headers = headers(rows.getFirst());
        for (int i = 1; i < rows.size(); i++) {
            String[] row = rows.get(i);
            String fareId = value(row, headers, "fare_id");
            String priceText = value(row, headers, "price");
            String currency = value(row, headers, "currency_type");
            if (fareId.isBlank() || priceText.isBlank()) continue;
            try {
                java.math.BigDecimal price = new java.math.BigDecimal(priceText);
                long cents = price.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).longValue();
                prices.put(fareId, cents);
            } catch (NumberFormatException e) {
                throw new IOException("Invalid fare price in " + farePath + ": " + priceText, e);
            }
        }
        return prices;
    }

    private Map<String, TransportMode> readRouteModes() throws IOException {
        List<String[]> rows = readCsv(dataDir.resolve("routes.txt"));
        Map<String, TransportMode> modes = new HashMap<>();
        if (rows.isEmpty()) return modes;
        Map<String, Integer> headers = headers(rows.getFirst());
        for (int i = 1; i < rows.size(); i++) {
            String[] row = rows.get(i);
            String routeId = value(row, headers, "route_id");
            int routeType = parseInt(value(row, headers, "route_type"));
            TransportMode mode = (routeType >= 0 && routeType <= 2)
                    || (routeType >= 100 && routeType <= 199)
                    ? TransportMode.TRAIN
                    : TransportMode.BUS;
            modes.put(routeId, mode);
        }
        return modes;
    }

    private boolean serviceActive(String serviceId, LocalDate date) throws IOException {
        Path calendarPath = dataDir.resolve("calendar.txt");
        if (Files.isRegularFile(calendarPath)) {
            List<String[]> rows = readCsv(calendarPath);
            if (!rows.isEmpty()) {
                Map<String, Integer> headers = headers(rows.getFirst());
                for (int i = 1; i < rows.size(); i++) {
                    String[] row = rows.get(i);
                    if (!value(row, headers, "service_id").equals(serviceId)) continue;
                    LocalDate start = parseGtfsDate(value(row, headers, "start_date"));
                    LocalDate end = parseGtfsDate(value(row, headers, "end_date"));
                    if (date.isBefore(start) || date.isAfter(end)) continue;
                    int dayIndex = date.getDayOfWeek().getValue() - 1;
                    String[] dayColumns = {"monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"};
                    if (value(row, headers, dayColumns[dayIndex]).equals("1")) {
                        return calendarDateActive(serviceId, date, true);
                    }
                }
            }
        }

        Path datesPath = dataDir.resolve("calendar_dates.txt");
        if (Files.isRegularFile(datesPath)) {
            List<String[]> rows = readCsv(datesPath);
            if (!rows.isEmpty()) {
                Map<String, Integer> headers = headers(rows.getFirst());
                for (int i = 1; i < rows.size(); i++) {
                    String[] row = rows.get(i);
                    if (value(row, headers, "service_id").equals(serviceId)
                            && parseGtfsDate(value(row, headers, "date")).equals(date)) {
                        return value(row, headers, "exception_type").equals("1");
                    }
                }
            }
        }

        return !Files.isRegularFile(calendarPath) && !Files.isRegularFile(datesPath);
    }

    private boolean calendarDateActive(String serviceId, LocalDate date, boolean defaultValue) throws IOException {
        Path datesPath = dataDir.resolve("calendar_dates.txt");
        if (!Files.isRegularFile(datesPath)) return defaultValue;
        List<String[]> rows = readCsv(datesPath);
        if (rows.isEmpty()) return defaultValue;
        Map<String, Integer> headers = headers(rows.getFirst());
        for (int i = 1; i < rows.size(); i++) {
            String[] row = rows.get(i);
            if (value(row, headers, "service_id").equals(serviceId)
                    && parseGtfsDate(value(row, headers, "date")).equals(date)) {
                return value(row, headers, "exception_type").equals("1");
            }
        }
        return defaultValue;
    }

    private static LocalDate parseGtfsDate(String value) {
        return LocalDate.parse(value.substring(0, 4) + "-" + value.substring(4, 6) + "-" + value.substring(6, 8));
    }

    private static String gtfsTimeToIso(LocalDate date, String gtfsTime) {
        if (gtfsTime == null || gtfsTime.isBlank()) return null;
        String[] parts = gtfsTime.split(":");
        if (parts.length != 3) return null;
        int hour = Integer.parseInt(parts[0]);
        int minute = Integer.parseInt(parts[1]);
        int second = Integer.parseInt(parts[2]);
        LocalDate localDate = date.plusDays(hour / 24);
        LocalTime time = LocalTime.of(hour % 24, minute, second);
        return localDate.atTime(time).atOffset(ZoneOffset.UTC).toInstant().toString();
    }

    private static List<String[]> readCsv(Path path) throws IOException {
        List<String[]> rows = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.trim().isEmpty()) rows.add(parseCsvLine(line));
            }
        }
        return rows;
    }

    private static Map<String, Integer> headers(String[] row) {
        Map<String, Integer> headers = new HashMap<>();
        for (int i = 0; i < row.length; i++) headers.put(row[i].trim(), i);
        return headers;
    }

    private static String value(String[] row, Map<String, Integer> headers, String name) {
        Integer index = headers.get(name);
        return index == null || index >= row.length ? "" : row[index].trim();
    }

    private static int parseSequence(String value) {
        try { return Integer.parseInt(value); } catch (NumberFormatException e) { return 0; }
    }

    private static int parseInt(String value) {
        try { return Integer.parseInt(value); } catch (NumberFormatException e) { return 800; }
    }

    private static double parseDouble(String value, Path path) throws IOException {
        try { return Double.parseDouble(value); }
        catch (NumberFormatException e) { throw new IOException("Invalid coordinate in " + path + ": " + value, e); }
    }

    private static String[] parseCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    field.append('"'); i++;
                } else quoted = !quoted;
            } else if (c == ',' && !quoted) {
                fields.add(field.toString()); field.setLength(0);
            } else field.append(c);
        }
        fields.add(field.toString());
        return fields.toArray(String[]::new);
    }

    private static Path envDir() {
        String value = System.getenv("GTFS_DATA_DIR");
        return value == null || value.isBlank() ? null : Path.of(value);
    }

    private record GtfsTripMode(String routeId, String serviceId, String routeName, TransportMode mode) {}
    private record GtfsStopTime(String tripId, String stopId, int sequence, String arrivalTime, String departureTime) {}
}
