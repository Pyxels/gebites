// Run playback (Look > Motion): a run's detail plays the run once its camera framed it with its track: a dot in the
// runner's colour with a white ring moves along the track in [PLAYBACK_MS] at an even speed, jumping the gaps between
// its parts, then along the line back of a run closed by hand. Each loop's land stamps in as the dot closes it, in the
// runner's look as the detail shows the run's land, and the run's land grows loop by loop. At the end the dot stays as the end marker beside a
// small start marker. The timing is the app's (core RunPlayback.kt, app ui/map/Playback.kt).
import { boundsOf, distanceM, EMPTY, outerPoints, type Collection } from "./map/features";
import { STAMP_DROP_MS, STAMP_MS, stampFeatures, type StampLand } from "./stamp";
import type { LonLat, PlaybackLoopDto, PolygonCoords, RunTrackDto } from "./types";

/** A run plays back in this long, however long it was. */
export const PLAYBACK_MS = 2_500;

/**
 * The line the dot runs along: [points] (the track, then the line back) with the distance along it to each
 * ([distances], metres; a jump between parts adds nothing), the first [trackSize] of them the track's.
 */
export interface PlaybackPath {
  points: LonLat[];
  distances: number[];
  trackSize: number;
}

/** The path of [track]: its points split at its segment starts, then its line back when it was closed by hand. */
export function playbackPath(track: RunTrackDto): PlaybackPath {
  const own = track.points.map((p) => [p.lon, p.lat] as LonLat);
  const all = [...own, ...(track.closingLine ?? []).map((p) => [p.lon, p.lat] as LonLat)];
  const starts = new Set(track.segmentStarts ?? []);
  const distances = all.map(() => 0);
  for (let k = 1; k < all.length; k++) {
    const jump = k < own.length && starts.has(k);
    distances[k] = distances[k - 1]! + (jump ? 0 : distanceM(all[k - 1]!, all[k]!));
  }
  return { points: all, distances, trackSize: own.length };
}

const lengthOf = (path: PlaybackPath) => path.distances[path.distances.length - 1] ?? 0;

/** Where the dot is [elapsed] ms into the playback (at the end from [PLAYBACK_MS] on); null for an empty path. */
export function dotAt(path: PlaybackPath, elapsed: number): LonLat | null {
  const { points, distances } = path;
  if (!points.length) return null;
  const f = Math.min(1, Math.max(0, elapsed / PLAYBACK_MS));
  const length = lengthOf(path);
  if (f >= 1) return points[points.length - 1]!;
  if (length <= 0) return points[0]!;
  const target = length * f;
  // The last point at or before the target; after a jump the dot is at the next part's start
  let lo = 0;
  let hi = points.length - 1;
  while (lo < hi) {
    const mid = Math.ceil((lo + hi) / 2);
    if (distances[mid]! <= target) lo = mid;
    else hi = mid - 1;
  }
  if (lo === points.length - 1) return points[lo]!;
  const a = points[lo]!;
  const b = points[lo + 1]!;
  const span = distances[lo + 1]! - distances[lo]!;
  if (span <= 0) return b;
  const q = (target - distances[lo]!) / span;
  return [a[0] + (b[0] - a[0]) * q, a[1] + (b[1] - a[1]) * q];
}

/**
 * When the dot reaches track point [index] (see PlaybackLoopDto.index): at the end for the line back's loops (an index
 * from the track's size on).
 */
export function loopStartMs(path: PlaybackPath, index: number): number {
  if (index >= path.trackSize) return PLAYBACK_MS;
  const length = lengthOf(path);
  if (length <= 0) return 0;
  return Math.floor((PLAYBACK_MS * path.distances[Math.max(0, index)]!) / length);
}

/** The `playback` source's features [elapsed] ms into the playback: the start marker and the dot, in [base]. */
export function playbackFeatures(path: PlaybackPath, elapsed: number, base: string): Collection {
  const start = path.points[0];
  if (!start) return EMPTY;
  const dot = dotAt(path, elapsed) ?? start;
  return {
    type: "FeatureCollection",
    features: (
      [
        ["start", start],
        ["dot", dot],
      ] as const
    ).map(([kind, at]) => ({
      type: "Feature",
      geometry: { type: "Point", coordinates: at },
      properties: { kind, base },
    })),
  };
}

/** How long a playback of loops that start at [starts] takes: the dot's run, or the last stamp's end. */
export const playbackMs = (starts: number[]) =>
  Math.max(PLAYBACK_MS, (starts.length ? Math.max(...starts) : 0) + STAMP_MS);

/** How many loops of those that start at [starts] (in order) are down [elapsed] ms in: the run's land holds theirs. */
export const loopsDown = (starts: number[], elapsed: number) =>
  starts.filter((s) => elapsed >= s + STAMP_DROP_MS).length;

/** The `stamp` source's features [elapsed] ms in: each loop's [lands] stamping in together from its start ([starts]). */
export function playbackStampFeatures(lands: StampLand[][], starts: number[], elapsed: number): Collection {
  return {
    type: "FeatureCollection",
    features: lands.flatMap((loop, k) => loop.flatMap((l) => stampFeatures([l], elapsed - starts[k]!).features)),
  };
}

/** The land each of [loops] stamps in: one shape in the runner's [color], the look the detail gives the run's land. */
export function runnerLandsOf(loops: PlaybackLoopDto[], color: { pastel: string; base: string }): StampLand[][] {
  return loops.map((l) => {
    const polygons = grownLand([l], 1);
    // A loop's land can have very many points: no spread into Math.min
    const bounds = boundsOf(outerPoints(polygons));
    if (!bounds) return [];
    return [{ seq: l.index, polygons, bounds, pastel: color.pastel, base: color.base }];
  });
}

/**
 * The land of the first [down] of [loops]: the run's land as it grew so far. Each loop's as one shape ([land]), so no
 * seams show between its holders; from a server that does not send it, its holders' land together.
 */
export function grownLand(loops: PlaybackLoopDto[], down: number): PolygonCoords[] {
  return loops
    .slice(0, down)
    .flatMap((l) => (l.land?.length ? l.land : (l.lands ?? []).flatMap((land) => land.polygons)));
}

/** Whether motion is turned down (prefers-reduced-motion): then a run's detail shows only the start and the end. */
export const reducedMotion = () =>
  typeof matchMedia === "function" && matchMedia("(prefers-reduced-motion: reduce)").matches;
