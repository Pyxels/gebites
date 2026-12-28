// The board map: MapLibre with the app's own style (board-style.json, taken from app/ at build time), its land,
// badges, landmarks and tracks fed from the server's map view. Taps and long presses go to the screen.
import {
  Map as MlMap,
  type DataDrivenPropertyValueSpecification,
  type GeoJSONSource,
  type LngLatLike,
  type MapGeoJSONFeature,
  type StyleSpecification,
  setWorkerUrl,
} from "maplibre-gl";
import "maplibre-gl/dist/maplibre-gl.css";
// MapLibre finds its worker next to its own module, which a bundle does not keep: hand it the emitted file
import workerUrl from "maplibre-gl/dist/maplibre-gl-worker.mjs?url";
import { loadCamera, saveCamera } from "../storage";
import type { LonLat } from "../types";
import {
  EMPTY,
  lineFeatures,
  NO_OVERLAY,
  polygonFeatures,
  type Bounds,
  type Collection,
  type ImageMakers,
  type Overlay,
  type Render,
} from "./features";
import type { AgedDto, PlaybackLoopDto, PolygonCoords, RunTrackDto } from "../types";
import type { Owners } from "../owners";
import { GLOW_OPACITY, type PlayerColor } from "../palette";
import { withDueEdge, withLook } from "./look";
import {
  grownLand,
  loopsDown,
  loopStartMs,
  PLAYBACK_MS,
  playbackFeatures,
  playbackMs,
  playbackPath,
  playbackStampFeatures,
  runnerLandsOf,
  reducedMotion,
} from "../playback";
import {
  badgesFilter,
  fadeFeatures,
  inView,
  oldBadgesShown,
  slotCount,
  stampFeatures,
  stampsMs,
  type StampLand,
} from "../stamp";
import { agingFeatures, agingInView, agingLandsOf } from "../aging";

const MAX_ZOOM = 19;
/** Picking a landmark spot zooms in at least this far, so 300 m show clearly. */
export const PICK_ZOOM = 15;
/** All land is framed at most this far out. */
const LAND_MIN_ZOOM = 11;
const SINGLE_SPOT_ZOOM = 16;
const GERMANY: LonLat = [10.45, 51.16];
const COUNTRY_ZOOM = 5;
const LONG_PRESS_MS = 500;
const LONG_PRESS_SLOP_PX = 10;
const TAP_SLOP_PX = 12;

/** The territory's fill opacity, and what it is dimmed to (app's BoardMap). */
const LAND_OPACITY = 0.88;
const LAND_DIMMED_OPACITY = 0.3;
const BADGE_DIMMED_OPACITY = 0.45;

/** The claim reached in history shows outlined this long, then fades out (1.5 s in all). */
const REACHED_HOLD_MS = 1_000;
const REACHED_FADE_MS = 500;

export type Tap =
  | { kind: "landmark"; id: string }
  /** A badge: [key] its owner set, [at] where the badge is. */
  | { kind: "badge"; key: string; at: LonLat }
  | { kind: "land"; key: string; lngLat: LonLat }
  | { kind: "nothing" };

export interface BoardHandlers {
  onTap: (tap: Tap) => void;
  /** A long press, or a right click with the mouse. */
  onLongPress: (at: LonLat) => void;
}

/**
 * A run to play back on the map (Look > Motion): its [track] as uploaded, what each loop stamps in as the dot closes it
 * (see PlaybackLoopDto), and the runner's [color] for the dot and the start marker.
 */
export interface RunPlay {
  track: RunTrackDto;
  loops: PlaybackLoopDto[];
  color: PlayerColor;
}

/** Room the cards leave for framed land: top (strip) and bottom (buttons). */
export interface Insets {
  top: number;
  bottom: number;
}

setWorkerUrl(workerUrl);

async function loadStyle(): Promise<StyleSpecification> {
  const res = await fetch("/board-style.json");
  if (!res.ok) throw new Error(`Map style: ${res.status}`);
  const style = (await res.json()) as StyleSpecification;
  // The app reads its glyphs from its assets; here they are served next to the style
  if (typeof style.glyphs === "string") {
    style.glyphs = style.glyphs.replace("asset://", `${location.origin}/`);
  }
  return withDueEdge(withLook(style));
}

