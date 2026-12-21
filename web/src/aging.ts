// Aging (Look > Motion): land that reached its next aging step (rule 30) since this device's map last showed it fades
// to its lighter fill, and the border between it and fresher land of the same owners draws in. What the map showed is
// kept per device (motion.ts), so the first map after joining only sets it. The old look goes into the board style's
// `aged` source: its fill under the land's borders, and a line in the old look over the new border that gives way from
// its start to its end. The timing is the app's (app ui/map/AgingFade.kt), the land the server's (core AgedLand.kt).
import { stripeImageId, type Bounds, type Collection, type ImageMakers } from "./map/features";
import { stripes } from "./map/images";
import type { Owners } from "./owners";
import { agedPastel, agedWhite } from "./palette";
import type { AgedDto, LonLat, PolygonCoords } from "./types";

/** How long the land fades and its border draws in. */
export const AGING_MS = 400;
/** The land's own fill opacity (board style). */
const LAND_FILL = 0.88;
/** The line in the old look over the new border: wider than the border's white line (6) and colored edge. */
const COVER_WIDTH = 8;

/** Land fading to its lighter fill, in its old look; [edge] its new border, covered in [cover] until it draws in. */
export interface AgingLand {
  polygons: PolygonCoords[];
  edge: LonLat[][];
  bounds: Bounds;
  pastel: string;
  pattern?: string;
  cover: string;
}

/** How the fade looks: [old] how much of the old look still shows (1 to 0), [drawn] how much border drew in (0 to 1). */
export interface AgingLook {
  old: number;
  drawn: number;
}

const easeOut = (f: number) => 1 - (1 - f) ** 3;

/** How the fade looks [t] ms after it started: null before it starts and once it is over. */
export function agingFrame(t: number): AgingLook | null {
  if (t < 0 || t >= AGING_MS) return null;
  const e = easeOut(t / AGING_MS);
  return { old: 1 - e, drawn: e };
}

/** [line] without its first [drawn] share of its length (in degrees, as the app measures it); null when none is left. */
export function trimLine(line: LonLat[], drawn: number): LonLat[] | null {
  if (line.length < 2 || drawn >= 1) return null;
  if (drawn <= 0) return line;
  const lengths = line.slice(1).map((p, i) => Math.hypot(p[0] - line[i]![0], p[1] - line[i]![1]));
  const total = lengths.reduce((a, b) => a + b, 0);
  if (total <= 0) return null;
  let left = total * drawn;
  for (let i = 0; i < lengths.length; i++) {
    const length = lengths[i]!;
    if (left < length) {
      const [a, b] = [line[i]!, line[i + 1]!];
      const f = left / length;
      return [[a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f], ...line.slice(i + 1)];
    }
    left -= length;
  }
  return null;
}

/** The land of [aged] in its old look of [owners] (the map's own: lighter stripes for co-owners), and the stripes it needs. */
export function agingLandsOf(
  aged: AgedDto,
  owners: Pick<Owners, "group">,
): { lands: AgingLand[]; images: ImageMakers } {
  const images: ImageMakers = new Map();
  const lands: AgingLand[] = [];
  for (const l of aged.lands ?? []) {
    if (l.bounds.length < 4 || !l.polygons.length) continue;
    const g = owners.group(l.owners);
    const pastel = agedPastel(g.members[0]!.color, l.fromPercent);
    const land: AgingLand = {
      polygons: l.polygons,
      edge: l.edge ?? [],
      bounds: [
        [l.bounds[0]!, l.bounds[1]!],
        [l.bounds[2]!, l.bounds[3]!],
      ],
      pastel,
      cover: pastel,
    };
    if (g.members.length > 1) {
      const id = stripeImageId(g, l.fromPercent);
      if (!images.has(id)) images.set(id, () => stripes(g, agedWhite(l.fromPercent)));
      land.pattern = id;
    }
    lands.push(land);
  }
  return { lands, images };
}

const overlaps = (a: Bounds, b: Bounds) =>
  a[0][0] <= b[1][0] && b[0][0] <= a[1][0] && a[0][1] <= b[1][1] && b[0][1] <= a[1][1];

/** What of [lands] fades in [view]: all of it there, at once. */
export const agingInView = (lands: AgingLand[], view: Bounds): AgingLand[] =>
  lands.filter((l) => overlaps(l.bounds, view));

/**
 * The `aged` source's features [elapsed] ms into the fade of [lands] (all at once): their old look, fading out, and
 * the cover over each new border, giving way from its start. Null once it is over.
 */
export function agingFeatures(lands: AgingLand[], elapsed: number): Collection | null {
  const look = agingFrame(elapsed);
  if (!look) return null;
  const features: Collection["features"] = [];
  for (const land of lands) {
    const props: Record<string, unknown> = { pastel: land.pastel, o: LAND_FILL * look.old };
    if (land.pattern) props.pattern = land.pattern;
    features.push({
      type: "Feature",
      geometry: { type: "MultiPolygon", coordinates: land.polygons },
      properties: props,
    });
    for (const line of land.edge) {
      const rest = trimLine(line, look.drawn);
      if (!rest) continue;
      features.push({
        type: "Feature",
        geometry: { type: "LineString", coordinates: rest },
        properties: { cover: land.cover, w: COVER_WIDTH, lo: LAND_FILL },
      });
    }
  }
  return { type: "FeatureCollection", features };
}
