// The board map: MapLibre with the app's own style (board-style.json, taken from app/ at build time), its land,
// badges, landmarks and tracks fed from the server's map view. Taps and long presses go to the screen.
import {
  Map as MlMap,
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
import { EMPTY, type Bounds, type Collection, type ImageMakers, type Render } from "./features";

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

export type Tap =
  { kind: "landmark"; id: string } | { kind: "land"; key: string; lngLat: LonLat } | { kind: "nothing" };

export interface BoardHandlers {
  onTap: (tap: Tap) => void;
  /** A long press, or a right click with the mouse. */
  onLongPress: (at: LonLat) => void;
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
  return style;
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

  private addMissingImage(id: string) {
    const make = this.images.get(id) ?? this.pickImages.get(id);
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

  flyTo(at: LonLat, zoom?: number) {
    this.map.easeTo({ center: at as LngLatLike, zoom: zoom ?? Math.max(this.map.getZoom(), PICK_ZOOM), duration: 400 });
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
      const badge = first(this.map.queryRenderedFeatures(box, { layers: ["badges"] }));
      if (badge) {
        const ll = this.map.unproject([point.x, point.y]);
        return { kind: "land", key: String(badge.key), lngLat: [ll.lng, ll.lat] };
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