/** [loadStyle] until it works: every few seconds, at most every 30 s, so a failed first load does not blank the map. */
async function loadStyleRetrying(): Promise<StyleSpecification> {
  for (let wait = 2_000; ; wait = Math.min(wait * 2, 30_000)) {
    try {
      return await loadStyle();
    } catch {
      await new Promise((r) => setTimeout(r, wait));
    }
  }
}

export class BoardMap {
  readonly map: MlMap;
  private readonly ready: Promise<void>;
  private images: ImageMakers = new Map();
  private pickImages: ImageMakers = new Map();
  private landmarks: Collection = EMPTY;
  private pickFeatures: Collection["features"] = [];
  private suppressClick = false;
  private hadCamera: boolean;
  private overlay: Overlay = NO_OVERLAY;
  private reachedTimer: ReturnType<typeof setTimeout> | null = null;
  private reachedFrame = 0;
  private stampImages: ImageMakers = new Map();
  /** Whether the `fade` source shows land changing hands from [stamp]. */
  private changing = false;
  /** The animation frame asked for per source of [runFrames], and what ends it. */
  private frames = new Map<string, { frame: number; end?: () => void }>();

  constructor(
    container: HTMLElement,
    private readonly handlers: BoardHandlers,
  ) {
    const saved = loadCamera();
    this.hadCamera = saved !== null;
    this.map = new MlMap({
      container,
      style: { version: 8, sources: {}, layers: [] },
      center: saved ? [saved.lon, saved.lat] : GERMANY,
      zoom: saved ? saved.zoom : COUNTRY_ZOOM,
      maxZoom: MAX_ZOOM,
      attributionControl: false,
      dragRotate: false,
      pitchWithRotate: false,
      touchPitch: false,
      fadeDuration: 0,
    });
    this.map.touchZoomRotate.disableRotation();
    this.map.keyboard.disableRotation();
    this.map.setMissingStyleImageResolver((id) => this.addMissingImage(id));
    this.map.on("moveend", (e) => {
      // A move by hand counts as a camera of the player's own, the first framing then is skipped
      if (e.originalEvent) this.hadCamera = true;
      if (!this.hadCamera) return;
      const c = this.map.getCenter();
      saveCamera({ lon: c.lng, lat: c.lat, zoom: this.map.getZoom() });
    });
    this.map.on("click", (e) => {
      if (this.suppressClick) {
        this.suppressClick = false;
        return;
      }
      this.handlers.onTap(this.tapAt(e.point));
    });
    this.watchLongPress(container);
    this.ready = loadStyleRetrying().then(
      (style) =>
        new Promise<void>((resolve) => {
          // Not diffed against the empty style of the start: a whole load, so "style.load" fires
          this.map.setStyle(style, { diff: false });
          this.map.once("style.load", () => resolve());
        }),
    );
  }

  /** Whether the map has a camera of its own already (a saved one or a framing): then it stays where it is. */
  get hasCamera(): boolean {
    return this.hadCamera;
  }

  /**
   * The area the map shows, as [stamp] and [ageFade] tell what is in view: west, south, east, north. Null before it
   * has a camera of its own (the first framing moves it).
   */
  viewBox(): [number, number, number, number] | null {
    if (!this.hadCamera) return null;
    const b = this.map.getBounds();
    return [b.getWest(), b.getSouth(), b.getEast(), b.getNorth()];
  }

  private addMissingImage(id: string) {
    const make = this.images.get(id) ?? this.pickImages.get(id) ?? this.stampImages.get(id);
    if (!make || this.map.hasImage(id)) return;
    const img = make();
    this.map.addImage(id, img.data, { pixelRatio: img.pixelRatio });
  }

  private setData(source: string, data: Collection) {
    (this.map.getSource(source) as GeoJSONSource | undefined)?.setData(data);
  }

