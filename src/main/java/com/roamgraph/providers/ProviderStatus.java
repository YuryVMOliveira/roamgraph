package com.roamgraph.providers;

import com.roamgraph.model.TransportMode;

import java.util.List;

public record ProviderStatus(
        String id,
        String name,
        String description,
        List<TransportMode> transportModes,
        boolean configured,
        boolean enabled
) {
}
