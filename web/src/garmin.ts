// Garmin on the server (concept rules 26 to 29) in words: the status line, what became of an activity, and the
// errors of the Garmin routes, as the app says them (strings_garmin.xml). Never a raw code.
import { ApiError, CLAIM_FAILED_TEXT, isClaimFailed } from "./api";
import { formatClock, formatKm, formatRunTime } from "./format";
import {
  GarminCheckStatus,
  GarminErrors,
  GarminIntervals,
  GarminOutcomes,
  GarminPlace,
  type GarminActivityDto,
  type GarminStateDto,
} from "./types";

/**
 * A row of what the server fetched (a Garmin activity, a Polar exercise): both list the same outcomes, so the words
 * for them are shared.
 */
export interface FetchedRow {
  startMs: number;
  endMs: number;
  outcome: string;
  distanceM?: number;
  kmh?: number;
  importUntilMs?: number;
}

const SKIPPED: readonly string[] = [GarminOutcomes.SKIPPED_FAST, GarminOutcomes.SKIPPED_DUPLICATE];

/** The intervals to choose from, as the settings name them. */
export const GARMIN_INTERVALS: { minutes: number; label: string; short: string }[] = [
  { minutes: 30, label: "Every 30 minutes", short: "30 minutes" },
  { minutes: 60, label: "Every hour", short: "1 hour" },
  { minutes: 180, label: "Every 3 hours", short: "3 hours" },
];

/** Where Garmin Connect makes Personal API keys. */
export const GARMIN_KEY_URL = "https://connect.garmin.com/app/settings/personalApiToken";

/** Garmin's page on personal keys and what they may be used for. */
export const GARMIN_TERMS_URL = "https://developer.garmin.com/gc-developer-program/personal/personal-faq/";

export const garminPlace = (s: GarminStateDto | null): string => s?.place ?? GarminPlace.NONE;

/**
 * Whether the Import screen offers "Connect Garmin" (to the settings): the host offers Garmin and my key is nowhere
 * (not on the server, not on a phone).
 */
export function garminConnectable(s: GarminStateDto | null | undefined): boolean {
  return !!s?.offered && garminPlace(s) === GarminPlace.NONE;
}

/** "3 imported, 1 skipped" of the activities listed. */
export function garminCounts(activities: FetchedRow[]): { imported: number; skipped: number } {
  return {
    imported: activities.filter((a) => a.outcome === GarminOutcomes.IMPORTED).length,
    skipped: activities.filter((a) => SKIPPED.includes(a.outcome)).length,
  };
}

/**
 * The status line of a key on the server: "Checked Dec 7, 21:47 · 3 imported, 1 skipped", "Checking Garmin…" while a
 * check runs, or what is wrong and when it tries again.
 */
export function garminStatusText(s: GarminStateDto, nowMs: number = Date.now(), timeZone?: string): string {
  if (s.checking) return "Checking Garmin…";
  const next = s.nextCheckMs != null ? formatClock(s.nextCheckMs, timeZone) : null;
  const retrying = (text: string) => (next ? `${text}, trying again at ${next}` : text);
  switch (s.status ?? GarminCheckStatus.NOT_CHECKED) {
    case GarminCheckStatus.OK: {
      const { imported, skipped } = garminCounts(s.activities ?? []);
      const when = s.lastCheckedMs != null ? `Checked ${formatRunTime(s.lastCheckedMs, nowMs, timeZone)}` : "Checked";
      return `${when} · ${imported} imported, ${skipped} skipped`;
    }
    case GarminCheckStatus.KEY_REJECTED:
      return "Garmin key expired or deleted. Add a new key.";
    case GarminCheckStatus.RATE_LIMITED:
      return next ? `Garmin is busy, trying again at ${next}` : "Garmin is busy, trying again later";
    case GarminCheckStatus.FAILING:
      return retrying("Garmin did not answer");
    default:
      return "Key saved, not checked yet";
  }
}

/** Garmin asked to wait and the wait is not over ([GarminStateDto.nextCheckMs] is when it tries again). */
export function garminWaiting(s: GarminStateDto, nowMs: number = Date.now()): boolean {
  return s.status === GarminCheckStatus.RATE_LIMITED && (s.nextCheckMs == null || s.nextCheckMs > nowMs);
}

/**
 * Check now is offered: a key Garmin takes, no check running, not waiting for Garmin (Check now comes back once the
 * time it tries again has passed), and not checked within the last few minutes.
 */
export function canCheckNow(s: GarminStateDto, nowMs: number = Date.now()): boolean {
  if (s.checking || s.offered === false) return false;
  if (s.status === GarminCheckStatus.KEY_REJECTED || garminWaiting(s, nowMs)) return false;
  return s.lastCheckedMs == null || nowMs - s.lastCheckedMs >= GarminIntervals.CHECK_NOW_MIN_GAP_MS;
}

/**
 * Activities can be imported by hand: the host offers it, Garmin takes the key and does not ask to wait, and no check
 * is under way (the server would answer 403, 502 or 409 `garmin_busy`).
 */
export function garminImportsOpen(s: GarminStateDto, nowMs: number = Date.now()): boolean {
  return s.offered !== false && !s.checking && s.status !== GarminCheckStatus.KEY_REJECTED && !garminWaiting(s, nowMs);
}

/** When Check now is offered again after a recent check (null: now, or not by waiting). */
export function checkNowAtMs(s: GarminStateDto): number | null {
  return s.lastCheckedMs != null ? s.lastCheckedMs + GarminIntervals.CHECK_NOW_MIN_GAP_MS : null;
}