  /** Draws [render]; my uploaded tracks in [myColor]. */
  async show(render: Render, myColor: string) {
    await this.ready;
    this.images = render.images;
    this.landmarks = render.landmarks;
    this.map.setPaintProperty("runs-line", "line-color", myColor);
    this.setData("territory", render.territory);
    this.setData("badges", render.badges);
    this.setData("runs", render.runs);
    this.updateLandmarks();
  }

  /** Slides the map up so [at] lies at least [bottom] pixels above its lower edge; nothing when it does. */
  reveal(at: LonLat, bottom: number) {
    const hidden = this.map.project(at).y - (this.map.getContainer().clientHeight - bottom);
    if (hidden > 0) this.map.panBy([0, hidden]);
  }

  /** My land about to age gets a dashed amber edge; [] takes it away. */
  async setDue(polygons: PolygonCoords[]) {
    await this.ready;
    this.setData("due", polygonFeatures(polygons, {}));
  }

  /**
   * What shows over the land for a story: land kept bright (the rest dimmed), a run's land in pastel, an outline, a
   * run's track with its line back dashed, my own tracks hidden. [NO_OVERLAY] is the plain map.
   */
  async setOverlay(overlay: Overlay) {
    this.overlay = overlay;
    await this.ready;
    if (this.overlay !== overlay) return;
    const m = this.map;
    // Each set once: land in several aging steps has several entries, and the style takes no key twice
    const bright = overlay.bright && [...new Set(overlay.bright)];
    const opacity = (on: number, off: number): DataDrivenPropertyValueSpecification<number> => {
      if (bright === null) return on;
      if (bright.length === 0) return off;
      return [
        "match",
        ["coalesce", ["get", "key"], ""],
        bright,
        on,
        off,
      ] as DataDrivenPropertyValueSpecification<number>;
    };
    for (const id of ["territory-fill", "territory-stripes"]) {
      m.setPaintProperty(id, "fill-opacity", opacity(LAND_OPACITY, LAND_DIMMED_OPACITY));
    }
    m.setPaintProperty("territory-edge", "line-opacity", opacity(1, LAND_DIMMED_OPACITY));
    m.setPaintProperty("territory-line", "line-opacity", opacity(GLOW_OPACITY, GLOW_OPACITY * LAND_DIMMED_OPACITY));
    for (const id of ["badges", "landmarks"]) {
      m.setPaintProperty(id, "icon-opacity", opacity(1, BADGE_DIMMED_OPACITY));
    }
    m.setLayoutProperty("runs-line", "visibility", overlay.hideMyRuns ? "none" : "visible");
    const focus = overlay.focus;
    this.setData(
      "focus",
      focus ? polygonFeatures(focus.polygons, { pastel: focus.color.pastel, base: focus.color.base }) : EMPTY,
    );
    const sel = overlay.selected;
    this.setData("selected", sel ? polygonFeatures(sel.polygons, { base: sel.color.base }) : EMPTY);
    const track = overlay.track;
    if (track) {
      for (const id of ["player-track-line", "player-close-line"]) m.setPaintProperty(id, "line-color", track.color);
    }
    this.setData("player-track", lineFeatures(track?.segments ?? []));
    this.setData("player-close-line", lineFeatures(track?.closeLine ? [track.closeLine] : []));
  }

  /**
   * [polygons] outlined in [color] for a moment ([holdMs], then faded out): the claim reached in history, or the land
   * that ages next; a newer one starts over.
   */
  async flashReached(polygons: PolygonCoords[], color: string, holdMs: number = REACHED_HOLD_MS) {
    return this.flashLands([{ polygons, color }], holdMs);
  }

