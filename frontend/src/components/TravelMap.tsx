"use client";

import { useEffect, useRef } from "react";
import maplibregl from "maplibre-gl";
import type {
  GatewayOption,
  Itinerary,
  LocationNode,
  MapBounds,
  RoundTripOption,
} from "@/types/roamgraph";

interface TravelMapProps {
  locations: LocationNode[];
  activeItinerary: Itinerary | null;
  exploreOptions: RoundTripOption[];
  gatewayOptions: GatewayOption[];
  regionRoutes: Itinerary[];
  gatewayCenter: { lat: number; lon: number; radiusKm: number } | null;
  mode: "point" | "explore" | "gateway" | "region";
  onMapClickPoint?: (lat: number, lon: number) => void;
  onSelectExploreOption?: (opt: RoundTripOption) => void;
  onSelectGatewayOption?: (opt: GatewayOption) => void;
  onSelectRegionRoute?: (it: Itinerary) => void;
  onBoundsChange?: (bounds: MapBounds) => void;
}

const DARK_STYLE_URL =
  "https://basemaps.cartocdn.com/gl/dark-matter-gl-style/style.json";

/**
 * Generates a curved great-circle-like arc on the map for flight legs.
 */
function buildArcCoordinates(
  from: [number, number],
  to: [number, number],
  segments = 32
): [number, number][] {
  const [lon1, lat1] = from;
  const [lon2, lat2] = to;
  const dx = lon2 - lon1;
  const dy = lat2 - lat1;
  const dist = Math.hypot(dx, dy);
  if (dist < 0.01) {
    return [from, to];
  }
  // Perpendicular offset proportional to distance for a clean airline arc
  const nx = -dy / dist;
  const ny = dx / dist;
  const curveHeight = Math.min(dist * 0.16, 4.5);

  const coords: [number, number][] = [];
  for (let i = 0; i <= segments; i++) {
    const t = i / segments;
    const arch = Math.sin(Math.PI * t) * curveHeight;
    coords.push([lon1 + dx * t + nx * arch, lat1 + dy * t + ny * arch]);
  }
  return coords;
}

function buildCirclePolygon(
  lat: number,
  lon: number,
  radiusKm: number,
  steps = 64
): [number, number][] {
  const coords: [number, number][] = [];
  const latRad = (lat * Math.PI) / 180;
  const degLat = radiusKm / 111.32;
  const degLon = radiusKm / (111.32 * Math.max(0.2, Math.cos(latRad)));

  for (let i = 0; i <= steps; i++) {
    const theta = (i / steps) * 2 * Math.PI;
    coords.push([lon + degLon * Math.cos(theta), lat + degLat * Math.sin(theta)]);
  }
  return coords;
}

