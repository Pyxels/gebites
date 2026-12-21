// What moves when the map draws a new view (Look > Motion): the land it has not shown yet stamps in or changes hands
// (stamp.ts), land that reached its next aging step fades (aging.ts). A new view's land waits until the server said what
// moves in it (at most [MOTION_WAIT_MS]), then the old look and the new land are drawn in the same task: the new look
// never shows before the old one fades into it. What the map showed is kept per device: the newest claim and the time
// the land's aging was shown as of (the view's own, so it matches what the map draws). The first map after joining
// only sets them.
import { useEffect, useMemo, useRef, useState } from "preact/hooks";
import { api } from "./api";
import type { ImageMakers } from "./map/features";
import type { Owners } from "./owners";
import { stampLandsOf, type StampLand } from "./stamp";
import { loadAgingSeen, loadStampSeen, saveAgingSeen, saveStampSeen } from "./storage";
import { takenStep } from "./taken";
import type { AgedDto, FreshDto, MapViewDto } from "./types";

/** How long a new view's land waits at most for what moves in it; then it just shows. */
export const MOTION_WAIT_MS = 1500;

/** [answer], or null when it fails or does not come within [ms]. */
export function withinWait<T>(answer: Promise<T>, ms = MOTION_WAIT_MS): Promise<T | null> {
  return new Promise((resolve) => {
    const timer = setTimeout(() => resolve(null), ms);
    answer.then(
      (value) => {
        clearTimeout(timer);
        resolve(value);
      },
      () => {
        clearTimeout(timer);
        resolve(null);
      },
    );
  });
}

/** What the map showed: the newest claim ([stamp]) and the time its land's aging was as of ([aging]); null: none yet. */
export interface MotionMarks {
  stamp: number | null;
  aging: number | null;
}

/** What a view asks the server for: the land of the claims after [fresh], the land aged after [aged]; then [marks]. */
export interface MotionAsk {
  fresh: number | null;
  aged: number | null;
  marks: { stamp: number; aging: number };
}

/**
 * What a view of claims up to [lastSeq], its land aged as of [atMs], asks for with the [marks]: no mark (a join) or a
 * log that went back only sets it; claims after the stamp mark stamp in, land aged after the aging mark fades. The
 * marks then move to the view's. A view older than the one shown last (a hidden tab's, after another tab showed a
 * newer one) never moves the stamp mark back: only a view at least as new as the aging mark tells a log that went back.
 */
export function motionAsk(marks: MotionMarks, lastSeq: number, atMs: number): MotionAsk {
  const fresh = takenStep(marks.stamp, lastSeq) === "check" ? marks.stamp : null;
  const aged = marks.aging !== null && atMs > marks.aging ? marks.aging : null;
  const stale = marks.stamp !== null && lastSeq < marks.stamp && marks.aging !== null && atMs < marks.aging;
  return {
    fresh,
    aged,
    marks: {
      stamp: stale ? (marks.stamp ?? lastSeq) : lastSeq,
      aging: marks.aging === null ? atMs : Math.max(marks.aging, atMs),
    },
  };
}

/** A map area as `/view/aged` takes it: west, south, east, north in degrees. */
export type BoundingBox = [number, number, number, number];

/** [box] grown by [share] of its size on each side, for a camera that moves a little before the motion plays. */
export function padBox(box: BoundingBox, share = 0.25): BoundingBox {
  const [w, s, e, n] = box;
  const dx = (e - w) * share;
  const dy = (n - s) * share;
  return [Math.max(-180, w - dx), Math.max(-90, s - dy), Math.min(180, e + dx), Math.min(90, n + dy)];
}

/**
 * [box] as the server takes it: longitudes wrapped into -180..180 (the map shows copies of the world beside it), null
 * when it spans the antimeridian or more than the world (then the server answers for all of it).
 */
export function worldBox(box: BoundingBox): BoundingBox | null {
  const [w, s, e, n] = box;
  if (e - w >= 360) return null;
  const shift = Math.floor((w + 180) / 360) * 360;
  const west = w - shift;
  const east = e - shift;
  return east > 180 ? null : [west, s, east, n];
}

