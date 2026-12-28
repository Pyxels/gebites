// "X took land from you" on the map, as the app's card: the land others took from me since the card was last put away on
// this device, counted on the server as the notification counts it (`GET /view/taken`). Show frames the land lost.
import { useEffect, useRef, useState } from "preact/hooks";
import { api } from "./api";
import { formatHa, joinNames } from "./format";
import { boxBounds, boundsOf, outerPoints, type Bounds } from "./map/features";
import type { Owners } from "./owners";
import { loadTakenSeen, saveTakenSeen } from "./storage";
import type { PolygonCoords, TakenDto } from "./types";

/** The land lost stays outlined this long after Show. */
export const LAND_OUTLINE_MS = 3_000;

/**
 * Land others took from me: [takers] players (or groups of a joint run) took [m2] in all; with one taker, [names]
 * are theirs (empty when the player list does not know them yet). [polygons] and [bounds] are the land, [seen] the
 * newest claim the card covers (the device's baseline once it is put away).
 */
export interface LandTaken {
  names: string[];
  /** Who took the most. */
  owners: string[];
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
    owners: top.owners,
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
 * What a map view at [lastSeq] means for the baseline [seen] (the newest claim this device put away): "start" when
 * there is none yet or the log went back (another server, a reset), so old losses are not told; "check" when claims
 * came since; "none" otherwise.
 */
export function takenStep(seen: number | null, lastSeq: number): "start" | "check" | "none" {
  if (seen === null || lastSeq < seen) return "start";
  return lastSeq > seen ? "check" : "none";
}

/**
 * The land-taken card of the map. It is asked for while [active] (the map on screen with nothing over it) when the
 * map's [lastSeq] passed the baseline: once for each [version] of the map, again after a poll ([pollMs]) that got no
 * answer. It stays, over reloads too, until it is put away ([dismiss]), which makes what it covers the baseline; land
 * given back meanwhile (a run deleted) takes it away. The first load after joining tells nothing.
 */
export function useLandTaken(
  meId: string,
  lastSeq: number | null,
  version: string,
  pollMs: number | null,
  owners: Owners,
  active: boolean,
): { message: LandTaken | null; dismiss: () => void } {
  const [message, setMessage] = useState<LandTaken | null>(null);
  const ownersRef = useRef(owners);
  ownersRef.current = owners;
  /** What was answered last: the same question is not asked with every poll while the card stays. */
  const answered = useRef<string | null>(null);
  /** The map's last claim when the card was put away: older than what the card covered, that is no log gone back. */
  const putAwayAt = useRef<number | null>(null);

  useEffect(() => {
    if (lastSeq === null || !active || lastSeq === putAwayAt.current) return;
    const seen = loadTakenSeen(meId);
    const step = takenStep(seen, lastSeq);
    if (step === "start") saveTakenSeen(meId, lastSeq);
    // Put away in another tab, or told by a log that went back
    setMessage((m) => (m && step !== "start" && m.seen > (seen ?? 0) ? m : null));
    if (step !== "check" || seen === null) return;
    const question = `${meId}:${seen}:${version}`;
    if (answered.current === question) return;
    let gone = false;
    api.taken(seen).then(
      (taken) => {
        // Put away while this was on its way: it would count that land again
        if (gone || !taken || loadTakenSeen(meId) !== seen) return;
        answered.current = question;
        const t = landTakenOf(taken, ownersRef.current);
        setMessage(t);
        if (!t) saveTakenSeen(meId, Math.max(seen, taken.lastSeq));
      },
      // The next poll asks again
      () => {},
    );
    return () => {
      gone = true;
    };
  }, [meId, lastSeq, version, pollMs, active]);

  const dismiss = () => {
    if (message && message.seen > (loadTakenSeen(meId) ?? -1)) saveTakenSeen(meId, message.seen);
    if (message && lastSeq !== null && message.seen >= lastSeq) putAwayAt.current = lastSeq;
    setMessage(null);
  };
  return { message: active ? message : null, dismiss };
}