  /** [flashReached] for the land of several players, each in its colour. */
  async flashLands(lands: { polygons: PolygonCoords[]; color: string }[], holdMs: number) {
    await this.ready;
    if (this.reachedTimer) clearTimeout(this.reachedTimer);
    cancelAnimationFrame(this.reachedFrame);
    const layers = ["reached-casing", "reached-line"];
    for (const id of layers) this.map.setPaintProperty(id, "line-opacity", 1);
    const features = lands.flatMap((l) => polygonFeatures(l.polygons, { base: l.color }).features);
    this.setData("reached", { type: "FeatureCollection", features });
    this.reachedTimer = setTimeout(() => {
      const start = performance.now();
      const step = () => {
        const f = Math.min(1, (performance.now() - start) / REACHED_FADE_MS);
        for (const id of layers) this.map.setPaintProperty(id, "line-opacity", 1 - f);
        if (f < 1) this.reachedFrame = requestAnimationFrame(step);
        else this.setData("reached", EMPTY);
      };
      this.reachedFrame = requestAnimationFrame(step);
    }, holdMs);
  }

  /**
   * Stamps in [lands] (oldest first, Look > Motion): those in view, of at most the newest few claims, come down onto
   * their place one claim after another; land taken from others fades from its old look into the `fade` source
   * instead, its badges swapping halfway. A new batch cuts a running one short; with reduced motion nothing moves.
   */
  async stamp(lands: StampLand[], images: ImageMakers) {
    await this.ready;
    this.stopFrames("stamp");
    if (this.changing) this.stopFrames("fade");
    if (matchMedia("(prefers-reduced-motion: reduce)").matches) return;
    const b = this.map.getBounds();
    const shown = inView(lands, [
      [b.getWest(), b.getSouth()],
      [b.getEast(), b.getNorth()],
    ]);
    if (!shown.length) return;
    this.stampImages = images;
    const total = stampsMs(slotCount(shown));
    this.runFrames("stamp", (elapsed) => (elapsed >= total ? null : stampFeatures(shown, elapsed)));
    // The first frame at once, in the task that draws the new land (motion.ts)
    this.setData("stamp", stampFeatures(shown, 0));
    if (!shown.some((l) => l.from)) return;
    // The badges within land changing hands hide until halfway, while the old owners' show in the fade source
    const original = this.map.getFilter("badges") ?? undefined;
    let hidden: StampLand[] = [];
    const hide = (now: StampLand[]) => {
      if (now.length === hidden.length && now.every((l, i) => l === hidden[i])) return;
      hidden = now;
      this.map.setFilter("badges", badgesFilter(original, now));
    };
    this.changing = true;
    this.runFrames(
      "fade",
      (elapsed) => {
        if (elapsed >= total) return null;
        hide(oldBadgesShown(shown, elapsed));
        return fadeFeatures(shown, elapsed);
      },
      () => {
        this.changing = false;
        this.map.setFilter("badges", original ?? null);
      },
    );
    // The old look at once, in the task that draws the new land (motion.ts): never the new look first
    this.setData("fade", fadeFeatures(shown, 0));
    hide(oldBadgesShown(shown, 0));
  }

  /** Ends a running [stamp] at once: the land shows as it is. */
  async stopStamp() {
    await this.ready;
    this.stopFrames("stamp");
    if (this.changing) this.stopFrames("fade");
  }

  /**
   * Fades the land of [aged] that reached another aging step to its lighter fill (Look > Motion): what is in view, all
   * at once, its old look in the look of [owners] into the `aged` source, its new border drawing in. A new fade cuts a
   * running one short; with reduced motion nothing moves.
   */
  async ageFade(aged: AgedDto, owners: Pick<Owners, "group">) {
    await this.ready;
    this.stopFrames("aged");
    if (matchMedia("(prefers-reduced-motion: reduce)").matches) return;
    const { lands, images } = agingLandsOf(aged, owners);
    const b = this.map.getBounds();
    const shown = agingInView(lands, [
      [b.getWest(), b.getSouth()],
      [b.getEast(), b.getNorth()],
    ]);
    if (!shown.length) return;
    for (const [id, make] of images) {
      if (this.map.hasImage(id)) continue;
      const img = make();
      this.map.addImage(id, img.data, { pixelRatio: img.pixelRatio });
    }
    this.runFrames("aged", (elapsed) => agingFeatures(shown, elapsed));
    // The old look at once, in the task that draws the new land (motion.ts)
    this.setData("aged", agingFeatures(shown, 0) ?? EMPTY);
  }

