// The server's map view as GeoJSON for the layers of the app's board style (app/src/main/assets/board-style.json),
// with the feature properties the app gives them (app/.../ui/map/MapGeoJson.kt and LandmarkMarkers.kt).
import type { Feature, FeatureCollection, Geometry } from "geojson";
import { Owners, type OwnerGroup } from "../owners";
import { agedPastel, agedWhite, type PlayerColor } from "../palette";
import type { LandmarkDto, LonLat, MapViewDto, PolygonCoords, RunTrackDto } from "../types";
import { groupBadge, markerImageId, markerOf, pendingMarkerOf, stripes, marker, type MapImage } from "./images";

export type Collection = FeatureCollection<Geometry>;

export const EMPTY: Collection = { type: "FeatureCollection", features: [] };

/** A short hash of a string, for image names that change with the look. */
function hash(s: string): string {
  let h = 0;
  for (let i = 0; i < s.length; i++) h = (Math.imul(h, 31) + s.charCodeAt(i)) | 0;
  return (h >>> 0).toString(16);
}

function lookOf(group: OwnerGroup): string {
  return hash(group.members.map((m) => `${m.id}:${m.name}:${m.colorIndex}:${m.isMe}`).join("|"));
}

export const badgeImageId = (g: OwnerGroup) => `badge-${g.key}-${lookOf(g)}`;
/** The stripes of [g], lighter for land earning [agingPercent] (rule 30). */
export const stripeImageId = (g: OwnerGroup, agingPercent?: number) =>
  `stripes-${g.key}-${lookOf(g)}-${Math.round(agedWhite(agingPercent) * 100)}`;

/** The images a render needs, by name, drawn when the map first asks for one. */
export type ImageMakers = Map<string, () => MapImage>;

/** The sort key steps: my largest pieces, then my other land, then everybody else's (each by area within). */
const BADGE_SORT_STEP = 1e9;

export interface Render {
  territory: Collection;
  badges: Collection;
  landmarks: Collection;
  runs: Collection;
  images: ImageMakers;
  /** My land in m². */
  myAreaM2: number;
}

/** Everything the map draws of [view], with names and colours from [owners]. */
export function renderView(view: MapViewDto, owners: Owners): Render {
  const images: ImageMakers = new Map();
  const meId = owners.me?.id;
  const territory: Feature[] = [];
  let myAreaM2 = 0;
  for (const land of view.lands) {
    const g = owners.group(land.owners);
    const first = g.members[0]!;
    // One entry per owner set and aging step: the white border between entries keeps the steps apart, and aged land
    // is drawn slightly lighter at each step
    const props: Record<string, unknown> = {
      key: g.key,
      pastel: agedPastel(first.color, land.agingPercent),
      base: first.color.base,
      gained: land.lastGainSeq,
      aging: land.agingPercent ?? 100,
    };
    if (g.members.length > 1) {
      const id = stripeImageId(g, land.agingPercent);
      if (!images.has(id)) images.set(id, () => stripes(g, agedWhite(land.agingPercent)));
      props.pattern = id;
    }
    if (meId && land.owners.includes(meId)) myAreaM2 += land.areaM2;
    territory.push({
      type: "Feature",
      geometry: { type: "MultiPolygon", coordinates: land.polygons },
      properties: props,
    });
  }

  const largest = new Map<string, number>();
  for (const b of view.badges) {
    const key = owners.group(b.owners).key;
    largest.set(key, Math.max(largest.get(key) ?? 0, b.areaM2));
  }
  const badges: Feature[] = view.badges.map((b) => {
    const g = owners.group(b.owners);
    const id = badgeImageId(g);
    if (!images.has(id)) images.set(id, () => groupBadge(g));
    const mine = !!meId && b.owners.includes(meId);
    const keep = mine && b.areaM2 === largest.get(g.key);
    const step = keep ? -BADGE_SORT_STEP : mine ? 0 : BADGE_SORT_STEP;
    const props: Record<string, unknown> = { icon: id, key: g.key, area: b.areaM2, sort: step - b.areaM2 };
    if (keep) props.keep = true;
    return { type: "Feature", geometry: { type: "Point", coordinates: [b.lon, b.lat] }, properties: props };
  });

  const landmarks = landmarkFeatures(view, owners, images);

  const runs: Feature[] = Object.entries(view.tracks)
    .filter(([, segments]) => segments.some((s) => s.length >= 2))
    .map(([id, segments]) => ({
      type: "Feature",
      geometry: { type: "MultiLineString", coordinates: segments.filter((s) => s.length >= 2) },
      properties: { id },
    }));

  return {
    territory: { type: "FeatureCollection", features: territory },
    badges: { type: "FeatureCollection", features: badges },
    landmarks,
    runs: { type: "FeatureCollection", features: runs },
    images,
    myAreaM2,
  };
}

