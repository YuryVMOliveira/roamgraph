package com.roamgraph.data;

import com.roamgraph.graph.MultimodalGraph;
import com.roamgraph.graph.MultimodalGraphBuilder;
import com.roamgraph.model.LocationType;
import com.roamgraph.model.TransportMode;
import com.roamgraph.providers.GtfsDataProvider;
import java.time.LocalDate;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Loads locations and scheduled edges from a pair of CSV files. */
public final class CsvGraphLoader {

    private CsvGraphLoader() {
    }

    public static MultimodalGraph loadConfiguredOrSample() {
        String configured = System.getenv("ROAMGRAPH_DATA_DIR");
        Path dataDir = configured == null || configured.isBlank()
                ? Path.of("data")
                : Path.of(configured);
        Path locations = dataDir.resolve("locations.csv");
        Path edges = dataDir.resolve("edges.csv");

        if (Files.isRegularFile(locations) && Files.isRegularFile(edges)) {
            try {
                return load(locations, edges);
            } catch (IOException | IllegalArgumentException e) {
                System.err.println("Could not load CSV data from " + dataDir + ": " + e.getMessage());
                System.err.println("Falling back to the bundled sample dataset.");
            }
        }

        try {
            String gtfsDir = System.getenv("GTFS_DATA_DIR");
            if (gtfsDir != null && !gtfsDir.isBlank()) {
                GtfsDataProvider gtfs = new GtfsDataProvider(Path.of(gtfsDir));
                if (gtfs.enabled()) {
                    String dateValue = System.getenv().getOrDefault("ROAMGRAPH_GTFS_DATE", "2026-12-05");
                    MultimodalGraphBuilder builder = SampleData.buildSampleBuilder();
                    GtfsGraphMerger.merge(builder, gtfs, LocalDate.parse(dateValue));
                    return builder.build();
                }
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("Could not merge GTFS data: " + e.getMessage());
        }
        return SampleData.buildSampleGraph();
    }

    public static MultimodalGraph load(Path locationsCsv, Path edgesCsv) throws IOException {
        MultimodalGraphBuilder builder = new MultimodalGraphBuilder();

        List<String[]> locations = readRows(locationsCsv);
        if (locations.isEmpty()) {
            throw new IOException("Locations CSV is empty: " + locationsCsv);
        }
        for (int i = 1; i < locations.size(); i++) {
            String[] row = locations.get(i);
            requireColumns(row, 6, locationsCsv, i + 1);
            builder.addLocation(
                    row[0].trim(),
                    row[1].trim(),
                    row[2].trim(),
                    parseDouble(row[3], locationsCsv, i + 1, "lat"),
                    parseDouble(row[4], locationsCsv, i + 1, "lon"),
                    LocationType.valueOf(row[5].trim().toUpperCase())
            );
        }

        List<String[]> edges = readRows(edgesCsv);
        if (edges.isEmpty()) {
            throw new IOException("Edges CSV is empty: " + edgesCsv);
        }
        for (int i = 1; i < edges.size(); i++) {
            String[] row = edges.get(i);
            requireColumns(row, 7, edgesCsv, i + 1);
            builder.addEdge(
                    row[0].trim(),
                    row[1].trim(),
                    row[2].trim(),
                    row[3].trim(),
                    parseLong(row[4], edgesCsv, i + 1, "costCents"),
                    TransportMode.valueOf(row[5].trim().toUpperCase()),
                    row[6].trim()
            );
        }

        return builder.build();
    }

    private static List<String[]> readRows(Path path) throws IOException {
        List<String[]> rows = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.trim().isEmpty()) {
                    rows.add(parseCsvLine(line));
                }
            }
        }
        return rows;
    }

    private static String[] parseCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;

        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (c == ',' && !quoted) {
                fields.add(field.toString());
                field.setLength(0);
            } else {
                field.append(c);
            }
        }
        if (quoted) {
            throw new IllegalArgumentException("Unclosed quoted CSV field");
        }
        fields.add(field.toString());
        return fields.toArray(String[]::new);
    }

    private static void requireColumns(String[] row, int expected, Path path, int line) throws IOException {
        if (row.length != expected) {
            throw new IOException("Expected " + expected + " CSV columns in " + path + " at line " + line + ", got " + row.length);
        }
    }

    private static double parseDouble(String value, Path path, int line, String column) throws IOException {
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            throw new IOException("Invalid " + column + " in " + path + " at line " + line + ": " + value, e);
        }
    }

    private static long parseLong(String value, Path path, int line, String column) throws IOException {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new IOException("Invalid " + column + " in " + path + " at line " + line + ": " + value, e);
        }
    }
}