/** Run, walk or hike for a Garmin activity type (the check takes only these). */
export function garminTypeLabel(typeKey: string): string {
  if (typeKey.includes("walk")) return "Walk";
  if (typeKey === "hiking" || typeKey === "mountaineering") return "Hike";
  return "Run";
}

/** "[label] · Dec 7, 18:30–19:10 · 5.2 km" */
export function fetchedRowTitle(label: string, a: FetchedRow, nowMs: number = Date.now(), timeZone?: string): string {
  const base = `${label} · ${formatRunTime(a.startMs, nowMs, timeZone)}–${formatClock(a.endMs, timeZone)}`;
  return a.distanceM != null ? `${base} · ${formatKm(a.distanceM)} km` : base;
}

/** "Run · Dec 7, 18:30–19:10 · 5.2 km" */
export function garminRowTitle(a: GarminActivityDto, nowMs: number = Date.now(), timeZone?: string): string {
  return fetchedRowTitle(garminTypeLabel(a.typeKey), a, nowMs, timeZone);
}

/** What became of [a]; [overlapStartMs] the start of my run a skipped duplicate covers, when known. */
export function garminOutcomeText(
  a: FetchedRow,
  overlapStartMs?: number | null,
  nowMs: number = Date.now(),
  timeZone?: string,
): string {
  switch (a.outcome) {
    case GarminOutcomes.IMPORTED:
      return "Imported";
    case GarminOutcomes.SKIPPED_FAST:
      return a.kmh != null ? `Looks like a ride (${a.kmh} km/h)` : "Looks like a ride";
    case GarminOutcomes.SKIPPED_DUPLICATE:
      return overlapStartMs != null
        ? `Covers your run of ${formatRunTime(overlapStartMs, nowMs, timeZone)}`
        : "Covers one of your runs";
    case GarminOutcomes.NO_GPS:
      return "No GPS";
    case GarminOutcomes.STALE:
      return "Too old";
    case GarminOutcomes.UNREADABLE:
      return "Could not read";
    case GarminOutcomes.DELETED:
      return "Deleted";
    default:
      return "Can't be imported";
  }
}

/** Import anyway: a skipped activity while it can still claim. */
export function canImportAnyway(a: FetchedRow, nowMs: number = Date.now()): boolean {
  return SKIPPED.includes(a.outcome) && a.importUntilMs != null && a.importUntilMs > nowMs;
}

/** Import again: an activity whose run I deleted, while it can still claim. */
export function canImportAgain(a: FetchedRow, nowMs: number = Date.now()): boolean {
  return a.outcome === GarminOutcomes.DELETED && a.importUntilMs != null && a.importUntilMs > nowMs;
}

/** The words for a failed call of a Garmin route: every code of `GarminErrors`, 503, no answer. */
export function garminErrorText(e: unknown): string {
  if (!(e instanceof ApiError) || e.network) return "No connection. Try again later.";
  if (isClaimFailed(e)) return CLAIM_FAILED_TEXT;
  switch (e.code) {
    case GarminErrors.OFF:
      return "This server does not fetch Garmin runs.";
    case GarminErrors.ON_PHONE:
      return "Your Garmin key is on your phone. Remove it in the app first.";
    case GarminErrors.ON_SERVER:
      return "Your Garmin key is on the server.";
    case GarminErrors.TERMS:
      return "Read the terms and tick the box first.";
    case GarminErrors.BAD_KEY:
      return "That doesn't look like a key";
    case GarminErrors.KEY_REJECTED:
      return "Garmin refused this key";
    case GarminErrors.BAD_INTERVAL:
      return "Choose every 30 minutes, every hour or every 3 hours.";
    case GarminErrors.TOO_SOON:
      return "Garmin was checked a moment ago. Try again in a few minutes.";
    case GarminErrors.NO_KEY:
      return "Your Garmin key is no longer on the server.";
    case GarminErrors.NO_ACTIVITY:
      return "This activity can no longer be imported.";
    case GarminErrors.TOO_OLD:
      return "This run ended more than 7 days ago, so it can't claim land.";
    case GarminErrors.NOT_IMPORTABLE:
      return "This activity holds no run that can be imported.";
    case GarminErrors.FAILED:
      return "Garmin did not answer. Try again later.";
    case GarminErrors.BUSY:
      return "Garmin is being checked for you. Try again in a moment.";
    case "unavailable":
      return "The server is restarting. Try again in a moment.";
    default:
      return e.status >= 500 ? "No connection. Try again later." : "That did not work. Try again in a moment.";
  }
}

/** The waits between asks while a check runs: a few seconds first, then less often. */
export const GARMIN_POLL_MS = [3_000, 10_000, 30_000];

/**
 * When to ask for the state again (ms from [nowMs]), or null for not by itself: while a check runs after [polls] asks
 * back off along [GARMIN_POLL_MS]; else shortly after the next check the server planned (a key on the server).
 */
export function garminPollDelay(s: GarminStateDto, polls: number, nowMs: number = Date.now()): number | null {
  if (s.checking) return GARMIN_POLL_MS[Math.min(polls, GARMIN_POLL_MS.length - 1)]!;
  if (garminPlace(s) !== GarminPlace.SERVER || s.nextCheckMs == null || s.offered === false) return null;
  // Long overdue: the server has not got to it, asking on and on would not help
  if (nowMs - s.nextCheckMs > 2 * 60_000) return null;
  // A few seconds after it is due, so the check has begun; never sooner than the slowest wait
  return Math.max(GARMIN_POLL_MS[GARMIN_POLL_MS.length - 1]!, s.nextCheckMs - nowMs + 5_000);
}
