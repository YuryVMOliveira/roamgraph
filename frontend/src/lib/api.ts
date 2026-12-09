import type {
  GatewayOption,
  Itinerary,
  LocationNode,
  MapBounds,
  RoundTripOption,
  ProviderStatus,
} from "@/types/roamgraph";

const API_BASE =
  process.env.NEXT_PUBLIC_ROAMGRAPH_API ?? "http://localhost:8080";

async function fetchJson<T>(path: string, signal?: AbortSignal): Promise<T> {
  const res = await fetch(`${API_BASE}${path}`, { cache: "no-store", signal });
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

export async function getProviders(): Promise<ProviderStatus[]> {
  return fetchJson("/api/providers");
}

export async function getCacheStats(): Promise<{ hits: number; misses: number; size: number }> {
  return fetchJson("/api/cache/stats");
}

export async function clearSearchCache(): Promise<{ cleared: boolean }> {
  const res = await fetch(`${API_BASE}/api/cache/clear`, { method: "POST" });
  if (!res.ok) {
    throw new Error(`HTTP ${res.status}`);
  }
  return res.json() as Promise<{ cleared: boolean }>;
}

export async function getLocations(): Promise<LocationNode[]> {
  return fetchJson("/api/locations");
}

export async function searchRoutes(params: {
  origin: string;
  dest: string;
  departStart?: string;
  departEnd?: string;
  latestArrive?: string;
  transport?: string;
  preference?: string;
  providers?: string[];
  maxCostCents?: number;
  refresh?: boolean;
  maxGroundMinutes: number;
  minAirportBufferMinutes: number;
  signal?: AbortSignal;
}): Promise<{ latencyMs: number; routes: Itinerary[] }> {
  const q = new URLSearchParams({
    origin: params.origin,
    dest: params.dest,
    maxGroundMinutes: String(params.maxGroundMinutes),
    minAirportBufferMinutes: String(params.minAirportBufferMinutes),
  });
  if (params.departStart) q.set("departStart", params.departStart);
  if (params.departEnd) q.set("departEnd", params.departEnd);
  if (params.latestArrive) q.set("latestArrive", params.latestArrive);
  if (params.transport) q.set("transport", params.transport);
  if (params.preference) q.set("preference", params.preference);
  if (params.providers?.length) q.set("providers", params.providers.join(","));
  if (params.maxCostCents) q.set("maxCostCents", String(params.maxCostCents));
  if (params.refresh) q.set("refresh", "true");
  return fetchJson(`/api/search?${q.toString()}`, params.signal);
}

export async function exploreRoundTrips(params: {
  origin: string;
  excludeCountry: string;
  departStart?: string;
  departEnd?: string;
  latestArrive?: string;
  returnStart?: string;
  returnEnd?: string;
  returnLatestArrive?: string;
  transport?: string;
  preference?: string;
  providers?: string[];
  maxCostCents?: number;
  refresh?: boolean;
  maxGroundMinutes: number;
  minAirportBufferMinutes: number;
  signal?: AbortSignal;
}): Promise<{ latencyMs: number; options: RoundTripOption[] }> {
  const q = new URLSearchParams({
    origin: params.origin,
    excludeCountry: params.excludeCountry,
    maxGroundMinutes: String(params.maxGroundMinutes),
    minAirportBufferMinutes: String(params.minAirportBufferMinutes),
  });
  if (params.departStart) q.set("departStart", params.departStart);
  if (params.departEnd) q.set("departEnd", params.departEnd);
  if (params.latestArrive) q.set("latestArrive", params.latestArrive);
  if (params.returnStart) q.set("returnStart", params.returnStart);
  if (params.returnEnd) q.set("returnEnd", params.returnEnd);
  if (params.returnLatestArrive) q.set("returnLatestArrive", params.returnLatestArrive);
  if (params.transport) q.set("transport", params.transport);
  if (params.preference) q.set("preference", params.preference);
  if (params.providers?.length) q.set("providers", params.providers.join(","));
  if (params.maxCostCents) q.set("maxCostCents", String(params.maxCostCents));
  if (params.refresh) q.set("refresh", "true");
  return fetchJson(`/api/explore?${q.toString()}`, params.signal);
}

export async function searchGateways(params: {
  origin: string;
  target?: string;
  lat?: number;
  lon?: number;
  radiusKm: number;
  departStart?: string;
  departEnd?: string;
  latestArrive?: string;
  transport?: string;
  preference?: string;
  providers?: string[];
  maxCostCents?: number;
  refresh?: boolean;
  maxGroundMinutes: number;
  minAirportBufferMinutes: number;
  signal?: AbortSignal;
}): Promise<{ latencyMs: number; gateways: GatewayOption[] }> {
  const q = new URLSearchParams({
    origin: params.origin,
    radiusKm: String(params.radiusKm),
    maxGroundMinutes: String(params.maxGroundMinutes),
    minAirportBufferMinutes: String(params.minAirportBufferMinutes),
  });
  if (params.departStart) q.set("departStart", params.departStart);
  if (params.departEnd) q.set("departEnd", params.departEnd);
  if (params.latestArrive) q.set("latestArrive", params.latestArrive);
  if (params.transport) q.set("transport", params.transport);
  if (params.preference) q.set("preference", params.preference);
  if (params.providers?.length) q.set("providers", params.providers.join(","));
  if (params.maxCostCents) q.set("maxCostCents", String(params.maxCostCents));
  if (params.refresh) q.set("refresh", "true");
  if (params.target) {
    q.set("target", params.target);
  } else if (params.lat !== undefined && params.lon !== undefined) {
    q.set("lat", String(params.lat));
    q.set("lon", String(params.lon));
  }
  return fetchJson(`/api/gateways?${q.toString()}`, params.signal);
}

export async function searchRegion(params: {
  origin: string;
  bounds: MapBounds;
  departStart?: string;
  departEnd?: string;
  latestArrive?: string;
  transport?: string;
  preference?: string;
  providers?: string[];
  maxCostCents?: number;
  refresh?: boolean;
  maxGroundMinutes: number;
  minAirportBufferMinutes: number;
  signal?: AbortSignal;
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
  if (params.departStart) q.set("departStart", params.departStart);
  if (params.departEnd) q.set("departEnd", params.departEnd);
  if (params.latestArrive) q.set("latestArrive", params.latestArrive);
  if (params.transport) q.set("transport", params.transport);
  if (params.preference) q.set("preference", params.preference);
  if (params.providers?.length) q.set("providers", params.providers.join(","));
  if (params.maxCostCents) q.set("maxCostCents", String(params.maxCostCents));
  if (params.refresh) q.set("refresh", "true");
  return fetchJson(`/api/region?${q.toString()}`, params.signal);
}