/** Where motion plays: the map. */
export interface MotionBoard {
  stamp(lands: StampLand[], images: ImageMakers): void;
  stopStamp(): void;
  ageFade(aged: AgedDto, owners: Pick<Owners, "group">): void;
  stopAgeFade(): void;
}

/** What [MapMotion] needs from outside: the server, the marks kept on this device, the clock and the page. */
export interface MotionDeps {
  fresh(since: number): Promise<FreshDto>;
  /** Only the land within [bbox] (the camera's) when given. */
  aged(since: number, at?: number, bbox?: BoundingBox): Promise<AgedDto>;
  loadMarks(): MotionMarks;
  saveMarks(marks: { stamp: number; aging: number }): void;
  now(): number;
  /** Whether the page shows, and when it shows again: a hidden tab draws no frames. */
  shown(): boolean;
  untilShown(): Promise<void>;
  /** Whether the map is on (on screen with nothing over it): a motion held while it went off waits until [catchUp]. */
  active(): boolean;
  /** The map's camera, what motion plays in; null when it has none yet (it frames the land first). */
  bounds(): BoundingBox | null;
  waitMs?: number;
}

/**
 * A view's motion asked for: [held] gives what plays it, once; [played] once it did; [replaced] once another view
 * was drawn after it (under a card, where nothing is held): it never plays then.
 */
interface Held {
  view: MapViewDto;
  held: Promise<() => void>;
  played: boolean;
  replaced: boolean;
}

/**
 * The motion of the map's views: [hold] a view before drawing it while the map is on (on screen with nothing over
 * it), [drawn] once it is drawn. Views drawn while it is off move once it is on again ([catchUp]).
 */
export class MapMotion {
  private pending: Held | null = null;
  private shown: MapViewDto | null = null;

  constructor(
    private readonly deps: MotionDeps,
    private readonly board: () => MotionBoard | null,
    private readonly owners: () => Pick<Owners, "group">,
  ) {}

  /**
   * Before drawing [view]: null when nothing of it moves (draw it now), else a promise of what plays its motion;
   * call that right before drawing it, in the same task. In a hidden page it waits until the page shows.
   */
  hold(view: MapViewDto): Promise<() => void> | null {
    const p = this.pending;
    if (p?.view === view) return p.played ? null : p.held;
    return this.ask(view);
  }

  /** [view] is drawn now. */
  drawn(view: MapViewDto) {
    this.shown = view;
    const p = this.pending;
    if (p && p.view !== view) p.replaced = true;
  }

  /**
   * The map came on with a view drawn while it was off (under a card): what moved in it since moves now. Nothing
   * while a view waits for its motion, and nothing again for a view whose motion played.
   */
  catchUp() {
    const view = this.shown;
    if (!view) return;
    const p = this.pending;
    if (p && !p.played) {
      // Drawn without its motion (off meanwhile): it plays now
      if (p.view === view) {
        void p.held.then((play) => play());
        return;
      }
      // Still waiting for its answer: it plays itself
      if (!p.replaced) return;
      // A newer view replaced it while off: the marks did not move, so asking for the shown one moves both
      this.pending = null;
    }
    void this.ask(view)?.then((play) => play());
  }

  /** The map is off: a running motion ends. */
  stop() {
    const b = this.board();
    b?.stopStamp();
    b?.stopAgeFade();
  }

  private ask(view: MapViewDto): Promise<() => void> | null {
    const shown = this.deps.shown();
    if (shown) {
      const ask = this.askOf(view);
      if (ask.fresh === null && ask.aged === null) {
        // Only the marks move (a join, nothing new)
        this.deps.saveMarks(ask.marks);
        return null;
      }
    }
    const held: Held = { view, held: Promise.resolve(() => {}), played: false, replaced: false };
    // A view superseded while the page was hidden asks for nothing: the newer one does
    held.held = shown
      ? this.fetch(held)
      : this.deps.untilShown().then(() => (this.pending === held ? this.fetch(held) : () => {}));
    this.pending = held;
    return held.held;
  }

