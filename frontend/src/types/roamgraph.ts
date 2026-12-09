export type LocationType = "CITY" | "AIRPORT" | "GROUND_HUB";

export type TransportMode = "FLIGHT" | "BUS" | "TRAIN" | "LOCAL_TRANSFER";

export interface ProviderStatus {
  id: string;
  name: string;
  description: string;
  transportModes: TransportMode[];
  configured: boolean;
  enabled: boolean;
}

export interface LocationNode {
  id: number;
  code: string;
  name: string;
  countryCode: string;
  lat: number;
  lon: number;
  type: LocationType;
}

export interface ItineraryLeg {
  from: LocationNode;
  to: LocationNode;
  mode: TransportMode;
  carrier: string;
  departEpochMin: number;
  arriveEpochMin: number;
  durationMinutes: number;
  schedule: string;
  costCents: number;
  costBrl: number;
}

export interface Itinerary {
  origin: LocationNode;
  destination: LocationNode;
  totalCostCents: number;
  totalCostBrl: number;
  totalDurationMinutes: number;
  departureEpochMin: number;
  arrivalEpochMin: number;
  flightLegsCount: number;
  groundDurationMinutes: number;
  minTransferBufferMinutes: number;
  legs: ItineraryLeg[];
}

export interface RoundTripOption {
  destination: LocationNode;
  totalCostCents: number;
  totalCostBrl: number;
  outbound: Itinerary;
  inbound: Itinerary;
}

export interface GatewayOption {
  gatewayAirport: LocationNode;
  airportToTargetKm: number;
  fullItinerary: Itinerary;
}

export interface MapBounds {
  minLat: number;
  maxLat: number;
  minLon: number;
  maxLon: number;
}
