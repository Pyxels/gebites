// "X took land from you" on the map, as the app says it for land taken while it is open: the runs of others that
// took my land since this device last looked, from my player view's losses (the server's notice logic, rule 32's
// "from you"). A tap frames the land lost.
import { useEffect, useRef, useState } from "preact/hooks";
import { api } from "./api";
import { formatHa, joinNames } from "./format";
import { boundsOf, outerPoints, type Bounds } from "./map/features";
import type { Owners } from "./owners";
import { loadTakenSeen, saveTakenSeen } from "./storage";
import type { PlayerEntryDto, PolygonCoords } from "./types";

/** Land taken is news worth a longer look (the app's LAND_MESSAGE_MS). */
export const LAND_MESSAGE_MS = 6_000;

/** The land lost stays outlined this long once the message is tapped. */
export const LAND_OUTLINE_MS = 3_000;

/** At most this many losses are asked for their land on a tap (the newest): enough to frame where it happened. */
const MAX_FRAMED = 5;

/**
 * Land others took from me: [takers] players (or groups of a joint run) took [m2] in all; with one taker, [names]
 * are theirs (empty when the player list does not know them yet). [seqs] are the losses' rows in my player view.
 */
export interface LandTaken {
  names: string[];
  m2: number;
  takers: number;
  seqs: number[];
}

/** The newest claim of a row: a joint run's loss grows when a partner's claim comes later. */
function newestSeq(e: PlayerEntryDto): number {
  return Math.max(e.seq, ...(e.claimSeqs ?? []));
}

/**
 * The losses among [entries] (my player view's rows) with a claim after [seenSeq]. Each loss is a run of others
 * (a run run together once) that took at least 100 m² from me, runs I am part of left out, as for the notification.
 */
export function newLosses(entries: PlayerEntryDto[], seenSeq: number): PlayerEntryDto[] {
  return entries.filter((e) => e.kind === "loss" && newestSeq(e) > seenSeq);
}

/** The land [losses] took per taker (m²): a key is the taker's id, or a joint run's owner ids sorted ("id1+id2"). */
export function takenTotals(losses: PlayerEntryDto[]): Map<string, number> {
  const totals = new Map<string, number>();
  for (const e of losses) {
    const key = [...(e.takers ?? [])].sort().join("+");
    totals.set(key, (totals.get(key) ?? 0) + e.m2);
  }
  return totals;
}

/** The message for [losses], null without any (the app's `landTakenMessage`): the largest taker's names. */
export function landTakenOf(losses: PlayerEntryDto[], owners: Pick<Owners, "players">): LandTaken | null {
  const totals = takenTotals(losses);
  if (!totals.size) return null;
  const [top] = [...totals.entries()].reduce((a, b) => (b[1] > a[1] ? b : a));
  const byId = new Map(owners.players().map((p) => [p.id, p.name]));
  const names = top ? top.split("+").map((id) => byId.get(id)) : [];
  const known = names.every((n) => n !== undefined) ? (names as string[]) : [];
  let m2 = 0;
  totals.forEach((v) => (m2 += v));
  return { names: known, m2, takers: totals.size, seqs: losses.map((e) => e.seq) };
}

/** "Bob took 1.20 ha from you", "Ann and Bob took …", "Someone took …", "2 players took 3.40 ha from you". */
export function landTakenText(t: LandTaken): string {
  const ha = formatHa(t.m2);
  if (t.takers === 1) return `${joinNames(t.names) || "Someone"} took ${ha} ha from you`;
  return `${t.takers} players took ${ha} ha from you`;
}

/**
 * What a new map view ([lastSeq]) means for the baseline [seen] (the newest claim this device looked at): "start"
 * when there is none yet or the log went back (another server, a reset), so old losses are not told; "check" when
 * claims came since; "none" otherwise.
 */
export function takenStep(seen: number | null, lastSeq: number): "start" | "check" | "none" {
  if (seen === null || lastSeq < seen) return "start";
  return lastSeq > seen ? "check" : "none";
}

/** The new baseline after a check at [lastSeq]: the player view may already know later claims than the map did. */
export function seenAfter(lastSeq: number, entries: PlayerEntryDto[]): number {
  return entries.reduce((max, e) => Math.max(max, newestSeq(e)), lastSeq);
}

/** The bounds of the land lost, null without any. */
export function lostBounds(polygons: PolygonCoords[]): Bounds | null {
  return boundsOf(outerPoints(polygons));
}

/**
 * The land-taken message of the map, worked out on each new map view while [active] (the map on screen with nothing
 * over it, so it is not missed); it goes after [LAND_MESSAGE_MS]. The baseline is kept per device, so a reload does
 * not tell a loss again and the first load after joining tells none.
 */
export function useLandTaken(
  meId: string,
  lastSeq: number | null,
  owners: Owners,
  active: boolean,
): { message: LandTaken | null; dismiss: () => void } {
  const [message, setMessage] = useState<LandTaken | null>(null);
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const ownersRef = useRef(owners);
  ownersRef.current = owners;

  const dismiss = () => {
    if (timer.current) clearTimeout(timer.current);
    timer.current = null;
    setMessage(null);
  };

  useEffect(() => {
    if (lastSeq === null || !active) return;
    const seen = loadTakenSeen(meId);
    const step = takenStep(seen, lastSeq);
    if (step === "start") saveTakenSeen(meId, lastSeq);
    if (step !== "check" || seen === null) return;
    let gone = false;
    api.playerView(meId).then(
      (v) => {
        if (gone) return;
        const entries = v?.entries ?? [];
        saveTakenSeen(meId, seenAfter(lastSeq, entries));
        const taken = landTakenOf(newLosses(entries, seen), ownersRef.current);
        if (!taken) return;
        setMessage(taken);
        if (timer.current) clearTimeout(timer.current);
        timer.current = setTimeout(() => setMessage(null), LAND_MESSAGE_MS);
      },
      // The baseline stays: the next poll asks again
      () => {},
    );
    return () => {
      gone = true;
    };
  }, [meId, lastSeq, active]);

  useEffect(() => () => void (timer.current && clearTimeout(timer.current)), []);

  return { message, dismiss };
}

/** The land [t]'s losses took from me (the newest few), as my player view outlines each when selected. */
export async function lostLand(meId: string, t: LandTaken): Promise<PolygonCoords[]> {
  const seqs = [...t.seqs].sort((a, b) => b - a).slice(0, MAX_FRAMED);
  const views = await Promise.allSettled(seqs.map((seq) => api.playerView(meId, seq)));
  return views.flatMap((r) => (r.status === "fulfilled" ? (r.value?.selection ?? []) : []));
}
