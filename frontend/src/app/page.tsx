"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  Bus,
  Compass,
  MapPin,
  Plane,
  Radar,
  Route,
  SlidersHorizontal,
  Train,
} from "lucide-react";
import TravelMap from "@/components/TravelMap";
import {
  exploreRoundTrips,
  clearSearchCache,
  getCacheStats,
  getHealth,
  getLocations,
  getProviders,
  searchGateways,
  searchRegion,
  searchRoutes,
} from "@/lib/api";
import type {
  GatewayOption,
  Itinerary,
  LocationNode,
  MapBounds,
  ProviderStatus,
  RoundTripOption,
} from "@/types/roamgraph";

type SearchMode = "point" | "explore" | "gateway" | "region";

function toUtcIso(value: string): string {
  return value.length === 16 ? `${value}:00Z` : value;
}

function formatDuration(minutes: number): string {
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  return `${h}h${String(m).padStart(2, "0")}m`;
}

function ModeBadge({ mode }: { mode: string }) {
  if (mode === "FLIGHT") {
    return (
      <span className="inline-flex items-center gap-1 rounded bg-sky-500/20 px-1.5 py-0.5 text-[10px] font-semibold text-sky-300">
        <Plane className="h-3 w-3" /> VOO
      </span>
    );
  }
  if (mode === "TRAIN") {
    return (
      <span className="inline-flex items-center gap-1 rounded bg-purple-500/20 px-1.5 py-0.5 text-[10px] font-semibold text-purple-300">
        <Train className="h-3 w-3" /> TREM
      </span>
    );
  }
  return (
    <span className="inline-flex items-center gap-1 rounded bg-emerald-500/20 px-1.5 py-0.5 text-[10px] font-semibold text-emerald-300">
      <Bus className="h-3 w-3" /> {mode === "BUS" ? "ÔNIBUS" : "TRANSFER"}
    </span>
  );
}

