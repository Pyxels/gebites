// "X took land from you" on the map, as the app says it for land taken while it is open: the land others took from me
// since this device last showed it, counted on the server as the notification counts it (`GET /view/taken`). A tap
// frames the land lost.
import { useEffect, useRef, useState } from "preact/hooks";
import { api } from "./api";
import { formatHa, joinNames } from "./format";
import { boxBounds, boundsOf, outerPoints, type Bounds } from "./map/features";
import type { Owners } from "./owners";
import { loadTakenSeen, saveTakenSeen } from "./storage";
import type { PolygonCoords, TakenDto } from "./types";

/** Land taken is news worth a longer look (the app's LAND_MESSAGE_MS). */
export const LAND_MESSAGE_MS = 6_000;

/** The land lost stays outlined this long once the message is tapped. */
export const LAND_OUTLINE_MS = 3_000;

/**
 * Land others took from me: [takers] players (or groups of a joint run) took [m2] in all; with one taker, [names]
 * are theirs (empty when the player list does not know them yet). [polygons] and [bounds] are the land, [seen] the
 * newest claim the message covers (the device's baseline once it showed).
 */
export interface LandTaken {
  names: string[];
  m2: number;
  takers: number;
  polygons: PolygonCoords[];
  bounds: Bounds | null;
  seen: number;
}

/** The message for the server's [taken], null when nothing was taken (the app's `landTakenMessage`). */
export function landTakenOf(taken: TakenDto, owners: Pick<Owners, "players">): LandTaken | null {
  const takers = taken.takers ?? [];
  if (!takers.length) return null;
  const top = takers.reduce((a, b) => (b.m2 > a.m2 ? b : a));
  const byId = new Map(owners.players().map((p) => [p.id, p.name]));
  const names = top.owners.map((id) => byId.get(id));
  const polygons = taken.polygons ?? [];
  return {
    names: names.every((n) => n !== undefined) ? (names as string[]) : [],
    m2: takers.reduce((sum, t) => sum + t.m2, 0),
    takers: takers.length,
    polygons,
    bounds: boxBounds(taken.bounds) ?? boundsOf(outerPoints(polygons)),
    seen: taken.lastSeq,
  };
}

/** "Bob took 1.20 ha from you", "Ann and Bob took …", "Someone took …", "2 players took 3.40 ha from you". */
export function landTakenText(t: LandTaken): string {
  const ha = formatHa(t.m2);
  if (t.takers === 1) return `${joinNames(t.names) || "Someone"} took ${ha} ha from you`;
  return `${t.takers} players took ${ha} ha from you`;
}

/**
 * What a map view at [lastSeq] means for the baseline [seen] (the newest claim this device showed): "start" when
 * there is none yet or the log went back (another server, a reset), so old losses are not told; "check" when claims
 * came since; "none" otherwise.
 */
export function takenStep(seen: number | null, lastSeq: number): "start" | "check" | "none" {
  if (seen === null || lastSeq < seen) return "start";
  return lastSeq > seen ? "check" : "none";
}

/**
 * The land-taken message of the map. It is asked for while [active] (the map on screen with nothing over it) when
 * the map's [lastSeq] passed the baseline, again after each poll ([pollMs]) until an answer comes. It shows only
 * while [active], for [LAND_MESSAGE_MS] each time, and becomes the baseline once shown: kept per device, so a reload
 * does not tell it again, and the first load after joining tells nothing.
 */
export function useLandTaken(
  meId: string,
  lastSeq: number | null,
  pollMs: number | null,
  owners: Owners,
  active: boolean,
): { message: LandTaken | null; dismiss: () => void } {
  const [message, setMessage] = useState<LandTaken | null>(null);
  const ownersRef = useRef(owners);
  ownersRef.current = owners;

  useEffect(() => {
    if (lastSeq === null || !active) return;
    const seen = loadTakenSeen(meId);
    const step = takenStep(seen, lastSeq);
    if (step === "start") saveTakenSeen(meId, lastSeq);
    if (step !== "check" || seen === null) return;
    let gone = false;
    api.taken(seen).then(
      (taken) => {
        if (gone || !taken) return;
        const t = landTakenOf(taken, ownersRef.current);
        // All of it since the baseline: in place of one not shown yet
        if (t) setMessage(t);
        else saveTakenSeen(meId, Math.max(seen, taken.lastSeq));
      },
      // The baseline stays: the next poll asks again
      () => {},
    );
    return () => {
      gone = true;
    };
  }, [meId, lastSeq, pollMs, active]);

  // Shown: it is the baseline now, and goes after its time; hidden under a card it waits and has its full time again
  useEffect(() => {
    if (!message || !active) return;
    if (message.seen > (loadTakenSeen(meId) ?? -1)) saveTakenSeen(meId, message.seen);
    const timer = setTimeout(() => setMessage(null), LAND_MESSAGE_MS);
    return () => clearTimeout(timer);
  }, [message, active]);

  return { message: active ? message : null, dismiss: () => setMessage(null) };
}
