// What the cards over the map (land story, player view, run detail, history) get from the map screen: the world,
// whether they show as a panel, and the map's overlay, camera, outline of a claim reached in history and run playback.
import type { Ref } from "preact";
import { useEffect, useRef, useState } from "preact/hooks";
import { api } from "../api";
import type { RunPlay } from "../map/board";
import { NO_OVERLAY, type Bounds, type Overlay } from "../map/features";
import type { Owner, Owners } from "../owners";
import { playerColor } from "../palette";
import type { LonLat, PolygonCoords, RunTrackDto } from "../types";
import type { World } from "../world";

export interface MapContext {
  world: World;
  /** The card is on screen (not kept hidden under a run's detail): only then it sets the overlay and the camera. */
  active: boolean;
  /** The card shows as a panel beside the map (a wide window). */
  asPanel: boolean;
  /** The card's area at the bottom of the map (a phone), so the camera frames above it. */
  cardRef: Ref<HTMLDivElement>;
  setOverlay: (overlay: Overlay) => void;
  /** Moves the camera to [bounds] in the part of the map the cards leave free. */
  fit: (bounds: Bounds | null) => void;
  /** Slides the map up when the cards at the bottom cover [at] or come within [above] pixels; the zoom stays. */
  reveal: (at: LonLat, above?: number) => void;
  /** History: [polygons] outlined in [color] for a moment. */
  flash: (polygons: PolygonCoords[], color: string) => void;
  /** A run's detail: plays the run back on the map (Look > Motion); a new one cuts a running one short. */
  play: (p: RunPlay) => void;
  /** Ends a running playback at once. */
  stopPlay: () => void;
  toast: (text: string) => void;
}

/** While mounted and on screen, [overlay] shows over the map (again when shown again); leaving takes it away. */
export function useOverlay(ctx: MapContext, overlay: Overlay) {
  const active = useRef(ctx.active);
  active.current = ctx.active;
  useEffect(() => {
    if (ctx.active) ctx.setOverlay(overlay);
  }, [overlay, ctx.active]);
  useEffect(
    () => () => {
      if (active.current) ctx.setOverlay(NO_OVERLAY);
    },
    [],
  );
}

/**
 * A run's track loaded from the server: undefined while loading, null when it cannot be had. A new [version] (closing
 * the loop adds its line back) asks again, showing the track it has meanwhile.
 */
export function useTrack(runId: string | null, version: unknown = null): RunTrackDto | null | undefined {
  const [track, setTrack] = useState<{ id: string; track: RunTrackDto | null } | null>(null);
  useEffect(() => {
    if (!runId) return;
    let gone = false;
    api.runTrack(runId).then(
      (t) => !gone && setTrack({ id: runId, track: t }),
      () => !gone && setTrack((old) => (old?.id === runId && old.track ? old : { id: runId, track: null })),
    );
    return () => {
      gone = true;
    };
  }, [runId, version]);
  if (!runId) return null;
  return track?.id === runId ? track.track : undefined;
}

/** Now, moved on every [everyMs]: deadlines (disputes, closing, requests) end on screen too. */
export function useNow(everyMs = 30_000): number {
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    const t = setInterval(() => setNow(Date.now()), everyMs);
    return () => clearInterval(t);
  }, [everyMs]);
  return now;
}

/** A player by id: as the map knows them, or with [fallback] name and colour when it does not (yet). */
export function ownerOf(owners: Owners, id: string, fallback?: { name: string; colorIndex: number }): Owner {
  const o = owners.resolve(id);
  if (o.isMe || o.name !== "?" || !fallback) return o;
  return { ...o, name: fallback.name, colorIndex: fallback.colorIndex, color: playerColor(fallback.colorIndex) };
}
