import type {
  GatewayOption,
  Itinerary,
  LocationNode,
  MapBounds,
  RoundTripOption,
} from "@/types/roamgraph";

const API_BASE =
  process.env.NEXT_PUBLIC_ROAMGRAPH_API ?? "http://localhost:8080";

async function fetchJson<T>(path: string): Promise<T> {
  const res = await fetch(`${API_BASE}${path}`, { cache: "no-store" });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ error: res.statusText }));
    throw new Error(err.error || `HTTP ${res.status}`);
  }
  return res.json() as Promise<T>;
}

export async function getHealth(): Promise<{
  status: string;
  nodes: number;
  edges: number;
}> {
  return fetchJson("/api/health");
}

export async function getLocations(): Promise<LocationNode[]> {
  return fetchJson("/api/locations");
}

export async function searchRoutes(params: {
  origin: string;
  dest: string;
  maxGroundMinutes: number;
  minAirportBufferMinutes: number;
}): Promise<{ latencyMs: number; routes: Itinerary[] }> {
  const q = new URLSearchParams({
    origin: params.origin,
    dest: params.dest,
    maxGroundMinutes: String(params.maxGroundMinutes),
    minAirportBufferMinutes: String(params.minAirportBufferMinutes),
  });
  return fetchJson(`/api/search?${q.toString()}`);
}

export async function exploreRoundTrips(params: {
  origin: string;
  excludeCountry: string;
  maxGroundMinutes: number;
  minAirportBufferMinutes: number;
}): Promise<{ latencyMs: number; options: RoundTripOption[] }> {
  const q = new URLSearchParams({
    origin: params.origin,
    excludeCountry: params.excludeCountry,
    maxGroundMinutes: String(params.maxGroundMinutes),
    minAirportBufferMinutes: String(params.minAirportBufferMinutes),
  });
  return fetchJson(`/api/explore?${q.toString()}`);
}

export async function searchGateways(params: {
  origin: string;
  target?: string;
  lat?: number;
  lon?: number;
  radiusKm: number;
  maxGroundMinutes: number;
  minAirportBufferMinutes: number;
}): Promise<{ latencyMs: number; gateways: GatewayOption[] }> {
  const q = new URLSearchParams({
    origin: params.origin,
    radiusKm: String(params.radiusKm),
    maxGroundMinutes: String(params.maxGroundMinutes),
    minAirportBufferMinutes: String(params.minAirportBufferMinutes),
  });
  if (params.target) {
    q.set("target", params.target);
  } else if (params.lat !== undefined && params.lon !== undefined) {
    q.set("lat", String(params.lat));
    q.set("lon", String(params.lon));
  }
  return fetchJson(`/api/gateways?${q.toString()}`);
}

export async function searchRegion(params: {
  origin: string;
  bounds: MapBounds;
  maxGroundMinutes: number;
  minAirportBufferMinutes: number;
}): Promise<{ latencyMs: number; routes: Itinerary[] }> {
  const q = new URLSearchParams({
    origin: params.origin,
    minLat: String(params.bounds.minLat),
    maxLat: String(params.bounds.maxLat),
    minLon: String(params.bounds.minLon),
    maxLon: String(params.bounds.maxLon),
    maxGroundMinutes: String(params.maxGroundMinutes),
    minAirportBufferMinutes: String(params.minAirportBufferMinutes),
  });
  return fetchJson(`/api/region?${q.toString()}`);
}