/** Approved landmarks only, the oldest approval first; pending proposals show only while picking a spot. */
export function approvedLandmarks(landmarks: LandmarkDto[]): LandmarkDto[] {
  return landmarks
    .filter((l) => l.state === "approved" && l.approvedAtMs !== undefined)
    .sort((a, b) => a.approvedAtMs! - b.approvedAtMs! || (a.id < b.id ? -1 : 1));
}

export function pendingLandmarks(landmarks: LandmarkDto[]): LandmarkDto[] {
  return landmarks.filter((l) => (l.state ?? "pending") === "pending");
}

function landmarkFeatures(view: MapViewDto, owners: Owners, images: ImageMakers): Collection {
  const holders = new Map(view.holders.map((h) => [h.landmarkId, h]));
  const features: Feature[] = approvedLandmarks(view.landmarks).map((l) => {
    const holder = holders.get(l.id);
    const group = holder ? owners.group(holder.owners) : null;
    const m = markerOf(l.icon, group?.members ?? [], !!holder?.photo);
    const id = markerImageId(m);
    if (!images.has(id)) images.set(id, () => marker(m));
    const props: Record<string, unknown> = { icon: id, id: l.id };
    if (group) props.key = group.key;
    return { type: "Feature", geometry: { type: "Point", coordinates: [l.lon, l.lat] }, properties: props };
  });
  return { type: "FeatureCollection", features };
}

/** The hollow markers of pending proposals, for picking a spot; no `id`, so a tap opens nothing. */
export function pendingFeatures(pending: LandmarkDto[], images: ImageMakers): Feature[] {
  return pending.map((l) => {
    const m = pendingMarkerOf(l.icon);
    const id = markerImageId(m);
    if (!images.has(id)) images.set(id, () => marker(m));
    return { type: "Feature", geometry: { type: "Point", coordinates: [l.lon, l.lat] }, properties: { icon: id } };
  });
}

const EARTH_RADIUS_M = 6_371_008.8;
const rad = (d: number) => (d * Math.PI) / 180;

/** The distance between two points in metres (haversine). */
export function distanceM(a: LonLat, b: LonLat): number {
  const dLat = rad(b[1] - a[1]);
  const dLon = rad(b[0] - a[0]);
  const h = Math.sin(dLat / 2) ** 2 + Math.cos(rad(a[1])) * Math.cos(rad(b[1])) * Math.sin(dLon / 2) ** 2;
  return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1, Math.sqrt(h)));
}

const CIRCLE_POINTS = 48;

/** A polygon of 48 corners [radiusM] around each of [centres]. */
export function circles(centres: LonLat[], radiusM: number): Collection {
  return {
    type: "FeatureCollection",
    features: centres.map(([lon, lat]) => {
      const dLat = radiusM / ((EARTH_RADIUS_M * Math.PI) / 180);
      const dLon = dLat / Math.cos(rad(lat));
      const ring: LonLat[] = [];
      for (let i = 0; i <= CIRCLE_POINTS; i++) {
        const a = (2 * Math.PI * (i % CIRCLE_POINTS)) / CIRCLE_POINTS;
        ring.push([lon + dLon * Math.cos(a), lat + dLat * Math.sin(a)]);
      }
      return { type: "Feature", geometry: { type: "Polygon", coordinates: [ring] }, properties: {} };
    }),
  };
}

export type Bounds = [[number, number], [number, number]];

