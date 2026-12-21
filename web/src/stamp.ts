// The claim stamp (Look > Motion): land the map has not shown yet comes down onto its place, from slightly larger and
// faint to its size, and its white border pulses once. What the map showed is kept per device (the newest claim), so
// claims from the server, Garmin or Polar and other devices stamp in too; the first map after joining stamps nothing.
// The timing is the app's (core FreshLand.kt, app ui/map/Stamps.kt).
import { useEffect, useRef, useState } from "preact/hooks";
import { api } from "./api";
import { stripeImageId, type Bounds, type Collection, type ImageMakers } from "./map/features";
import { stripes } from "./map/images";
import type { Owners } from "./owners";
import { agedPastel, agedWhite } from "./palette";
import { loadStampSeen, saveStampSeen } from "./storage";
import { takenStep } from "./taken";
import type { FreshDto, PolygonCoords } from "./types";

/** At most this many claims stamp in at once, the newest; the others just show. As many as the server sends. */
export const MAX_STAMPS = 50;
/** Between the stamps of one batch, newest last. */
export const STAMP_STAGGER_MS = 150;
/** The land comes down for this long, then its border pulses for [STAMP_SETTLE_MS]. */
export const STAMP_DROP_MS = 260;
export const STAMP_SETTLE_MS = 160;
export const STAMP_MS = STAMP_DROP_MS + STAMP_SETTLE_MS;
/** How much larger the land starts. */
export const STAMP_SCALE = 1.18;
/** The land's own fill opacity and white border (board style). */
const LAND_FILL = 0.88;
const CASING_WIDTH = 6;
const PULSE_WIDTH = 6;

/** One claim's land to stamp in, in its holders' look; [pattern] the stripes of co-owners. */
export interface StampLand {
  seq: number;
  polygons: PolygonCoords[];
  bounds: Bounds;
  pastel: string;
  base: string;
  pattern?: string;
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

/** How long a batch of [count] stamps takes. */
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

/** The stamp layer's features [elapsed] ms into a batch of [lands] (oldest first, each [STAMP_STAGGER_MS] later). */
export function stampFeatures(lands: StampLand[], elapsed: number): Collection {
  const features: Collection["features"] = [];
  lands.forEach((land, i) => {
    const look = stampFrame(elapsed - i * STAMP_STAGGER_MS);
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

/** What of [lands] (oldest first) stamps in [view]: the newest [MAX_STAMPS] in it. */
export function inView(lands: StampLand[], view: Bounds): StampLand[] {
  return lands.filter((l) => overlaps(l.bounds, view)).slice(-MAX_STAMPS);
}

/** The land of [fresh] up to claim [upTo] (what the map shows), in its holders' look, and the stripes it needs. */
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
    lands.push(land);
  }
  return { lands, images };
}

/** Whether the page shows: a hidden tab draws no frames, so what came meanwhile waits to stamp in until it shows. */
function usePageShown(): boolean {
  const [shown, setShown] = useState(() => document.visibilityState === "visible");
  useEffect(() => {
    const changed = () => setShown(document.visibilityState === "visible");
    document.addEventListener("visibilitychange", changed);
    return () => document.removeEventListener("visibilitychange", changed);
  }, []);
  return shown;
}

/**
 * Stamps in the land the map has not shown yet: while [active] (the map on screen with nothing over it) and the page
 * shows, once the map's [lastSeq] passed this device's mark, the land of the claims since is asked for and handed to
 * [play]; the mark then moves to [lastSeq], land out of view counting as shown. The first map after joining (no mark),
 * or a log that went back, only sets the mark. Once the map no longer shows, a running stamp ends ([stop]).
 */
export function useStamps(
  meId: string,
  lastSeq: number | null,
  active: boolean,
  owners: Owners,
  play: (lands: StampLand[], images: ImageMakers) => void,
  stop: () => void,
) {
  const latest = useRef({ owners, play, stop });
  latest.current = { owners, play, stop };
  const shown = usePageShown();
  const on = active && shown;

  useEffect(() => {
    if (!on) latest.current.stop();
  }, [on]);

  useEffect(() => {
    if (lastSeq === null || !on) return;
    const seen = loadStampSeen(meId);
    const step = takenStep(seen, lastSeq);
    if (step === "start") saveStampSeen(meId, lastSeq);
    if (step !== "check" || seen === null) return;
    let gone = false;
    api.fresh(seen).then(
      (fresh) => {
        if (gone) return;
        saveStampSeen(meId, lastSeq);
        const { lands, images } = stampLandsOf(fresh, lastSeq, latest.current.owners);
        if (lands.length) latest.current.play(lands, images);
      },
      // The mark stays: the next map view asks again
      () => {},
    );
    return () => {
      gone = true;
    };
  }, [meId, lastSeq, on]);
}
