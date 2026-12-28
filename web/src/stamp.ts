// The claim stamp and land changing hands (Look > Motion): land the map has not shown yet comes down onto its place,
// from slightly larger and faint to its size, and its glow pulses once; land a claim took from others fades
// from the look the map showed to its own instead, its badges swapping halfway. What the map showed is kept per device (the newest claim), so
// claims from the server, Garmin or Polar and other devices stamp in too; the first map after joining stamps nothing.
// The timing is the app's (core FreshLand.kt, app ui/map/Stamps.kt).
import type { ExpressionSpecification, FilterSpecification } from "maplibre-gl";
import { badgeImageId, stripeImageId, type Bounds, type Collection, type ImageMakers } from "./map/features";
import { landName, stripes } from "./map/images";
import type { Owners } from "./owners";
import { agedPastel, agedWhite, GLOW_WIDTH } from "./palette";
import type { FreshDto, LonLat, PolygonCoords } from "./types";

/** At most this many claims stamp in at once, the newest; the others just show. As many as the server sends. */
export const MAX_STAMPS = 50;
/** Between the stamps of one batch, newest last. */
export const STAMP_STAGGER_MS = 150;
/** The land comes down for this long, then its border pulses for [STAMP_SETTLE_MS]. */
export const STAMP_DROP_MS = 260;
export const STAMP_SETTLE_MS = 160;
export const STAMP_MS = STAMP_DROP_MS + STAMP_SETTLE_MS;
/** Land changing hands fades from its old look to its new one for this long, its badges swapping halfway. */
export const CHANGE_MS = 400;
/** How much larger the land starts. */
export const STAMP_SCALE = 1.18;
/** The land's own fill opacity (board style) and the width of its glow, which its border ends as. */
const LAND_FILL = 0.88;
const CASING_WIDTH = GLOW_WIDTH;
const PULSE_WIDTH = 6;

/** A badge of the old owners of land changing hands: image [icon] at [at], in land of [area] m². */
export interface OldBadge {
  at: LonLat;
  area: number;
  icon: string;
}

/** The look land changing hands comes from, as the map last showed it, with its old owners' [badges] inside it. */
export interface FromLook {
  pastel: string;
  base: string;
  pattern?: string;
  badges: OldBadge[];
}

/**
 * One claim's land to stamp in, in its holders' look; [pattern] the stripes of co-owners. With [from] it changes hands
 * from that look instead. [slot] is its claim's place in the batch (see [inView]): all land of a claim moves at once.
 */
export interface StampLand {
  seq: number;
  polygons: PolygonCoords[];
  bounds: Bounds;
  pastel: string;
  base: string;
  pattern?: string;
  slot?: number;
  from?: FromLook;
}

/** How one stamp looks [t] ms after it started: null before it starts and once it is over. */
export interface StampLook {
  scale: number;
  fill: number;
  line: number;
  casing: number;
}

const easeOut = (f: number) => 1 - (1 - f) ** 3;

export function stampFrame(t: number): StampLook | null {
  if (t < 0 || t >= STAMP_MS) return null;
  if (t < STAMP_DROP_MS) {
    const e = easeOut(t / STAMP_DROP_MS);
    return { scale: STAMP_SCALE + (1 - STAMP_SCALE) * e, fill: LAND_FILL * e, line: e, casing: CASING_WIDTH };
  }
  // Down: the overlay gives way to the land under it as the border pulses
  const q = (t - STAMP_DROP_MS) / STAMP_SETTLE_MS;
  return {
    scale: 1,
    fill: LAND_FILL * (1 - q),
    line: 1 - q * q,
    casing: CASING_WIDTH + PULSE_WIDTH * Math.sin(Math.PI * q),
  };
}

/**
 * How land changing hands looks [t] ms after its change started: its old look over the new one at [fill], the old
 * owners' badges instead of the new ones while [oldBadges]. Before it starts (waiting its turn) the old look shows
 * whole; null once it is over.
 */
export interface ChangeLook {
  fill: number;
  oldBadges: boolean;
}

export function changeFrame(t: number): ChangeLook | null {
  if (t >= CHANGE_MS) return null;
  if (t < 0) return { fill: LAND_FILL, oldBadges: true };
  return { fill: LAND_FILL * (1 - easeOut(t / CHANGE_MS)), oldBadges: t < CHANGE_MS / 2 };
}

/** How long a batch of [count] stamps (slots) takes. */
export const stampsMs = (count: number) => (count > 0 ? (count - 1) * STAMP_STAGGER_MS + STAMP_MS : 0);

/** [polygons] scaled by [scale] around the middle of [bounds]. */
export function scaled(polygons: PolygonCoords[], bounds: Bounds, scale: number): PolygonCoords[] {
  if (scale === 1) return polygons;
  const [[w, s], [e, n]] = bounds;
  const cx = (w + e) / 2;
  const cy = (s + n) / 2;
  return polygons.map((rings) =>
    rings.map((ring) => ring.map(([x, y]) => [cx + (x - cx) * scale, cy + (y - cy) * scale])),
  );
}

/**
 * The stamp layer's features [elapsed] ms into a batch of [lands] (oldest first, each slot [STAMP_STAGGER_MS] later),
 * of the land that stamps in.
 */