/** The box around the outer rings of the lands of [view] that [ownerId] holds (all land without one); null for none. */
export function landBounds(view: MapViewDto, ownerId?: string): Bounds | null {
  let minLon = Infinity;
  let minLat = Infinity;
  let maxLon = -Infinity;
  let maxLat = -Infinity;
  for (const land of view.lands) {
    if (ownerId && !land.owners.includes(ownerId)) continue;
    for (const polygon of land.polygons) {
      for (const [lon, lat] of polygon[0] ?? []) {
        minLon = Math.min(minLon, lon);
        minLat = Math.min(minLat, lat);
        maxLon = Math.max(maxLon, lon);
        maxLat = Math.max(maxLat, lat);
      }
    }
  }
  if (!Number.isFinite(minLon)) return null;
  return [
    [minLon, minLat],
    [maxLon, maxLat],
  ];
}

/** What shows over the land for a story (see BoardMap.setOverlay). */
export interface Overlay {
  /** The owner set keys of the land kept bright, the rest dimmed; [] dims all, null dims nothing. */
  bright: string[] | null;
  /** A run's land in pastel with a white edge. */
  focus: { polygons: PolygonCoords[]; color: PlayerColor } | null;
  /** An outline: the land story's run land still held, a loss in the player view. */
  selected: { polygons: PolygonCoords[]; color: PlayerColor } | null;
  /** A run's track in its runner's colour, the line back of a loop closed by hand dashed. */
  track: { segments: LonLat[][]; closeLine: LonLat[] | null; color: string } | null;
  /** My own uploaded tracks step aside. */
  hideMyRuns: boolean;
}

export const NO_OVERLAY: Overlay = { bright: null, focus: null, selected: null, track: null, hideMyRuns: false };

/** One MultiPolygon feature of [polygons] with [props]; nothing for none. */
export function polygonFeatures(polygons: PolygonCoords[], props: Record<string, unknown>): Collection {
  if (!polygons.length) return EMPTY;
  return {
    type: "FeatureCollection",
    features: [{ type: "Feature", geometry: { type: "MultiPolygon", coordinates: polygons }, properties: props }],
  };
}

/** One MultiLineString feature of the [lines] with two points or more; nothing for none. */
export function lineFeatures(lines: LonLat[][]): Collection {
  const drawn = lines.filter((l) => l.length >= 2);
  if (!drawn.length) return EMPTY;
  return {
    type: "FeatureCollection",
    features: [{ type: "Feature", geometry: { type: "MultiLineString", coordinates: drawn }, properties: {} }],
  };
}

/** A run's track as lines, one per part (split where it resumed after a pause), and its line back. */
export function trackLines(track: RunTrackDto): { segments: LonLat[][]; closeLine: LonLat[] | null } {
  const starts = [...new Set([0, ...(track.segmentStarts ?? [])])]
    .filter((i) => i >= 0 && i < track.points.length)
    .sort((a, b) => a - b);
  const segments = starts.map((from, i) =>
    track.points.slice(from, starts[i + 1] ?? track.points.length).map((p) => [p.lon, p.lat] as LonLat),
  );
  const back = (track.closingLine ?? []).map((p) => [p.lon, p.lat] as LonLat);
  return { segments, closeLine: back.length >= 2 ? back : null };
}

/** The box around [points]; null for none. */
export function boundsOf(points: Iterable<LonLat>): Bounds | null {
  let minLon = Infinity;
  let minLat = Infinity;
  let maxLon = -Infinity;
  let maxLat = -Infinity;
  for (const [lon, lat] of points) {
    minLon = Math.min(minLon, lon);
    minLat = Math.min(minLat, lat);
    maxLon = Math.max(maxLon, lon);
    maxLat = Math.max(maxLat, lat);
  }
  if (!Number.isFinite(minLon)) return null;
  return [
    [minLon, minLat],
    [maxLon, maxLat],
  ];
}

/** The outer rings' points of [polygons]. */
export function* outerPoints(polygons: PolygonCoords[]): Generator<LonLat> {
  for (const polygon of polygons) yield* polygon[0] ?? [];
}

/** The box of a [west, south, east, north] list as the server sends it. */
export function boxBounds(box: number[] | null | undefined): Bounds | null {
  if (!box || box.length < 4) return null;
  return [
    [box[0]!, box[1]!],
    [box[2]!, box[3]!],
  ];
}