  private askOf(view: MapViewDto): MotionAsk {
    return motionAsk(this.deps.loadMarks(), view.lastSeq, view.atMs || this.deps.now());
  }

  private fetch(held: Held): Promise<() => void> {
    const { view } = held;
    const ask = this.askOf(view);
    const wait = this.deps.waitMs ?? MOTION_WAIT_MS;
    const fresh = ask.fresh === null ? null : withinWait(this.deps.fresh(ask.fresh), wait);
    const camera = this.deps.bounds();
    const box = camera ? worldBox(camera) : null;
    const aged =
      ask.aged === null
        ? null
        : withinWait(this.deps.aged(ask.aged, view.atMs || undefined, box ? padBox(box) : undefined), wait);
    return Promise.all([fresh, aged]).then(([f, a]) => () => {
      // Off meanwhile (a card or a detail opened): it plays once the map is on again ([catchUp]), the marks stay
      if (held.played || !this.deps.active()) return;
      held.played = true;
      // The land shows now, moving or not (out of view, not answered in time): it counts as shown
      this.deps.saveMarks(ask.marks);
      const b = this.board();
      if (!b) return;
      if (f) {
        const { lands, images } = stampLandsOf(f, view.lastSeq, this.owners());
        if (lands.length) b.stamp(lands, images);
      }
      if (a?.lands?.length) b.ageFade(a, this.owners());
    });
  }
}

const pageShown = () => document.visibilityState === "visible";

/** Resolves once the page shows. */
function untilShown(): Promise<void> {
  return new Promise((resolve) => {
    const changed = () => {
      if (!pageShown()) return;
      document.removeEventListener("visibilitychange", changed);
      resolve();
    };
    document.addEventListener("visibilitychange", changed);
  });
}

/** Whether the page shows. */
function usePageShown(): boolean {
  const [shown, setShown] = useState(pageShown);
  useEffect(() => {
    const changed = () => setShown(pageShown());
    document.addEventListener("visibilitychange", changed);
    return () => document.removeEventListener("visibilitychange", changed);
  }, []);
  return shown;
}

/**
 * The map screen's [MapMotion] for [meId] on [board], on while [active] (the map on screen with nothing over it):
 * [hold] is null while it is not (draw at once). When it comes on again in a page that shows, what moved in the view
 * drawn meanwhile moves; a running motion ends when it goes off or the page hides.
 */
export function useMapMotion(
  meId: string,
  active: boolean,
  owners: Owners,
  board: () => (MotionBoard & { viewBox(): BoundingBox | null }) | null,
): { hold: (view: MapViewDto) => Promise<() => void> | null; drawn: (view: MapViewDto) => void } {
  const latest = useRef({ owners, board, active });
  latest.current = { owners, board, active };
  const shown = usePageShown();
  const motion = useMemo(
    () =>
      new MapMotion(
        {
          fresh: (since) => api.fresh(since),
          aged: (since, at, bbox) => api.aged(since, at, bbox),
          loadMarks: () => ({ stamp: loadStampSeen(meId), aging: loadAgingSeen(meId) }),
          saveMarks: (marks) => {
            saveStampSeen(meId, marks.stamp);
            saveAgingSeen(meId, marks.aging);
          },
          now: () => Date.now(),
          shown: pageShown,
          untilShown,
          active: () => latest.current.active,
          bounds: () => latest.current.board()?.viewBox() ?? null,
        },
        () => latest.current.board(),
        () => latest.current.owners,
      ),
    [meId],
  );

  // Coming on under a card's close; not for the page showing again alone (its view's motion played or waits)
  useEffect(() => {
    if (active && pageShown()) motion.catchUp();
  }, [active, motion]);
  useEffect(() => {
    if (!active || !shown) motion.stop();
  }, [active, shown, motion]);

  return {
    hold: (view) => (latest.current.active ? motion.hold(view) : null),
    drawn: (view) => motion.drawn(view),
  };
}