export default function HomePage() {
  const [locations, setLocations] = useState<LocationNode[]>([]);
  const [cacheStats, setCacheStats] = useState<{ hits: number; misses: number; size: number } | null>(null);
  const [health, setHealth] = useState<{ nodes: number; edges: number } | null>(
    null
  );
  const [mode, setMode] = useState<SearchMode>("point");
  const [origin, setOrigin] = useState("berlin");
  const [dest, setDest] = useState("madrid");
  const [excludeCountry, setExcludeCountry] = useState("PL");
  const [targetCity, setTargetCity] = useState("marseille");
  const [radiusKm, setRadiusKm] = useState(220);
  const [maxGroundMinutes, setMaxGroundMinutes] = useState(480);
  const [minAirportBufferMinutes, setMinAirportBufferMinutes] = useState(120);
  const [maxBudgetBrl, setMaxBudgetBrl] = useState(0);
  const [refreshPrices, setRefreshPrices] = useState(false);
  const [providers, setProviders] = useState<ProviderStatus[]>([]);
  const [enabledProviderIds, setEnabledProviderIds] = useState<string[]>([]);
  const [transport, setTransport] = useState("ALL");
  const [preference, setPreference] = useState("PARETO");
  const [departStart, setDepartStart] = useState("2026-12-05T05:00");
  const [departEnd, setDepartEnd] = useState("2026-12-05T14:00");
  const [latestArrive, setLatestArrive] = useState("2026-12-05T23:59");
  const [returnStart, setReturnStart] = useState("2026-12-09T06:00");
  const [returnEnd, setReturnEnd] = useState("2026-12-10T16:00");
  const [returnLatestArrive, setReturnLatestArrive] = useState("2026-12-10T23:59");

  const [clickedPoint, setClickedPoint] = useState<{
    lat: number;
    lon: number;
  } | null>(null);
  const [currentBounds, setCurrentBounds] = useState<MapBounds | null>(null);

  const [pointRoutes, setPointRoutes] = useState<Itinerary[]>([]);
  const [exploreOptions, setExploreOptions] = useState<RoundTripOption[]>([]);
  const [gatewayOptions, setGatewayOptions] = useState<GatewayOption[]>([]);
  const [regionRoutes, setRegionRoutes] = useState<Itinerary[]>([]);
  const [activeItinerary, setActiveItinerary] = useState<Itinerary | null>(
    null
  );

  const [latencyMs, setLatencyMs] = useState<number | null>(null);
  const [loading, setLoading] = useState(false);
  const [hasSearched, setHasSearched] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const searchControllerRef = useRef<AbortController | null>(null);

  const cities = useMemo(
    () => locations.filter((l) => l.type === "CITY"),
    [locations]
  );

  useEffect(() => {
    Promise.all([getHealth(), getLocations(), getProviders(), getCacheStats()])
      .then(([h, locs, providerList, cache]) => {
        setHealth({ nodes: h.nodes, edges: h.edges });
        setLocations(locs);
        setProviders(providerList);
        setCacheStats(cache);
        setEnabledProviderIds(providerList.filter((provider) => provider.enabled).map((provider) => provider.id));
      })
      .catch((e) => {
        setError(
          `Não foi possível conectar à API Java em localhost:8080 (${e.message}).`
        );
      });
  }, []);

  const runSearch = useCallback(async () => {
    searchControllerRef.current?.abort();
    const controller = new AbortController();
    searchControllerRef.current = controller;
    setLoading(true);
    setHasSearched(false);
    setError(null);
    try {
      if (mode === "point") {
        const res = await searchRoutes({
          origin,
          dest,
          departStart: toUtcIso(departStart),
          departEnd: toUtcIso(departEnd),
          latestArrive: toUtcIso(latestArrive),
          transport,
          preference,
          providers: enabledProviderIds,
          maxCostCents: maxBudgetBrl > 0 ? Math.round(maxBudgetBrl * 100) : undefined,
          refresh: refreshPrices,
          maxGroundMinutes,
          minAirportBufferMinutes,
          signal: controller.signal,
        });
        setPointRoutes(res.routes);
        setHasSearched(true);
        setActiveItinerary(res.routes[0] ?? null);
        setLatencyMs(res.latencyMs);
      } else if (mode === "explore") {
        const res = await exploreRoundTrips({
          origin,
          excludeCountry,
          departStart: toUtcIso(departStart),
          departEnd: toUtcIso(departEnd),
          latestArrive: toUtcIso(latestArrive),
          returnStart: toUtcIso(returnStart),
          returnEnd: toUtcIso(returnEnd),
          returnLatestArrive: toUtcIso(returnLatestArrive),
          transport,
          preference,
          providers: enabledProviderIds,
          maxCostCents: maxBudgetBrl > 0 ? Math.round(maxBudgetBrl * 100) : undefined,
          refresh: refreshPrices,
          maxGroundMinutes,
          minAirportBufferMinutes,
          signal: controller.signal,
        });
        setExploreOptions(res.options);
        setHasSearched(true);
        setActiveItinerary(res.options[0]?.outbound ?? null);
        setLatencyMs(res.latencyMs);
      } else if (mode === "gateway") {
        const res = await searchGateways({
          origin,
          target: clickedPoint ? undefined : targetCity,
          lat: clickedPoint?.lat,
          lon: clickedPoint?.lon,
          radiusKm,
          departStart: toUtcIso(departStart),
          departEnd: toUtcIso(departEnd),
          latestArrive: toUtcIso(latestArrive),
          transport,
          preference,
          providers: enabledProviderIds,
          maxCostCents: maxBudgetBrl > 0 ? Math.round(maxBudgetBrl * 100) : undefined,
          refresh: refreshPrices,
          maxGroundMinutes,
          minAirportBufferMinutes,
          signal: controller.signal,
        });
        setGatewayOptions(res.gateways);
        setHasSearched(true);
        setActiveItinerary(res.gateways[0]?.fullItinerary ?? null);
        setLatencyMs(res.latencyMs);
      } else if (mode === "region" && currentBounds) {
        const res = await searchRegion({
          origin,
          bounds: currentBounds,
          departStart: toUtcIso(departStart),
          departEnd: toUtcIso(departEnd),
          latestArrive: toUtcIso(latestArrive),
          transport,
          preference,
          providers: enabledProviderIds,
          maxCostCents: maxBudgetBrl > 0 ? Math.round(maxBudgetBrl * 100) : undefined,
          refresh: refreshPrices,
          maxGroundMinutes,
          minAirportBufferMinutes,
          signal: controller.signal,
        });
        setRegionRoutes(res.routes);
        setHasSearched(true);
        setActiveItinerary(res.routes[0] ?? null);
        setLatencyMs(res.latencyMs);
      }
    } catch (e) {
      if (e instanceof DOMException && e.name === "AbortError") return;
      setError(e instanceof Error ? e.message : "Erro na busca");
    } finally {
      getCacheStats().then(setCacheStats).catch(() => undefined);
      if (searchControllerRef.current === controller) {
        setLoading(false);
        searchControllerRef.current = null;
      }
    }
  }, [
    mode,
    origin,
    dest,
    excludeCountry,
    targetCity,
    clickedPoint,
    radiusKm,
    currentBounds,
    maxGroundMinutes,
    minAirportBufferMinutes,
    departStart,
    departEnd,
    latestArrive,
    returnStart,
    returnEnd,
    returnLatestArrive,
    maxBudgetBrl,
    refreshPrices,
    transport,
    preference,
    enabledProviderIds,
  ]);

  useEffect(() => {
    if (locations.length === 0 || mode === "region") return;
    const timeout = window.setTimeout(runSearch, 300);
    return () => window.clearTimeout(timeout);
  }, [locations.length, mode, origin, dest, targetCity, excludeCountry, runSearch]);

  const gatewayCenter = useMemo(() => {
    if (mode !== "gateway") return null;
    if (clickedPoint) {
      return { lat: clickedPoint.lat, lon: clickedPoint.lon, radiusKm };
    }
    const loc = locations.find((l) => l.code === targetCity);
    return loc ? { lat: loc.lat, lon: loc.lon, radiusKm } : null;
  }, [mode, clickedPoint, locations, targetCity, radiusKm]);

  const applyPreset = (preset: "berlin-madrid" | "wroclaw-dec" | "marseille" | "arica") => {
    setClickedPoint(null);
    if (preset === "berlin-madrid") {
      setMode("point");
      setOrigin("berlin");
      setDest("madrid");
      setDepartStart("2026-12-05T05:00");
      setDepartEnd("2026-12-05T14:00");
      setLatestArrive("2026-12-05T23:59");
    } else if (preset === "wroclaw-dec") {
      setMode("explore");
      setOrigin("wroclaw");
      setExcludeCountry("PL");
      setDepartStart("2026-12-05T05:00");
      setDepartEnd("2026-12-05T14:00");
      setLatestArrive("2026-12-05T23:59");
      setReturnStart("2026-12-09T06:00");
      setReturnEnd("2026-12-10T16:00");
      setReturnLatestArrive("2026-12-10T23:59");
    } else if (preset === "marseille") {
      setMode("gateway");
      setOrigin("berlin");
      setTargetCity("marseille");
      setRadiusKm(220);
    } else if (preset === "arica") {
      setMode("gateway");
      setOrigin("santiago");
      setTargetCity("arica");
      setRadiusKm(260);
    }
  };

  return (
    <div className="flex h-[100dvh] w-screen flex-col bg-slate-950 text-slate-100 md:flex-row">
      {/* Left Control & Results Panel */}
      <aside className="flex h-[58dvh] w-full shrink-0 flex-col border-b border-slate-800 bg-slate-950/95 md:h-full md:w-[420px] md:border-r md:border-b-0">
        <header className="border-b border-slate-800 px-5 py-4">
          <div className="flex items-center justify-between">
            <div>
              <h1 className="text-lg font-bold tracking-tight text-white">
                RoamGraph
              </h1>
              <p className="text-xs text-slate-400">
                Otimizador Multimodal (Voos + Ônibus + Trens)
              </p>
            </div>
            {cacheStats && (
              <button
                type="button"
                onClick={() => {
                  clearSearchCache()
                    .then(() => getCacheStats())
                    .then(setCacheStats)
                    .catch(() => undefined);
                }}
                title="Limpar cache de buscas"
                className="mr-2 rounded-full border border-sky-500/30 bg-sky-500/10 px-2.5 py-1 text-[11px] font-medium text-sky-300 hover:bg-sky-500/20"
              >
                Cache {cacheStats.hits}/{cacheStats.misses} · {cacheStats.size}
              </button>
            )}
            {health && (
              <span className="rounded-full border border-emerald-500/30 bg-emerald-500/10 px-2.5 py-1 text-[11px] font-medium text-emerald-300">
                {health.nodes} nós · {health.edges} arestas
              </span>
            )}
          </div>

          {/* Quick Scenario Presets */}
          <div className="mt-3 flex flex-wrap gap-1.5">
            <button
              onClick={() => applyPreset("berlin-madrid")}
              className="rounded-md bg-slate-800/80 px-2 py-1 text-[11px] text-slate-200 hover:bg-slate-700"
            >
              Berlim → Madri
            </button>
            <button
              onClick={() => applyPreset("wroclaw-dec")}
              className="rounded-md bg-slate-800/80 px-2 py-1 text-[11px] text-slate-200 hover:bg-slate-700"
            >
              Wrocław (5-10 Dez)
            </button>
            <button
              onClick={() => applyPreset("marseille")}
              className="rounded-md bg-slate-800/80 px-2 py-1 text-[11px] text-slate-200 hover:bg-slate-700"
            >
              Aeroportos Marselha
            </button>
            <button
              onClick={() => applyPreset("arica")}
              className="rounded-md bg-slate-800/80 px-2 py-1 text-[11px] text-slate-200 hover:bg-slate-700"
            >
              Aeroportos Arica
            </button>
          </div>
        </header>

        {/* Mode Tabs */}
        <div className="grid grid-cols-4 border-b border-slate-800 text-xs font-medium">
          {(
            [
              { id: "point", label: "A → B", icon: Route },
              { id: "explore", label: "Explorar", icon: Compass },
              { id: "gateway", label: "Aeroportos", icon: Radar },
              { id: "region", label: "Mapa", icon: MapPin },
            ] as const
          ).map((tab) => {
            const Icon = tab.icon;
            const active = mode === tab.id;
            return (
              <button
                key={tab.id}
                onClick={() => setMode(tab.id)}
                className={`flex items-center justify-center gap-1.5 border-b-2 py-2.5 transition ${
                  active
                    ? "border-sky-400 bg-slate-900/80 text-sky-300"
                    : "border-transparent text-slate-400 hover:text-slate-200"
                }`}
              >
                <Icon className="h-3.5 w-3.5" />
                {tab.label}
              </button>
            );
          })}
        </div>

        {/* Search Form */}
        <div className="space-y-3 border-b border-slate-800 px-5 py-4 text-xs">
          <div>
            <label className="mb-1 block text-slate-400">Origem</label>
            <select
              value={origin}
              onChange={(e) => setOrigin(e.target.value)}
              className="w-full rounded-lg border border-slate-700 bg-slate-900 px-3 py-2 text-slate-100"
            >
              {cities.map((c) => (
                <option key={c.code} value={c.code}>
                  {c.name} ({c.countryCode})
                </option>
              ))}
            </select>
          </div>

          {mode === "point" && (
            <div>
              <label className="mb-1 block text-slate-400">Destino</label>
              <select
                value={dest}
                onChange={(e) => setDest(e.target.value)}
                className="w-full rounded-lg border border-slate-700 bg-slate-900 px-3 py-2 text-slate-100"
              >
                {cities.map((c) => (
                  <option key={c.code} value={c.code}>
                    {c.name} ({c.countryCode})
                  </option>
                ))}
              </select>
            </div>
          )}

          {mode === "explore" && (
            <div>
              <label className="mb-1 block text-slate-400">
                Excluir país (ex: PL)
              </label>
              <input
                value={excludeCountry}
                onChange={(e) => setExcludeCountry(e.target.value.toUpperCase())}
                maxLength={2}
                className="w-full rounded-lg border border-slate-700 bg-slate-900 px-3 py-2 text-slate-100"
              />
            </div>
          )}

          {mode === "gateway" && (
            <div className="space-y-2">
              <div className="grid grid-cols-2 gap-2">
                <div>
                  <label className="mb-1 block text-slate-400">
                    Cidade alvo
                  </label>
                  <select
                    value={targetCity}
                    onChange={(e) => {
                      setClickedPoint(null);
                      setTargetCity(e.target.value);
                    }}
                    className="w-full rounded-lg border border-slate-700 bg-slate-900 px-2.5 py-2 text-slate-100"
                  >
                    {cities.map((c) => (
                      <option key={c.code} value={c.code}>
                        {c.name}
                      </option>
                    ))}
                  </select>
                </div>
                <div>
                  <label className="mb-1 block text-slate-400">
                    Raio ({radiusKm} km)
                  </label>
                  <input
                    type="range"
                    min={50}
                    max={400}
                    step={10}
                    value={radiusKm}
                    onChange={(e) => setRadiusKm(Number(e.target.value))}
                    className="mt-2 w-full accent-amber-400"
                  />
                </div>
              </div>
              <p className="text-[11px] text-amber-300/90">
                Dica: clique em qualquer lugar do mapa para buscar os aeroportos
                mais baratos ao redor desse ponto.
              </p>
            </div>
          )}

          {mode === "region" && (
            <p className="rounded-lg border border-sky-500/30 bg-sky-500/10 p-2.5 text-[11px] text-sky-200">
              Navegue/dê zoom no mapa até a região desejada e clique abaixo para
              buscar os destinos mais baratos dentro da área visível.
            </p>
          )}

          <div className="grid grid-cols-2 gap-2 pt-1">
            <div>
              <label className="mb-1 block text-slate-400">Início da ida (UTC)</label>
              <input
                type="datetime-local"
                value={departStart}
                onChange={(e) => setDepartStart(e.target.value)}
                className="w-full rounded-lg border border-slate-700 bg-slate-900 px-2.5 py-1.5 text-slate-100"
              />
            </div>
            <div>
              <label className="mb-1 block text-slate-400">Fim da janela ida</label>
              <input
                type="datetime-local"
                value={departEnd}
                onChange={(e) => setDepartEnd(e.target.value)}
                className="w-full rounded-lg border border-slate-700 bg-slate-900 px-2.5 py-1.5 text-slate-100"
              />
            </div>
            <div className="col-span-2">
              <label className="mb-1 block text-slate-400">Chegada máxima da ida</label>
              <input
                type="datetime-local"
                value={latestArrive}
                onChange={(e) => setLatestArrive(e.target.value)}
                className="w-full rounded-lg border border-slate-700 bg-slate-900 px-2.5 py-1.5 text-slate-100"
              />
            </div>
          </div>

          {mode === "explore" && (
            <div className="grid grid-cols-2 gap-2">
              <div>
                <label className="mb-1 block text-slate-400">Início da volta</label>
                <input
                  type="datetime-local"
                  value={returnStart}
                  onChange={(e) => setReturnStart(e.target.value)}
                  className="w-full rounded-lg border border-slate-700 bg-slate-900 px-2.5 py-1.5 text-slate-100"
                />
              </div>
              <div>
                <label className="mb-1 block text-slate-400">Fim da volta</label>
                <input
                  type="datetime-local"
                  value={returnEnd}
                  onChange={(e) => setReturnEnd(e.target.value)}
                  className="w-full rounded-lg border border-slate-700 bg-slate-900 px-2.5 py-1.5 text-slate-100"
                />
              </div>
              <div className="col-span-2">
                <label className="mb-1 block text-slate-400">Chegada máxima da volta</label>
                <input
                  type="datetime-local"
                  value={returnLatestArrive}
                  onChange={(e) => setReturnLatestArrive(e.target.value)}
                  className="w-full rounded-lg border border-slate-700 bg-slate-900 px-2.5 py-1.5 text-slate-100"
                />
              </div>
            </div>
          )}

          {providers.length > 0 && (
            <div className="rounded-lg border border-slate-800 bg-slate-900/40 p-2.5">
              <div className="mb-2 text-[11px] font-semibold text-slate-300">Fontes de dados</div>
              <div className="grid grid-cols-2 gap-2">
                {providers.map((provider) => {
                  const checked = enabledProviderIds.includes(provider.id);
                  return (
                    <label
                      key={provider.id}
                      title={provider.description}
                      className={`flex items-center gap-2 rounded-md border px-2 py-1.5 text-[11px] ${
                        provider.enabled
                          ? "cursor-pointer border-slate-700 text-slate-200"
                          : "cursor-not-allowed border-slate-800 text-slate-500"
                      }`}
                    >
                      <input
                        type="checkbox"
                        checked={checked}
                        disabled={!provider.enabled}
                        onChange={(e) => {
                          setEnabledProviderIds((current) =>
                            e.target.checked
                              ? [...current, provider.id]
                              : current.filter((id) => id !== provider.id)
                          );
                        }}
                        className="accent-sky-400"
                      />
                      <span>{provider.name}</span>
                    </label>
                  );
                })}
              </div>
            </div>
          )}

          <div className="grid grid-cols-2 gap-2">
            <div>
              <label className="mb-1 block text-slate-400">Transporte</label>
              <select
                value={transport}
                onChange={(e) => setTransport(e.target.value)}
                className="w-full rounded-lg border border-slate-700 bg-slate-900 px-2.5 py-2 text-slate-100"
              >
                <option value="ALL">Todos</option>
                <option value="BUS">Só ônibus</option>
                <option value="TRAIN">Só trem</option>
                <option value="GROUND">Terrestre</option>
                <option value="FLIGHT">Só voo</option>
              </select>
            </div>
            <div>
              <label className="mb-1 block text-slate-400">Ordenar por</label>
              <select
                value={preference}
                onChange={(e) => setPreference(e.target.value)}
                className="w-full rounded-lg border border-slate-700 bg-slate-900 px-2.5 py-2 text-slate-100"
              >
                <option value="PARETO">Melhor equilíbrio</option>
                <option value="CHEAPEST">Mais barato</option>
                <option value="FASTEST">Mais rápido</option>
              </select>
            </div>
          </div>

          <div className="flex items-center justify-between rounded-lg border border-slate-800 bg-slate-900/40 px-2.5 py-2">
            <label className="text-slate-400">Atualizar preços externos</label>
            <input
              type="checkbox"
              checked={refreshPrices}
              onChange={(e) => setRefreshPrices(e.target.checked)}
              className="accent-sky-400"
              title="Ignora o cache de offers Amadeus nesta busca"
            />
          </div>

          <div>
            <label className="mb-1 block text-slate-400">Orçamento máximo (R$, 0 = sem limite)</label>
            <input
              type="number"
              min={0}
              max={1000000}
              step={50}
              value={maxBudgetBrl}
              onChange={(e) => setMaxBudgetBrl(Math.max(0, Number(e.target.value)))}
              className="w-full rounded-lg border border-slate-700 bg-slate-900 px-2.5 py-1.5 text-slate-100"
            />
          </div>

          {/* Algorithmic constraints */}
          <div className="grid grid-cols-2 gap-2 pt-1">
            <div>
              <label className="mb-1 flex items-center gap-1 text-slate-400">
                <SlidersHorizontal className="h-3 w-3" /> Máx. terra (h)
              </label>
              <input
                type="number"
                min={1}
                max={16}
                value={Math.round(maxGroundMinutes / 60)}
                onChange={(e) =>
                  setMaxGroundMinutes(Math.max(60, Number(e.target.value) * 60))
                }
                className="w-full rounded-lg border border-slate-700 bg-slate-900 px-2.5 py-1.5 text-slate-100"
              />
            </div>
            <div>
              <label className="mb-1 block text-slate-400">
                Folga voo (min)
              </label>
              <input
                type="number"
                min={30}
                max={360}
                step={15}
                value={minAirportBufferMinutes}
                onChange={(e) =>
                  setMinAirportBufferMinutes(Number(e.target.value))
                }
                className="w-full rounded-lg border border-slate-700 bg-slate-900 px-2.5 py-1.5 text-slate-100"
              />
            </div>
          </div>

          <button
            onClick={runSearch}
            disabled={loading}
            className="w-full rounded-lg bg-sky-500 py-2 font-semibold text-slate-950 transition hover:bg-sky-400 disabled:opacity-50"
          >
            {loading
              ? "Otimizando grafo..."
              : mode === "region"
              ? "Buscar na área visível do mapa"
              : "Otimizar rotas"}
          </button>

          {latencyMs !== null && (
            <div className="text-right text-[11px] text-slate-400">
              Motor Pareto Java: <span className="text-emerald-400">{latencyMs.toFixed(2)} ms</span>
            </div>
          )}
          {error && (
            <div className="rounded-lg border border-red-500/40 bg-red-500/10 p-2 text-[11px] text-red-300">
              {error}
            </div>
          )}
        </div>

        {/* Results Feed */}
        <div className="flex-1 space-y-2.5 overflow-y-auto px-5 py-4">
          {hasSearched && !loading && !error && (
            ((mode === "point" && pointRoutes.length === 0) ||
              (mode === "explore" && exploreOptions.length === 0) ||
              (mode === "gateway" && gatewayOptions.length === 0) ||
              (mode === "region" && regionRoutes.length === 0)) && (
              <div className="rounded-lg border border-amber-500/30 bg-amber-500/10 p-3 text-xs text-amber-200">
                Nenhuma rota encontrada com estes filtros e datas. Tente ampliar o período,
                aumentar o raio ou mudar o transporte.
              </div>
            )
          )}
          {mode === "point" &&
            pointRoutes.map((it, idx) => (
              <ItineraryCard
                key={idx}
                title={idx === 0 ? "Mais barata (Pareto)" : `Opção ${idx + 1}`}
                itinerary={it}
                selected={activeItinerary === it}
                onSelect={() => setActiveItinerary(it)}
              />
            ))}

          {mode === "explore" &&
            exploreOptions.map((opt) => (
              <div
                key={opt.destination.code}
                onClick={() => setActiveItinerary(opt.outbound)}
                className={`cursor-pointer rounded-xl border p-3 transition ${
                  activeItinerary === opt.outbound
                    ? "border-emerald-400 bg-slate-900"
                    : "border-slate-800 bg-slate-900/50 hover:border-slate-700"
                }`}
              >
                <div className="flex items-center justify-between">
                  <span className="font-semibold text-white">
                    {opt.destination.name} ({opt.destination.countryCode})
                  </span>
                  <span className="text-sm font-bold text-emerald-400">
                    R$ {opt.totalCostBrl.toFixed(2)}
                  </span>
                </div>
                <div className="mt-1 text-[11px] text-slate-400">
                  Ida: R$ {opt.outbound.totalCostBrl.toFixed(2)} (
                  {formatDuration(opt.outbound.totalDurationMinutes)}) · Volta: R${" "}
                  {opt.inbound.totalCostBrl.toFixed(2)}
                </div>
              </div>
            ))}

          {mode === "gateway" &&
            gatewayOptions.map((gw) => (
              <ItineraryCard
                key={gw.gatewayAirport.code}
                title={`${gw.gatewayAirport.code} · ${gw.gatewayAirport.name} (${gw.airportToTargetKm.toFixed(0)} km)`}
                itinerary={gw.fullItinerary}
                selected={activeItinerary === gw.fullItinerary}
                onSelect={() => setActiveItinerary(gw.fullItinerary)}
              />
            ))}

          {mode === "region" &&
            regionRoutes.map((it) => (
              <ItineraryCard
                key={it.destination.code}
                title={`${it.destination.name} (${it.destination.code})`}
                itinerary={it}
                selected={activeItinerary === it}
                onSelect={() => setActiveItinerary(it)}
              />
            ))}
        </div>
      </aside>

      {/* Right Interactive Map */}
      <main className="h-[42dvh] min-h-[280px] flex-1 md:h-full md:min-h-0">
        <TravelMap
          locations={locations}
          activeItinerary={activeItinerary}
          exploreOptions={exploreOptions}
          gatewayOptions={gatewayOptions}
          regionRoutes={regionRoutes}
          gatewayCenter={gatewayCenter}
          mode={mode}
          onMapClickPoint={(lat, lon) => {
            setClickedPoint({ lat, lon });
          }}
          onSelectExploreOption={(opt) => setActiveItinerary(opt.outbound)}
          onSelectGatewayOption={(gw) => setActiveItinerary(gw.fullItinerary)}
          onSelectRegionRoute={(it) => setActiveItinerary(it)}
          onBoundsChange={setCurrentBounds}
        />
      </main>
    </div>
  );
}

