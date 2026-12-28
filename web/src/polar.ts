// Polar on the server (concept rules 34 to 37) in words: the status line, the sport of an exercise, the errors of the
// Polar routes and how coming back from Polar's page went. Never a raw code. The outcomes of exercises are Garmin's
// (garmin.ts), so their words are too.
import { ApiError, CLAIM_FAILED_TEXT, isClaimFailed } from "./api";
import { fetchedRowTitle, garminCounts, GARMIN_POLL_MS } from "./garmin";
import { formatClock, formatRunTime } from "./format";
import { PolarErrors, PolarReturn, PolarStatus, type PolarExerciseDto, type PolarStateDto } from "./types";

/** Polar's privacy notice, linked from what connecting means. */
export const POLAR_PRIVACY_URL = "https://www.polar.com/en/legal/privacy-notice";

/** Check now is taken at most this often (ms); more often is 429 `too_soon`. */
export const POLAR_CHECK_NOW_MIN_GAP_MS = 5 * 60_000;

/** Whether the Import screen offers "Connect Polar" (to the settings): the host offers Polar and I am not connected. */
export function polarConnectable(s: PolarStateDto | null | undefined): boolean {
  return !!s?.offered && !s.connected;
}

/**
 * Polar stopped the checks until I connect again: it withdrew the access, or its consents are not accepted. Connect
 * again is offered then, while still connected.
 */
export function polarStopped(s: PolarStateDto): boolean {
  return s.status === PolarStatus.REVOKED || s.status === PolarStatus.CONSENTS;
}

/**
 * The status line of a connected account: "Checked Dec 7, 21:47 · 3 imported, 1 skipped", "Checking Polar…" while a
 * check runs, or what is wrong and when it tries again.
 */
export function polarStatusText(s: PolarStateDto, nowMs: number = Date.now(), timeZone?: string): string {
  if (s.checking) return "Checking Polar…";
  const next = s.nextCheckMs != null ? formatClock(s.nextCheckMs, timeZone) : null;
  switch (s.status ?? PolarStatus.NOT_CHECKED) {
    case PolarStatus.OK: {
      const { imported, skipped } = garminCounts(s.activities ?? []);
      const when = s.lastCheckedMs != null ? `Checked ${formatRunTime(s.lastCheckedMs, nowMs, timeZone)}` : "Checked";
      return `${when} · ${imported} imported, ${skipped} skipped`;
    }
    case PolarStatus.REVOKED:
      return "Polar withdrew the access. Connect again to go on importing.";
    case PolarStatus.CONSENTS:
      return "Polar's consents are not accepted. Accept them in Polar Flow, then connect again.";
    case PolarStatus.RATE_LIMITED:
      return next ? `Polar is busy, trying again at ${next}` : "Polar is busy, trying again later";
    case PolarStatus.FAILING:
      return next ? `Polar did not answer, trying again at ${next}` : "Polar did not answer";
    default:
      return "Connected, not checked yet";
  }
}

/** Polar asked to wait and the wait is not over. */
export function polarWaiting(s: PolarStateDto, nowMs: number = Date.now()): boolean {
  return s.status === PolarStatus.RATE_LIMITED && (s.nextCheckMs == null || s.nextCheckMs > nowMs);
}

/**
 * Check now is offered: connected on a server that offers it, no check running, Polar neither stopped the checks nor
 * asks to wait, and not checked within the last few minutes.
 */
export function canPolarCheckNow(s: PolarStateDto, nowMs: number = Date.now()): boolean {
  if (!s.offered || !s.connected || s.checking) return false;
  if (polarStopped(s) || polarWaiting(s, nowMs)) return false;
  return s.lastCheckedMs == null || nowMs - s.lastCheckedMs >= POLAR_CHECK_NOW_MIN_GAP_MS;
}

/** When Check now is offered again after a recent check (null: now, or not by waiting). */
export function polarCheckNowAtMs(s: PolarStateDto): number | null {
  return s.lastCheckedMs != null ? s.lastCheckedMs + POLAR_CHECK_NOW_MIN_GAP_MS : null;
}

/** Exercises can be imported by hand: connected, Polar takes the access and does not ask to wait, no check under way. */
export function polarImportsOpen(s: PolarStateDto, nowMs: number = Date.now()): boolean {
  return !!s.offered && !!s.connected && !s.checking && !polarStopped(s) && !polarWaiting(s, nowMs);
}

