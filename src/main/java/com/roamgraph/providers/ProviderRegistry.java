package com.roamgraph.providers;

import com.roamgraph.model.TransportMode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ProviderRegistry {

    private final Map<String, TravelDataProvider> providers = new LinkedHashMap<>();

    public ProviderRegistry() {
        register(new StaticProvider(
                "sample", "Dados demonstrativos", "Dataset fictício embutido para testes e demonstração.",
                Set.of(TransportMode.FLIGHT, TransportMode.BUS, TransportMode.TRAIN, TransportMode.LOCAL_TRANSFER),
                true,
                true
        ));

        register(new StaticProvider(
                "csv", "Arquivos CSV", "Localidades e itinerários carregados por ROAMGRAPH_DATA_DIR.",
                Set.of(TransportMode.FLIGHT, TransportMode.BUS, TransportMode.TRAIN, TransportMode.LOCAL_TRANSFER),
                csvConfigured(),
                csvConfigured()
        ));

        register(new StaticProvider(
                "amadeus", "Amadeus Voos", "API de voos; requer AMADEUS_CLIENT_ID e AMADEUS_CLIENT_SECRET.",
                Set.of(TransportMode.FLIGHT),
                envPresent("AMADEUS_CLIENT_ID") && envPresent("AMADEUS_CLIENT_SECRET"),
                envPresent("AMADEUS_CLIENT_ID") && envPresent("AMADEUS_CLIENT_SECRET")
        ));

        register(new StaticProvider(
                "flixbus", "FlixBus", "Integração terrestre reservada a um contrato/API comercial; requer FLIXBUS_API_KEY.",
                Set.of(TransportMode.BUS),
                envPresent("FLIXBUS_API_KEY"),
                envPresent("FLIXBUS_API_KEY")
        ));

        register(new StaticProvider(
                "gtfs", "GTFS", "Ônibus e trens locais carregados de feeds GTFS; requer GTFS_DATA_DIR.",
                Set.of(TransportMode.BUS, TransportMode.TRAIN, TransportMode.LOCAL_TRANSFER),
                envPresent("GTFS_DATA_DIR") && Files.isDirectory(Path.of(System.getenv("GTFS_DATA_DIR"))),
                envPresent("GTFS_DATA_DIR") && Files.isDirectory(Path.of(System.getenv("GTFS_DATA_DIR")))
        ));
    }

    public void register(TravelDataProvider provider) {
        providers.put(provider.id(), provider);
    }

    public List<ProviderStatus> statuses() {
        return providers.values().stream().map(TravelDataProvider::status).toList();
    }

    public ProviderStatus status(String id) {
        TravelDataProvider provider = providers.get(id);
        return provider == null ? null : provider.status();
    }

    private static boolean csvConfigured() {
        String configured = System.getenv("ROAMGRAPH_DATA_DIR");
        Path dir = configured == null || configured.isBlank() ? Path.of("data") : Path.of(configured);
        return Files.isRegularFile(dir.resolve("locations.csv"))
                && Files.isRegularFile(dir.resolve("edges.csv"));
    }

    private static boolean envPresent(String name) {
        String value = System.getenv(name);
        return value != null && !value.isBlank();
    }

    private record StaticProvider(
            String id,
            String name,
            String description,
            Set<TransportMode> transportModes,
            boolean configured,
            boolean enabled
    ) implements TravelDataProvider {

        @Override
        public ProviderStatus status() {
            return new ProviderStatus(id, name, description, List.copyOf(transportModes), configured, enabled);
        }
    }
}