export function stampFeatures(lands: StampLand[], elapsed: number): Collection {
  const features: Collection["features"] = [];
  lands.forEach((land) => {
    if (land.from) return;
    const look = stampFrame(elapsed - (land.slot ?? 0) * STAMP_STAGGER_MS);
    if (!look) return;
    const props: Record<string, unknown> = {
      pastel: land.pastel,
      base: land.base,
      o: look.fill,
      lo: look.line,
      w: look.casing,
    };
    if (land.pattern) props.pattern = land.pattern;
    features.push({
      type: "Feature",
      geometry: { type: "MultiPolygon", coordinates: scaled(land.polygons, land.bounds, look.scale) },
      properties: props,
    });
  });
  return { type: "FeatureCollection", features };
}

const overlaps = (a: Bounds, b: Bounds) =>
  a[0][0] <= b[1][0] && b[0][0] <= a[1][0] && a[0][1] <= b[1][1] && b[0][1] <= a[1][1];

/**
 * The fade layers' features [elapsed] ms into a batch of [lands]: the old look over the land changing hands, fading
 * out, and the old owners' badges until halfway.
 */
export function fadeFeatures(lands: StampLand[], elapsed: number): Collection {
  const features: Collection["features"] = [];
  for (const land of lands) {
    const from = land.from;
    if (!from) continue;
    const look = changeFrame(elapsed - (land.slot ?? 0) * STAMP_STAGGER_MS);
    if (!look) continue;
    const props: Record<string, unknown> = { pastel: from.pastel, base: from.base, o: look.fill };
    if (from.pattern) props.pattern = from.pattern;
    features.push({
      type: "Feature",
      geometry: { type: "MultiPolygon", coordinates: land.polygons },
      properties: props,
    });
    if (!look.oldBadges) continue;
    for (const b of from.badges) {
      features.push({
        type: "Feature",
        geometry: { type: "Point", coordinates: b.at },
        properties: { icon: b.icon, area: b.area, o: 1 },
      });
    }
  }
  return { type: "FeatureCollection", features };
}

/** The land of [lands] whose old owners' badges still show [elapsed] ms into the batch: the map's own hide there. */
export function oldBadgesShown(lands: StampLand[], elapsed: number): StampLand[] {
  return lands.filter((l) => l.from && changeFrame(elapsed - (l.slot ?? 0) * STAMP_STAGGER_MS)?.oldBadges);
}

/**
 * The badges layer's filter while the old owners' badges of [hidden] show: [original] and none within that land (the
 * new owners' badges there swap in halfway).
 */
export function badgesFilter(original: FilterSpecification | undefined, hidden: StampLand[]): FilterSpecification {
  const base = original ?? true;
  if (!hidden.length) return base;
  const within = [
    "within",
    { type: "MultiPolygon", coordinates: hidden.flatMap((l) => l.polygons) },
  ] as unknown as ExpressionSpecification;
  return ["all", base, ["!", within]] as FilterSpecification;
}

/**
 * What of [lands] (oldest first) moves in [view]: the land in it of its newest [MAX_STAMPS] claims, each with its
 * claim's slot.
 */
export function inView(lands: StampLand[], view: Bounds): StampLand[] {
  const shown = lands.filter((l) => overlaps(l.bounds, view));
  const seqs = [...new Set(shown.map((l) => l.seq))].slice(-MAX_STAMPS);
  const slots = new Map(seqs.map((seq, i) => [seq, i]));
  return shown.filter((l) => slots.has(l.seq)).map((l) => ({ ...l, slot: slots.get(l.seq)! }));
}

/** How many slots [lands] take. */
export const slotCount = (lands: StampLand[]) => lands.reduce((n, l) => Math.max(n, (l.slot ?? 0) + 1), 0);

/**
 * The land of [fresh] up to claim [upTo] (what the map shows), in its holders' look (land taken from others with the
 * look of its old owners), and the stripes and badges it needs.
 */
export function stampLandsOf(
  fresh: FreshDto,
  upTo: number,
  owners: Pick<Owners, "group">,
): { lands: StampLand[]; images: ImageMakers } {
  const images: ImageMakers = new Map();
  const lands: StampLand[] = [];
  for (const l of fresh.lands ?? []) {
    if (l.seq > upTo || l.bounds.length < 4 || !l.polygons.length) continue;
    const g = owners.group(l.owners);
    const first = g.members[0]!;
    const land: StampLand = {
      seq: l.seq,
      polygons: l.polygons,
      bounds: [
        [l.bounds[0]!, l.bounds[1]!],
        [l.bounds[2]!, l.bounds[3]!],
      ],
      pastel: agedPastel(first.color, l.agingPercent),
      base: first.color.base,
    };
    if (g.members.length > 1) {
      const id = stripeImageId(g, l.agingPercent);
      if (!images.has(id)) images.set(id, () => stripes(g, agedWhite(l.agingPercent)));
      land.pattern = id;
    }
    if (l.from?.length) {
      const fg = owners.group(l.from);
      const was = fg.members[0]!;
      const icon = badgeImageId(fg);
      const from: FromLook = {
        pastel: agedPastel(was.color, l.fromAgingPercent),
        base: was.color.base,
        badges: (l.fromBadges ?? [])
          .filter((b) => b.length >= 2)
          .map((b) => ({ at: [b[0]!, b[1]!] as LonLat, area: b[2] ?? 0, icon })),
      };
      if (from.badges.length && !images.has(icon)) images.set(icon, () => landName(fg));
      if (fg.members.length > 1) {
        const id = stripeImageId(fg, l.fromAgingPercent);
        if (!images.has(id)) images.set(id, () => stripes(fg, agedWhite(l.fromAgingPercent)));
        from.pattern = id;
      }
      land.from = from;
    }
    lands.push(land);
  }
  return { lands, images };
}
