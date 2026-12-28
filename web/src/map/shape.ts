import type { PolygonCoords } from "../types";

/**
 * [polygons] as an SVG path within [size] pixels, north up, in the middle; [box] is west, south, east, north. With
 * [holes] the land cut out of them too (draw it with the fill rule "evenodd").
 */
export function shapePath(polygons: PolygonCoords[], box: number[], size: number, holes = false): string {
  const [west, south, east, north] = box as [number, number, number, number];
  const squeeze = Math.cos((((south + north) / 2) * Math.PI) / 180);
  const [w, h] = [(east - west) * squeeze, north - south];
  const scale = size / Math.max(w, h, 1e-9);
  const x = (lon: number) => ((size - w * scale) / 2 + (lon - west) * squeeze * scale).toFixed(1);
  const y = (lat: number) => ((size - h * scale) / 2 + (north - lat) * scale).toFixed(1);
  return polygons
    .flatMap((p) => (holes ? p : p.slice(0, 1)))
    .map((ring) => `M${ring.map(([lon, lat]) => `${x(lon!)} ${y(lat!)}`).join("L")}Z`)
    .join("");
}
