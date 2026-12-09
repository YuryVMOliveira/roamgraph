package com.roamgraph.providers;

import com.roamgraph.model.TransportMode;

import java.util.Set;

public interface TravelDataProvider {

    String id();

    String name();

    String description();

    Set<TransportMode> transportModes();

    boolean configured();

    boolean enabled();

    ProviderStatus status();
}
