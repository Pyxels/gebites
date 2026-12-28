// What the map tells on coming back (concept, Screens > Map), as the app does (core's Visit.kt decides both): "Since
// Dec 24, 21:47" with my new rank and points, the land taken from me and the land others claimed (land of
// mine that ages soon: agingSoon.ts). This device keeps when its map was last looked at (storage.ts).
import { useEffect, useRef, useState } from "preact/hooks";
import { paths } from "./api";
import { formatHa, formatPoints, joinNames, ordinal } from "./format";
import { boxBounds, type Bounds } from "./map/features";
import type { Owners } from "./owners";
import { loadTakenSeen, loadVisitMark, saveVisitMark, type VisitMark } from "./storage";
import type { LandTaken } from "./taken";
import { stepsOf } from "./agingSoon";
import type { AgingStepDto, NewsDto, PolygonCoords } from "./types";
import { useView } from "./view";

/** The card looks back at least this far: looks less than 4 hours apart add up. */
export const VISIT_GAP_MS = 4 * 3_600_000;

/** Without a poll that worked this lately the map does not know what changed, so the mark stays. */
const FRESH_MS = 5 * 60_000;

/** What changed since the last look at [sinceMs]; at least one of [rank], [taken] and [claimed] is there. */
export interface Visit {
  sinceMs: number;
  /** "Up to 4th", "Down to 5th". */
  rank: string | null;
  /** "+38 points" */
  points: string | null;
  taken: LandTaken | null;
  claimed: { owners: string[]; text: string; m2: number } | null;
  /** The land others claimed, each in its runner's colour, and its box. */
  lands: { playerId: string; polygons: PolygonCoords[] }[];
  bounds: Bounds | null;
  /** The newest claim it covers. */
  lastSeq: number;
}

/** The card for the server's [news] since [mark], with the land [taken] from me; null when there is nothing to tell. */
export function visitOf(
  news: NewsDto | null | undefined,
  mark: VisitMark | null,
  taken: LandTaken | null,
  owners: Pick<Owners, "players">,
): Visit | null {
  const v = news?.visit;
  if (!v || !mark || (!taken && !v.claimed && v.rankTo == null)) return null;
  const { rankTo, rankFrom, claimed } = v;
  const tenths = v.pointsTenths ?? 0;
  const byId = new Map(owners.players().map((p) => [p.id, p.name]));
  const names = claimed?.top.map((id) => byId.get(id)) ?? [];
  const who = names.every((n) => n !== undefined) ? joinNames(names as string[]) : "Someone";
  return {
    sinceMs: mark.atMs,
    rank: rankTo == null ? null : `${rankFrom == null || rankTo < rankFrom ? "Up" : "Down"} to ${ordinal(rankTo)}`,
    points: tenths > 0 ? `+${formatPoints(tenths)} ${tenths === 10 ? "point" : "points"}` : null,
    taken,
    claimed: claimed
      ? {
          owners: claimed.top,
          text: `${who}${claimed.others ? ` and ${claimed.others} ${claimed.others === 1 ? "other" : "others"}` : ""} claimed`,
          m2: claimed.m2,
        }
      : null,
    lands: claimed?.lands ?? [],
    bounds: boxBounds(claimed?.bounds),
    lastSeq: news.lastSeq,
  };
}

/** The land taken from me as a row of the card: "Tom took from you" and "1.20 ha". */
export function takenRow(t: LandTaken): { text: string; ha: string } {
  const who = t.takers === 1 ? joinNames(t.names) || "Someone" : `${t.takers} players`;
  return { text: `${who} took from you`, ha: `${formatHa(t.m2)} ha` };
}

/**
 * Whether the server was heard on what changed since [mark] as of [nowMs]: nothing to hear while it is young, else
 * only once it was [asked] with it and has [answered]. By the clock now, not the page's, which may be behind after sleep.
 */
export function heardOf(mark: VisitMark | null, asked: boolean, answered: boolean, nowMs: number): boolean {
  return !mark || nowMs - mark.atMs < VISIT_GAP_MS || (asked && answered);
}

/**
 * The mark when the map leaves the screen, as the app moves its own (`visitMarkLeaving`): to [nowMs] when it is old
 * enough for a card and there was [nothing] to tell, or when there is none yet. It stays while something waits to be
 * put away or is not known yet, while it is young, and unless a poll worked lately ([syncedAtMs]).
 */
export function markLeaving(
  mark: VisitMark | null,
  lastSeq: number | null,
  nothing: boolean,
  syncedAtMs: number | null,
  nowMs: number,
): VisitMark | null {
  if (!lastSeq || !nothing || syncedAtMs === null || nowMs - syncedAtMs > FRESH_MS) return mark;
  // Not young, or of the future (the clock was set back)
  const age = mark ? nowMs - mark.atMs : VISIT_GAP_MS;
  if (age >= 0 && age < VISIT_GAP_MS) return mark;
  return { atMs: nowMs, claimSeq: lastSeq };
}

/**
 * The news of the map as of [nowMs]: the [visit] card with the land [taken] from me in it, and the steps of my land
 * within three days ([aging], the soonest first). [waiting] while the server was not heard on what changed, so that land taken does not first
 * show a card of its own.
 */
export function useNews(
  meId: string,
  lastSeq: number | null,
  version: string,
  syncedAtMs: number | null,
  nowMs: number,
  owners: Owners,
  taken: LandTaken | null,
): { visit: Visit | null; aging: AgingStepDto[]; waiting: boolean; dismiss: () => void } {
  const [mark, setMark] = useState(() => loadVisitMark(meId));
  const known = lastSeq !== null;
  // Land ages without any call, so it is asked again every hour too
  const hourly = `${version}:${Math.floor(nowMs / 3_600_000)}`;
  const { data: soon, error, reload } = useView<NewsDto>(known ? paths.news() : null, hourly);
  const due = known && !!mark && nowMs - mark.atMs >= VISIT_GAP_MS;
  // Rank and points move without a claim, so what changed is asked again after every poll that works; an answer from
  // before the last one (the tab lay hidden for hours, land came in) does not say yet what there is to tell
  const asked = `${version}:${syncedAtMs}`;
  const { data: back, error: backError, answered } = useView<NewsDto>(due ? paths.news(mark) : null, asked);
  const unheard = due && answered !== asked;
  const visit = due ? visitOf(back, mark, taken, owners) : null;

  // No answer on what ages soon: asked again after the next poll that works
  const failed = useRef(false);
  failed.current = !!error;
  useEffect(() => {
    if (failed.current) reload();
  }, [syncedAtMs]);

  const latest = useRef<() => void>(() => {});
  latest.current = () => {
    const told = !!visit || !!taken || (lastSeq ?? 0) > (loadTakenSeen(meId) ?? -1);
    const now = Date.now();
    const next = markLeaving(mark, lastSeq, !told && heardOf(mark, due, !unheard, now), syncedAtMs, now);
    if (next && next !== mark) move(next);
  };
  const move = (next: VisitMark) => {
    saveVisitMark(meId, next);
    setMark(next);
  };
  useEffect(() => {
    const onVisibility = () => {
      if (document.visibilityState === "hidden") latest.current();
    };
    document.addEventListener("visibilitychange", onVisibility);
    return () => document.removeEventListener("visibilitychange", onVisibility);
  }, []);

  return {
    visit,
    aging: stepsOf(soon, nowMs),
    waiting: unheard && !backError,
    dismiss: () => {
      if (visit) move({ atMs: Date.now(), claimSeq: Math.max(mark?.claimSeq ?? 0, visit.lastSeq) });
    },
  };
}