export default function TravelMap({
  locations,
  activeItinerary,
  exploreOptions,
  gatewayOptions,
  regionRoutes,
  gatewayCenter,
  mode,
  onMapClickPoint,
  onSelectExploreOption,
  onSelectGatewayOption,
  onSelectRegionRoute,
  onBoundsChange,
}: TravelMapProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const mapRef = useRef<maplibregl.Map | null>(null);
  const markersRef = useRef<maplibregl.Marker[]>([]);
  const modeRef = useRef(mode);
  const onMapClickRef = useRef(onMapClickPoint);
  const onBoundsRef = useRef(onBoundsChange);

  modeRef.current = mode;
  onMapClickRef.current = onMapClickPoint;
  onBoundsRef.current = onBoundsChange;

  useEffect(() => {
    if (!containerRef.current || mapRef.current) return;

    const map = new maplibregl.Map({
      container: containerRef.current,
      style: DARK_STYLE_URL,
      center: [10.5, 47.5],
      zoom: 4.1,
    });

    map.addControl(new maplibregl.NavigationControl(), "top-right");

    const emitBounds = () => {
      const b = map.getBounds();
      onBoundsRef.current?.({
        minLat: b.getSouth(),
        maxLat: b.getNorth(),
        minLon: b.getWest(),
        maxLon: b.getEast(),
      });
    };

    map.on("load", () => {
      map.addSource("flight-legs", {
        type: "geojson",
        data: { type: "FeatureCollection", features: [] },
      });
      map.addSource("ground-legs", {
        type: "geojson",
        data: { type: "FeatureCollection", features: [] },
      });
      map.addSource("gateway-circle", {
        type: "geojson",
        data: { type: "FeatureCollection", features: [] },
      });

      map.addLayer({
        id: "gateway-circle-fill",
        type: "fill",
        source: "gateway-circle",
        paint: {
          "fill-color": "#f59e0b",
          "fill-opacity": 0.08,
        },
      });
      map.addLayer({
        id: "gateway-circle-line",
        type: "line",
        source: "gateway-circle",
        paint: {
          "line-color": "#f59e0b",
          "line-width": 1.5,
          "line-dasharray": [4, 3],
        },
      });

      map.addLayer({
        id: "ground-legs-layer",
        type: "line",
        source: "ground-legs",
        layout: { "line-cap": "round", "line-join": "round" },
        paint: {
          "line-color": "#10b981",
          "line-width": 3.5,
          "line-dasharray": [2, 2],
        },
      });

      map.addLayer({
        id: "flight-legs-layer",
        type: "line",
        source: "flight-legs",
        layout: { "line-cap": "round", "line-join": "round" },
        paint: {
          "line-color": "#38bdf8",
          "line-width": 3,
        },
      });

      emitBounds();
    });

    map.on("moveend", emitBounds);

    map.on("click", (e) => {
      if (modeRef.current === "gateway") {
        onMapClickRef.current?.(e.lngLat.lat, e.lngLat.lng);
      }
    });

    mapRef.current = map;
    return () => {
      markersRef.current.forEach((m) => m.remove());
      markersRef.current = [];
      map.remove();
      mapRef.current = null;
    };
  }, []);

  // Update route lines & circle overlay
  useEffect(() => {
    const map = mapRef.current;
    if (!map || !map.isStyleLoaded()) return;

    const flightFeatures: GeoJSON.Feature[] = [];
    const groundFeatures: GeoJSON.Feature[] = [];

    if (activeItinerary) {
      for (const leg of activeItinerary.legs) {
        const from: [number, number] = [leg.from.lon, leg.from.lat];
        const to: [number, number] = [leg.to.lon, leg.to.lat];
        if (leg.mode === "FLIGHT") {
          flightFeatures.push({
            type: "Feature",
            properties: { label: `${leg.from.code} → ${leg.to.code}` },
            geometry: {
              type: "LineString",
              coordinates: buildArcCoordinates(from, to),
            },
          });
        } else {
          groundFeatures.push({
            type: "Feature",
            properties: { label: `${leg.from.code} → ${leg.to.code}` },
            geometry: {
              type: "LineString",
              coordinates: [from, to],
            },
          });
        }
      }
    }

    const flightSrc = map.getSource("flight-legs") as
      | maplibregl.GeoJSONSource
      | undefined;
    const groundSrc = map.getSource("ground-legs") as
      | maplibregl.GeoJSONSource
      | undefined;
    const circleSrc = map.getSource("gateway-circle") as
      | maplibregl.GeoJSONSource
      | undefined;

    flightSrc?.setData({ type: "FeatureCollection", features: flightFeatures });
    groundSrc?.setData({ type: "FeatureCollection", features: groundFeatures });

    if (gatewayCenter && mode === "gateway") {
      circleSrc?.setData({
        type: "FeatureCollection",
        features: [
          {
            type: "Feature",
            properties: {},
            geometry: {
              type: "Polygon",
              coordinates: [
                buildCirclePolygon(
                  gatewayCenter.lat,
                  gatewayCenter.lon,
                  gatewayCenter.radiusKm
                ),
              ],
            },
          },
        ],
      });
    } else {
      circleSrc?.setData({ type: "FeatureCollection", features: [] });
    }

    // Keep the user's viewport when exploring a map region. Route searches must not
    // silently undo zoom or pan gestures.
    if (mode !== "region" && activeItinerary && activeItinerary.legs.length > 0) {
      const bounds = new maplibregl.LngLatBounds();
      for (const leg of activeItinerary.legs) {
        bounds.extend([leg.from.lon, leg.from.lat]);
        bounds.extend([leg.to.lon, leg.to.lat]);
      }
      map.fitBounds(bounds, { padding: 80, maxZoom: 6.5, duration: 600 });
    }
  }, [activeItinerary, gatewayCenter, mode]);

  // Update interactive markers (nodes + price pills)
  useEffect(() => {
    const map = mapRef.current;
    if (!map) return;

    markersRef.current.forEach((m) => m.remove());
    markersRef.current = [];

    const highlightedCodes = new Set<string>();
    if (activeItinerary) {
      for (const leg of activeItinerary.legs) {
        highlightedCodes.add(leg.from.code);
        highlightedCodes.add(leg.to.code);
      }
    }

    // Base city & airport dots
    for (const loc of locations) {
      const isHighlighted = highlightedCodes.has(loc.code);
      const el = document.createElement("div");
      el.className = "cursor-pointer transition-transform hover:scale-125";
      el.style.width = isHighlighted ? "12px" : loc.type === "CITY" ? "8px" : "6px";
      el.style.height = el.style.width;
      el.style.borderRadius = "9999px";
      el.style.border = "1.5px solid #090d16";
      el.style.backgroundColor = isHighlighted
        ? "#f8fafc"
        : loc.type === "CITY"
        ? "#10b981"
        : "#38bdf8";

      const popup = new maplibregl.Popup({ offset: 12 }).setHTML(
        `<div class="text-xs"><div class="font-semibold">${loc.name} (${loc.code})</div><div class="text-slate-400">${loc.type} · ${loc.countryCode}</div></div>`
      );
      const marker = new maplibregl.Marker({ element: el })
        .setLngLat([loc.lon, loc.lat])
        .setPopup(popup)
        .addTo(map);
      markersRef.current.push(marker);
    }

    // Price badges for Explore mode
    if (mode === "explore") {
      for (const opt of exploreOptions) {
        const badge = document.createElement("button");
        badge.type = "button";
        badge.className =
          "px-2 py-0.5 rounded-full text-[11px] font-bold bg-emerald-500 text-slate-950 shadow-lg border border-emerald-200 cursor-pointer hover:bg-emerald-400";
        badge.textContent = `${opt.destination.name} · R$ ${opt.totalCostBrl.toFixed(0)}`;
        badge.onclick = (ev) => {
          ev.stopPropagation();
          onSelectExploreOption?.(opt);
        };
        const m = new maplibregl.Marker({ element: badge, anchor: "bottom" })
          .setLngLat([opt.destination.lon, opt.destination.lat])
          .setOffset([0, -8])
          .addTo(map);
        markersRef.current.push(m);
      }
    }

    // Price badges for Gateway mode
    if (mode === "gateway") {
      for (const gw of gatewayOptions) {
        const badge = document.createElement("button");
        badge.type = "button";
        badge.className =
          "px-2 py-0.5 rounded-full text-[11px] font-bold bg-amber-400 text-slate-950 shadow-lg border border-amber-100 cursor-pointer hover:bg-amber-300";
        badge.textContent = `${gw.gatewayAirport.code} · R$ ${gw.fullItinerary.totalCostBrl.toFixed(0)}`;
        badge.onclick = (ev) => {
          ev.stopPropagation();
          onSelectGatewayOption?.(gw);
        };
        const m = new maplibregl.Marker({ element: badge, anchor: "bottom" })
          .setLngLat([gw.gatewayAirport.lon, gw.gatewayAirport.lat])
          .setOffset([0, -8])
          .addTo(map);
        markersRef.current.push(m);
      }
    }

    // Price badges for Region mode
    if (mode === "region") {
      for (const it of regionRoutes) {
        const badge = document.createElement("button");
        badge.type = "button";
        badge.className =
          "px-2 py-0.5 rounded-full text-[11px] font-bold bg-sky-400 text-slate-950 shadow-lg border border-sky-100 cursor-pointer hover:bg-sky-300";
        badge.textContent = `${it.destination.code} · R$ ${it.totalCostBrl.toFixed(0)}`;
        badge.onclick = (ev) => {
          ev.stopPropagation();
          onSelectRegionRoute?.(it);
        };
        const m = new maplibregl.Marker({ element: badge, anchor: "bottom" })
          .setLngLat([it.destination.lon, it.destination.lat])
          .setOffset([0, -8])
          .addTo(map);
        markersRef.current.push(m);
      }
    }
  }, [
    locations,
    activeItinerary,
    exploreOptions,
    gatewayOptions,
    regionRoutes,
    mode,
    onSelectExploreOption,
    onSelectGatewayOption,
    onSelectRegionRoute,
  ]);

  return (
    <div className="relative h-full w-full">
      <div ref={containerRef} className="h-full w-full" />
      <div className="pointer-events-none absolute bottom-4 left-4 flex items-center gap-3 rounded-xl border border-slate-700/80 bg-slate-950/85 px-3 py-2 text-xs text-slate-300 backdrop-blur">
        <span className="flex items-center gap-1.5">
          <span className="inline-block h-0.5 w-4 bg-sky-400" /> Voo
        </span>
        <span className="flex items-center gap-1.5">
          <span className="inline-block h-0.5 w-4 border-t-2 border-dashed border-emerald-400" />{" "}
          Ônibus / Trem / Transfer
        </span>
        <span className="flex items-center gap-1.5">
          <span className="inline-block h-2 w-2 rounded-full bg-emerald-400" />{" "}
          Cidade
        </span>
        <span className="flex items-center gap-1.5">
          <span className="inline-block h-2 w-2 rounded-full bg-sky-400" />{" "}
          Aeroporto
        </span>
      </div>
    </div>
  );
}