  /** Ends a running [ageFade] at once: the land shows as it is. */
  async stopAgeFade() {
    await this.ready;
    this.stopFrames("aged");
  }

  /**
   * Plays a run back (Look > Motion): the dot along its track and the start marker into the `playback` source; each
   * loop's land, in the runner's look (as the detail shows the run's land), stamps in as the dot closes it into the `stamp` source
   * (nothing else stamps in a run's detail), while the run's land in `focus` grows loop by loop. At the end the dot stays
   * as the end marker; with reduced motion only the markers show. A new one cuts a running one short. It starts once
   * the camera rests: a fit (framing the run) eases for a while, and the run plays where it ends.
   */
  async playRun(play: RunPlay) {
    const ticket = ++this.playTicket;
    await this.ready;
    this.stopFrames("playback");
    // A frame on, a fit asked for with this playback has begun to ease: the run plays once the camera rests
    const frame = () => new Promise((go) => requestAnimationFrame(go));
    await frame();
    while (ticket === this.playTicket && this.map.isMoving()) {
      await this.map.once("moveend");
      await frame();
    }
    if (ticket !== this.playTicket) return;
    const path = playbackPath(play.track);
    const base = play.color.base;
    if (reducedMotion()) {
      this.setData("playback", playbackFeatures(path, PLAYBACK_MS, base));
      return;
    }
    const loops = play.loops;
    const lands = runnerLandsOf(loops, play.color);
    const starts = loops.map((l) => loopStartMs(path, l.index));
    const total = playbackMs(starts);
    const color = { pastel: play.color.pastel, base: play.color.base };
    let down = -1;
    let finished = false;
    this.runFrames(
      "playback",
      (elapsed) => {
        if (elapsed >= total) {
          finished = true;
          return null;
        }
        if (loops.length) {
          this.setData("stamp", playbackStampFeatures(lands, starts, elapsed));
          const n = loopsDown(starts, elapsed);
          if (n !== down) {
            down = n;
            this.setData("focus", polygonFeatures(grownLand(loops, n), color));
          }
        }
        return playbackFeatures(path, elapsed, base);
      },
      () => {
        if (loops.length) {
          this.setData("stamp", EMPTY);
          // The run's land as the overlay has it (none once the detail closed)
          const focus = this.overlay.focus;
          this.setData(
            "focus",
            focus ? polygonFeatures(focus.polygons, { pastel: focus.color.pastel, base: focus.color.base }) : EMPTY,
          );
        }
        // Played to its end: the dot stays as the end marker
        if (finished) this.setData("playback", playbackFeatures(path, PLAYBACK_MS, base));
      },
    );
  }

  /** The latest [playRun] or [stopPlay]: a playback still waiting for the camera to rest starts only if it is. */
  private playTicket = 0;

  /** Ends a run's playback at once ([playRun]): no dot, no markers. */
  async stopPlay() {
    this.playTicket++;
    await this.ready;
    this.stopFrames("playback");
  }

  /**
   * Fills [source] on every animation frame with what [frame] gives for the ms since it started, until it gives null:
   * then the source empties and [end] runs. [frame] may draw into other sources too, and [end] clear them. A new run
   * on the same source, or [stopFrames], cuts a running one short the same way.
   */
  private runFrames(source: string, frame: (elapsed: number) => Collection | null, end?: () => void) {
    this.stopFrames(source);
    const start = performance.now();
    const step = () => {
      const data = frame(performance.now() - start);
      if (!data) {
        this.endFrames(source);
        return;
      }
      this.setData(source, data);
      this.frames.set(source, { frame: requestAnimationFrame(step), end });
    };
    this.frames.set(source, { frame: requestAnimationFrame(step), end });
  }

  /** Ends the [runFrames] of [source] at once, if any: the source empties. */
  private stopFrames(source: string) {
    const running = this.frames.get(source);
    if (running) cancelAnimationFrame(running.frame);
    this.endFrames(source);
  }

  private endFrames(source: string) {
    const end = this.frames.get(source)?.end;
    this.frames.delete(source);
    this.setData(source, EMPTY);
    end?.();
  }

