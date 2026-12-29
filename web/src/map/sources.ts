// Filling the sources of the board style (app/src/main/assets/board-style.json).
//
// The soft glow along the border of land: a wide see-through line overlaps itself in dark spikes along tight zigzags,
// so the glow has sources of its own, which the style simplifies at every zoom; the border and the land stay exact.
// The app does the same (app/.../ui/map/LandSource.kt).
import type { Feature, Position } from "geojson";
import type { GeoJSONSource, Map as MlMap } from "maplibre-gl";
import type { Collection } from "./features";

/** How far the map zooms in. */
export const MAX_ZOOM = 19;

/** The sources of land that glows, and where the glow's own line goes ([glowFeatures]). */
export const GLOW_SOURCES: Readonly<Record<string, string>> = { territory: "territory-glow", stamp: "stamp-glow" };

/** Slivers narrower than this on average do not glow: zoomed out their glow would show without a line in it. */
const MIN_GLOW_WIDTH_M = 2;
const M_PER_DEGREE = 111_320;

/** Fills [source] of [map] with [data], and its glow's source with it, so that one never shows other land. */
export function fillSource(map: Pick<MlMap, "getSource">, source: string, data: Collection) {
  const fill = (id: string, d: Collection) => (map.getSource(id) as GeoJSONSource | undefined)?.setData(d);
  fill(source, data);
  const glow = GLOW_SOURCES[source];
  if (glow) fill(glow, glowFeatures(data));
}

/**
 * The line the glow of [land] follows, with the properties of its land. Lines, not polygons: where a strip is narrower
 * than what the style simplifies away, its ring folds up, and the app's MapLibre drops a folded polygon but draws a
 * folded line.
 */
export function glowFeatures(land: Collection): Collection {
  const features: Feature[] = [];
  for (const { geometry, properties } of land.features) {
    if (geometry.type !== "MultiPolygon") continue;
    const lines = geometry.coordinates
      .flat()
      .filter((ring) => widthM(ring) >= MIN_GLOW_WIDTH_M)
      .map(openedOnItsLongestEdge);
    if (!lines.length) continue;
    features.push({ type: "Feature", geometry: { type: "MultiLineString", coordinates: lines }, properties });
  }
  return { type: "FeatureCollection", features };
}

const widthAt = (lat: number) => Math.cos((lat * Math.PI) / 180);

/** The closed [ring] as a line from the middle of its longest edge around to it: on a straight its ends do not show. */
function openedOnItsLongestEdge(ring: Position[]): Position[] {
  const width = widthAt(ring[0]![1]!);
  let longest = 0;
  let length = -1;
  for (let i = 0; i < ring.length - 1; i++) {
    const l = Math.hypot((ring[i + 1]![0]! - ring[i]![0]!) * width, ring[i + 1]![1]! - ring[i]![1]!);
    if (l > length) [longest, length] = [i, l];
  }
  const a = ring[longest]!;
  const b = ring[longest + 1]!;
  const seam = [(a[0]! + b[0]!) / 2, (a[1]! + b[1]!) / 2];
  return [seam, ...ring.slice(longest + 1), ...ring.slice(1, longest + 1), seam];
}

/** How wide the closed [ring] is on average, taken as a strip: its area over half its length. */
function widthM(ring: Position[]): number {
  const [x0, y0] = ring[0]! as [number, number];
  const width = widthAt(y0);
  let twice = 0;
  let length = 0;
  for (let i = 1; i < ring.length; i++) {
    const [ax, ay] = [(ring[i - 1]![0]! - x0) * width, ring[i - 1]![1]! - y0];
    const [bx, by] = [(ring[i]![0]! - x0) * width, ring[i]![1]! - y0];
    twice += ax * by - bx * ay;
    length += Math.hypot(bx - ax, by - ay);
  }
  return length > 0 ? (Math.abs(twice) / length) * M_PER_DEGREE : 0;
}