function ItineraryCard({
  title,
  itinerary,
  selected,
  onSelect,
}: {
  title: string;
  itinerary: Itinerary;
  selected: boolean;
  onSelect: () => void;
}) {
  return (
    <div
      onClick={onSelect}
      className={`cursor-pointer rounded-xl border p-3 transition ${
        selected
          ? "border-sky-400 bg-slate-900"
          : "border-slate-800 bg-slate-900/50 hover:border-slate-700"
      }`}
    >
      <div className="flex items-start justify-between gap-2">
        <div>
          <div className="text-xs font-semibold text-slate-200">{title}</div>
          <div className="text-[11px] text-slate-400">
            Duração: {formatDuration(itinerary.totalDurationMinutes)} ·{" "}
            {itinerary.flightLegsCount} voo(s)
            {itinerary.minTransferBufferMinutes > 0 &&
              ` · Folga mín: ${itinerary.minTransferBufferMinutes}m`}
          </div>
        </div>
        <div className="text-sm font-bold text-emerald-400">
          R$ {itinerary.totalCostBrl.toFixed(2)}
        </div>
      </div>

      <div className="mt-2.5 space-y-1.5 border-t border-slate-800 pt-2">
        {itinerary.legs.map((leg, i) => (
          <div
            key={i}
            className="flex items-center justify-between gap-2 text-[11px]"
          >
            <div className="flex items-center gap-1.5 truncate text-slate-300">
              <ModeBadge mode={leg.mode} />
              <span className="truncate">
                {leg.from.code} → {leg.to.code} ({leg.carrier})
              </span>
            </div>
            <span className="shrink-0 text-slate-400">
              R$ {leg.costBrl.toFixed(0)}
            </span>
          </div>
        ))}
      </div>
    </div>
  );
}