  /** Ends an outline of [flashReached] at once. */
  async clearReached() {
    await this.ready;
    if (this.reachedTimer) clearTimeout(this.reachedTimer);
    cancelAnimationFrame(this.reachedFrame);
    this.setData("reached", EMPTY);
  }

  /**
   * Picking a landmark spot: [pending] proposals as hollow markers under the approved ones and the 300 m [circles]
   * around both; null ends it.
   */
  async setPicking(pick: { pending: Collection["features"]; images: ImageMakers; circles: Collection } | null) {
    await this.ready;
    this.pickFeatures = pick?.pending ?? [];
    this.pickImages = pick?.images ?? new Map();
    this.setData("pick-circles", pick?.circles ?? EMPTY);
    this.updateLandmarks();
  }

  private updateLandmarks() {
    this.setData("landmarks", {
      type: "FeatureCollection",
      features: [...this.pickFeatures, ...this.landmarks.features],
    });
  }

  /** Frames [bounds] with room for the cards ([insets]), at most city-wide out, once the map is ready. */
  async frame(bounds: Bounds | null, insets: Insets) {
    await this.ready;
    this.hadCamera = true;
    if (!bounds) return;
    const [[w, s], [e, n]] = bounds;
    const padding = { top: insets.top, bottom: insets.bottom, left: 48, right: 48 };
    const size = this.map.getContainer().getBoundingClientRect();
    // cameraForBounds adds the map's own padding (the panel beside it) to this one
    const roomy = size.height - insets.top - insets.bottom > 64 && size.width - (this.map.getPadding().left ?? 0) > 160;
    if (w === e && s === n) {
      this.map.jumpTo({ center: [w, s], zoom: SINGLE_SPOT_ZOOM });
      return;
    }
    const camera = this.map.cameraForBounds(bounds, { padding: roomy ? padding : 16, maxZoom: SINGLE_SPOT_ZOOM });
    if (!camera) return;
    if ((camera.zoom ?? 0) < LAND_MIN_ZOOM) camera.zoom = LAND_MIN_ZOOM;
    this.map.jumpTo(camera);
  }

  /**
   * Moves the camera to show [bounds] in the part of the map the cards leave free ([insets], beside a panel), at most
   * street level in; animated.
   */
  async fit(bounds: Bounds | null, insets: Insets) {
    await this.ready;
    if (!bounds) return;
    this.hadCamera = true;
    const [[w, s], [e, n]] = bounds;
    if (w === e && s === n) {
      this.map.easeTo({ center: [w, s], zoom: SINGLE_SPOT_ZOOM, duration: 400 });
      return;
    }
    const box = this.map.getContainer().getBoundingClientRect();
    const left = this.map.getPadding().left ?? 0;
    const roomy = box.height - insets.top - insets.bottom > 80 && box.width - left > 160;
    const padding = roomy ? { top: insets.top, bottom: insets.bottom, left: 64, right: 64 } : 16;
    const camera = this.map.cameraForBounds(bounds, { padding, maxZoom: SINGLE_SPOT_ZOOM });
    if (!camera) return;
    this.map.easeTo({ ...camera, duration: 400 });
  }

  flyTo(at: LonLat, zoom?: number) {
    this.map.easeTo({ center: at as LngLatLike, zoom: zoom ?? Math.max(this.map.getZoom(), PICK_ZOOM), duration: 400 });
  }

  /** My position as a dot in [color] at [at] (where "My location" last went); null hides it. */
  async showMe(at: LonLat | null, color: string) {
    await this.ready;
    for (const id of ["me-halo", "me-dot"]) this.map.setPaintProperty(id, "circle-color", color);
    this.setData(
      "me",
      at
        ? {
            type: "FeatureCollection",
            features: [{ type: "Feature", properties: {}, geometry: { type: "Point", coordinates: at } }],
          }
        : EMPTY,
    );
  }

  center(): LonLat {
    const c = this.map.getCenter();
    return [c.lng, c.lat];
  }

  resize() {
    this.map.resize();
  }