/** Run, walk or hike for Polar's sport of an exercise (`detailed_sport_info`, or `sport` without it). */
export function polarSportName(sport: string): string {
  const s = sport.toUpperCase();
  if (s.includes("WALKING")) return "Walk";
  if (s === "HIKING" || s === "MOUNTAINEERING") return "Hike";
  return "Run";
}

/** "Run from Polar · Dec 7, 18:30–19:10 · 5.2 km" */
export function polarRowTitle(e: PolarExerciseDto, nowMs: number = Date.now(), timeZone?: string): string {
  return fetchedRowTitle(`${polarSportName(e.sport)} from Polar`, e, nowMs, timeZone);
}

/** The words for a failed call of a Polar route: every code of `PolarErrors` a player can meet, 503, no answer. */
export function polarErrorText(e: unknown): string {
  if (!(e instanceof ApiError) || e.network) return "No connection. Try again later.";
  if (isClaimFailed(e)) return CLAIM_FAILED_TEXT;
  switch (e.code) {
    case PolarErrors.OFF:
      return "This server does not fetch Polar runs.";
    case PolarErrors.CONSENT:
      return "Read what connecting Polar means first.";
    case PolarErrors.CONNECTED:
      return "Polar is connected already.";
    case PolarErrors.NOT_CONNECTED:
      return "Polar is no longer connected.";
    case PolarErrors.TOO_SOON:
      return "Polar was checked a moment ago. Try again in a few minutes.";
    case PolarErrors.NO_ACTIVITY:
      return "This exercise can no longer be imported.";
    case PolarErrors.TOO_OLD:
      return "This run ended more than 7 days ago, so it can't claim land.";
    case PolarErrors.NOT_IMPORTABLE:
      return "This exercise holds no run that can be imported.";
    case PolarErrors.FAILED:
      return "Polar did not answer. Try again later.";
    case PolarErrors.BUSY:
      return "Polar is being checked for you. Try again in a moment.";
    case "unavailable":
      return "The server is restarting. Try again in a moment.";
    default:
      return e.status >= 500 ? "No connection. Try again later." : "That did not work. Try again in a moment.";
  }
}

/**
 * When to ask for the state again (ms from [nowMs]), or null for not by itself: while a check runs after [polls] asks
 * back off as for Garmin; else shortly after the next check the server planned.
 */
export function polarPollDelay(s: PolarStateDto, polls: number, nowMs: number = Date.now()): number | null {
  if (s.checking) return GARMIN_POLL_MS[Math.min(polls, GARMIN_POLL_MS.length - 1)]!;
  if (!s.offered || !s.connected || s.nextCheckMs == null || polarStopped(s)) return null;
  // Long overdue: the server has not got to it, asking on and on would not help
  if (nowMs - s.nextCheckMs > 2 * 60_000) return null;
  return Math.max(GARMIN_POLL_MS[GARMIN_POLL_MS.length - 1]!, s.nextCheckMs - nowMs + 5_000);
}

const RETURNS: readonly string[] = Object.values(PolarReturn);

/**
 * How coming back from Polar's page went, from the address' hash (`#polar=connected`), or null when the address is
 * no return from Polar. A value this app does not know reads as failed.
 */
export function polarReturnOf(hash: string): string | null {
  const raw = new URLSearchParams(hash.replace(/^#/, "")).get("polar");
  if (raw === null) return null;
  return RETURNS.includes(raw) ? raw : PolarReturn.FAILED;
}

/** The return from Polar of the address the app was opened at, taken out of the address (reloading shows nothing). */
export function takePolarReturn(): string | null {
  const value = polarReturnOf(location.hash);
  if (value === null) return null;
  try {
    history.replaceState(history.state, "", location.pathname + location.search);
  } catch {
    // The address keeps it: shown once more on a reload, harmless
  }
  return value;
}

/** What coming back from Polar's page says, as a toast in the app. */
export function polarReturnText(value: string): string {
  switch (value) {
    case PolarReturn.CONNECTED:
      return "Polar is connected. New runs come in by themselves.";
    case PolarReturn.DENIED:
      return "Polar is not connected: you did not allow it.";
    case PolarReturn.EXPIRED:
      return "Polar is not connected: that took too long. Try again.";
    case PolarReturn.CONSENTS:
      return "Polar is not connected: accept Polar's consents in Polar Flow, then try again.";
    default:
      return "Polar could not be connected. Try again later.";
  }
}
