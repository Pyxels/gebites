// The season recap and the new month's card: when each shows by itself, and how their numbers read (the app's
// SeasonRecap.kt). Pure.
import {
  FINAL_AFTER_MS,
  formatHa,
  formatMonth,
  formatPart,
  formatPoints,
  formatShortDay,
  parseSeason,
  previousSeason,
  seasonEndMs,
  seasonKey,
  seasonOf,
  seasonStartMs,
} from "./format";
import type { AgingStepDto, BreakdownDto } from "./types";

const DAY_MS = 86_400_000;
const MINUS = "−";

/** Whether [season] ("2026-11") comes after the season remembered as [seen] (none or unreadable: none seen). */
export function isAfterSeen(season: string, seen: string | null): boolean {
  if (seen === null || parseSeason(seen) === null) return true;
  return season > seen;
}

/** Last month at [nowMs] once it is final and its recap did not open here yet ([seen]), else null. */
export function recapDue(nowMs: number, seen: string | null): string | null {
  const last = previousSeason(seasonOf(nowMs));
  if (nowMs < seasonEndMs(last) + FINAL_AFTER_MS) return null;
  const key = seasonKey(last);
  return isAfterSeen(key, seen) ? key : null;
}

/** Last month at [nowMs] while it is provisional and its new month's card was not put away here ([seen]), else null. */
export function monthStartDue(nowMs: number, seen: string | null): string | null {
  const last = previousSeason(seasonOf(nowMs));
  if (nowMs >= seasonEndMs(last) + FINAL_AFTER_MS) return null;
  const key = seasonKey(last);
  return isAfterSeen(key, seen) ? key : null;
}

/**
 * Whether I joined before the season of [view] (a recap or a new month's card) ended, so it is mine to see by itself.
 * A server that leaves the key out (as it once did when it was true) means yes.
 */
export function existed(view: { existed?: boolean }): boolean {
  return view.existed !== false;
}

/** The new month's card to show: [start] while it is of the season [due] ([monthStartDue]) and I was in it. */
export function shownMonthStart<T extends { season: string; existed?: boolean }>(
  start: T | null | undefined,
  due: string | null,
): T | null {
  return start && due && start.season === due && existed(start) ? start : null;
}

/** What the new month's card says first ("January" the month begun); that my land stays mine only when I hold some. */
export function monthStartText(month: string, holdsLand: boolean): string {
  return holdsLand
    ? `Everyone starts at 0 points again. Your land stays yours and starts scoring for ${month} right away.`
    : `Everyone starts at 0 points again. The land stays where it is and starts scoring for ${month} right away.`;
}

/** "January is 2 days old" (the month of [nowMs], whole days since it began). */
export function monthAge(nowMs: number): string {
  const s = seasonOf(nowMs);
  const days = Math.floor((nowMs - seasonStartMs(s)) / DAY_MS);
  if (days < 1) return `${formatMonth(s)} has just begun`;
  return `${formatMonth(s)} is ${days} ${days === 1 ? "day" : "days"} old`;
}

/**
 * The next aging step of my land as the recap and the new month's card say it: "Your 12.4 ha ages to 75 % on Jan 9."
 * and what to do about it.
 */
export function agingLine(step: AgingStepDto, nowMs: number, timeZone?: string): { lead: string; rest: string } {
  return {
    lead: `Your ${formatHa(step.m2)} ha ages to ${step.percent} % on ${formatShortDay(step.atMs, nowMs, timeZone)}.`,
    rest:
      step.percent === 75
        ? "Run a loop around it again to keep it at full points."
        : "Run a loop around it again to bring it back to full points.",
  };
}

/** A part of "Where your points came from": its share in the bar and its chip. */
export interface RecapPart {
  kind: "land" | "landmarks" | "group" | "steal";
  tenths: number;
  text: string;
}

/**
 * The parts of my points (the standings' breakdown as shown, [rowTenths] the score): land always, then the landmarks,
 * the group and the steal bonus when they show more than 0, each with its chip ("Land 21,976", "+476 landmarks");
 * [aging] is what aging cost ("−34 aged"), null when it cost nothing shown.
 */
export function recapParts(b: BreakdownDto, rowTenths: number): { parts: RecapPart[]; aging: string | null } {
  const part = (t: number) => formatPart(t, rowTenths);
  const shows = (t: number) => part(t) !== part(0);
  const parts: RecapPart[] = [{ kind: "land", tenths: b.landTenths, text: `Land ${part(b.landTenths)}` }];
  if (shows(b.landmarksTenths))
    parts.push({ kind: "landmarks", tenths: b.landmarksTenths, text: `+${part(b.landmarksTenths)} landmarks` });
  if (shows(b.groupBonusTenths))
    parts.push({ kind: "group", tenths: b.groupBonusTenths, text: `+${part(b.groupBonusTenths)} group` });
  if (shows(b.stealBonusTenths))
    parts.push({ kind: "steal", tenths: b.stealBonusTenths, text: `+${part(b.stealBonusTenths)} steal` });
  return { parts, aging: shows(b.agingCostTenths) ? `${MINUS}${part(b.agingCostTenths)} aged` : null };
}

/** "Ann won December with 22,562 points" ("You won" for me). */
export function winnerLine(name: string, isMe: boolean, seasonKeyText: string, tenths: number): string {
  const s = parseSeason(seasonKeyText);
  const month = s ? formatMonth(s) : seasonKeyText;
  const points = tenths === 10 ? "1 point" : `${formatPoints(tenths)} points`;
  return `${isMe ? "You" : name} won ${month} with ${points}`;
}