  /**
   * Room a panel of [left] px over the map's left side takes: the map's centre, framing and flights move into the
   * part still seen. What is shown stays where it is on screen.
   */
  setPanel(left: number) {
    if ((this.map.getPadding().left ?? 0) === left) return;
    const box = this.map.getContainer().getBoundingClientRect();
    const center = this.map.unproject([(left + box.width) / 2, box.height / 2]);
    this.map.jumpTo({ center, padding: { top: 0, bottom: 0, right: 0, left } });
  }

  private tapAt(point: { x: number; y: number }): Tap {
    const box: [[number, number], [number, number]] = [
      [point.x - TAP_SLOP_PX, point.y - TAP_SLOP_PX],
      [point.x + TAP_SLOP_PX, point.y + TAP_SLOP_PX],
    ];
    const has = (id: string) => !!this.map.getLayer(id);
    const first = (features: MapGeoJSONFeature[]) => features[0]?.properties ?? null;
    if (has("landmarks")) {
      const lm = first(this.map.queryRenderedFeatures(box, { layers: ["landmarks"] }).filter((f) => f.properties.id));
      if (lm) return { kind: "landmark", id: String(lm.id) };
    }
    if (has("badges")) {
      const badge = this.map.queryRenderedFeatures(box, { layers: ["badges"] })[0];
      if (badge && badge.geometry.type === "Point") {
        const [lon, lat] = badge.geometry.coordinates as [number, number];
        return { kind: "badge", key: String(badge.properties.key), at: [lon, lat] };
      }
    }
    const layers = ["territory-fill", "territory-stripes"].filter(has);
    if (layers.length) {
      const land = first(this.map.queryRenderedFeatures([point.x, point.y], { layers }));
      if (land) {
        const ll = this.map.unproject([point.x, point.y]);
        return { kind: "land", key: String(land.key), lngLat: [ll.lng, ll.lat] };
      }
    }
    return { kind: "nothing" };
  }

  /** MapLibre has no long press: one finger (or the mouse) held still for half a second. */
  private watchLongPress(el: HTMLElement) {
    let timer: ReturnType<typeof setTimeout> | null = null;
    let start: { x: number; y: number } | null = null;
    let pointers = 0;
    let fired = false;
    let lastPointer = "touch";
    const cancel = () => {
      if (timer !== null) clearTimeout(timer);
      timer = null;
      start = null;
    };
    el.addEventListener("pointerdown", (e) => {
      lastPointer = e.pointerType;
      pointers++;
      if (pointers > 1 || (e.pointerType === "mouse" && e.button !== 0)) return cancel();
      const rect = el.getBoundingClientRect();
      start = { x: e.clientX, y: e.clientY };
      const point = { x: e.clientX - rect.left, y: e.clientY - rect.top };
      timer = setTimeout(() => {
        timer = null;
        fired = true;
        this.suppressClick = true;
        const ll = this.map.unproject([point.x, point.y]);
        this.handlers.onLongPress([ll.lng, ll.lat]);
      }, LONG_PRESS_MS);
    });
    el.addEventListener("pointermove", (e) => {
      if (start && Math.hypot(e.clientX - start.x, e.clientY - start.y) > LONG_PRESS_SLOP_PX) cancel();
    });
    const up = () => {
      pointers = Math.max(0, pointers - 1);
      cancel();
      // A long press fired: the click that follows its release is not a tap
      if (fired) {
        fired = false;
        setTimeout(() => (this.suppressClick = false), 400);
      }
    };
    el.addEventListener("pointerup", up);
    el.addEventListener("pointercancel", up);
    // iOS shows its callout on a long press otherwise. With the mouse a right click does what a long press does (a
    // touch long press may bring a context menu too, but that one is timed above)
    el.addEventListener("contextmenu", (e) => {
      e.preventDefault();
      if (lastPointer !== "mouse") return;
      cancel();
      const rect = el.getBoundingClientRect();
      const ll = this.map.unproject([e.clientX - rect.left, e.clientY - rect.top]);
      this.handlers.onLongPress([ll.lng, ll.lat]);
    });
  }
}
