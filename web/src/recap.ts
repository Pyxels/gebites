// The season recap and the new month's card: when each shows by itself, and how their numbers read (the app's
// SeasonRecap.kt). Pure.
import {
  FINAL_AFTER_MS,
  formatFinalMoment,
  formatHa,
  formatMonth,
  formatPart,
  formatPoints,
  formatShortDay,
  formatTimeLeft,
  joinNames,
  nextSeason,
  ordinal,
  parseSeason,
  previousSeason,
  seasonEndMs,
  seasonKey,
  seasonOf,
  seasonStartMs,
  type Season,
} from "./format";
import type { AgingStepDto, BreakdownDto, StandingDto } from "./types";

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
    ? `A new season: everyone starts at 0 points again. Your land stays yours and scores for ${month} right away.`
    : `A new season: everyone starts at 0 points again. The land stays where it is and scores for ${month} right away.`;
}

/**
 * The new month's card about last month ([last], final at [finalAtMs]): when it is final ("December is final in 33
 * hours (Sat night, midnight)."), my place in it so far when I scored ("You are 1st with 22,562 points so far."), and
 * what can still change it.
 */
export function monthStartFinal(
  last: string,
  finalAtMs: number,
  nowMs: number,
  mine: { rank: number; tenths: number } | null,
): { lead: string; mine: string | null; rest: string } {
  return {
    lead: `${last} is final in ${formatTimeLeft(finalAtMs, nowMs, true)} (${formatFinalMoment(finalAtMs)}).`,
    mine: mine ? `You are ${ordinal(mine.rank)} with ${pointsText(mine.tenths)} so far.` : null,
    rest: "Until then, deleting a run or changing who ran together can still change the result.",
  };
}

/** The new month's card for a player with no land and no points last month: one card in place of the first card. */
export const MONTH_START_NEWCOMER =
  "Everyone starts at 0 points again, so this is a good moment to start. Run a closed loop and the land inside it is yours; every hectare scores one point per day.";

/** Whether the new month's card is the newcomer's ([MONTH_START_NEWCOMER]): no land now and no points last month. */
export function isNewcomerStart(start: { mine?: StandingDto }, holdsLand: boolean): boolean {
  return !holdsLand && !start.mine;
}

/** "22,562 points", "1 point", "0.4 points" from tenths. */
export function pointsText(tenths: number): string {
  return tenths === 10 ? "1 point" : `${formatPoints(tenths)} points`;
}

/** The month pill while last month is provisional: "December final in 33 h". */
export function provisionalPill(last: Season, nowMs: number): string {
  return `${formatMonth(last)} final in ${formatTimeLeft(seasonEndMs(last) + FINAL_AFTER_MS, nowMs)}`;
}

/** The leaderboard's note on a provisional month: until when, and what can still change it. */
export function provisionalNote(season: Season, nowMs: number): string {
  const finalAtMs = seasonEndMs(season) + FINAL_AFTER_MS;
  return `Provisional until ${formatFinalMoment(finalAtMs)} (${formatTimeLeft(finalAtMs, nowMs)} left): deleting a run or changing who ran together can still change it.`;
}

/**
 * The next aging step of my land as the recap and the new month's card say it: the first step "115 ha of your land
 * earn only 75 % from Jan 7." with "Run a loop around them again to keep full points.", a later one "… drop to 50 %
 * on Feb 6." with "… to get back to full points."
 */
export function agingLine(step: AgingStepDto, nowMs: number, timeZone?: string): { lead: string; rest: string } {
  const ha = formatHa(step.m2);
  const day = formatShortDay(step.atMs, nowMs, timeZone);
  return step.percent === 75
    ? {
        lead: `${ha} ha of your land earn only 75 % from ${day}.`,
        rest: "Run a loop around them again to keep full points.",
      }
    : {
        lead: `${ha} ha of your land drop to ${step.percent} % on ${day}.`,
        rest: "Run a loop around them again to get back to full points.",
      };
}

/** Whether the map can show the land of [step] (a server that sends its shape). */
export function agingShowable(step: AgingStepDto): boolean {
  return !!step.polygons?.length && !!step.bounds && step.bounds.length === 4;
}

/** The tenths a standings row shows. */
export const tenthsOf = (row: StandingDto) => row.shownTenths ?? Math.floor(row.points) * 10;

/**
 * The recap's first line about me, [mine] in a season of [month] with [podium] (its first three) and [scorers]
 * (0: not known): "You won December" with the lead over second place (or who it is tied with), "You finished 2nd"
 * with the gap to the first, "You finished 4th of 6" with the gap to third place. [nameOf] names a row.
 */
export function recapHeadline(
  mine: StandingDto,
  podium: StandingDto[],
  scorers: number,
  month: string,
  nameOf: (row: StandingDto) => string,
): { title: string; sub: string | null } {
  const mineTenths = tenthsOf(mine);
  const others = podium.filter((r) => r.playerId !== mine.playerId);
  if (mine.rank === 1) {
    const tied = others.filter((r) => r.rank === 1);
    if (tied.length) return { title: `You won ${month}`, sub: `Tied with ${joinNames(tied.map(nameOf))}` };
    const second = others[0];
    return {
      title: `You won ${month}`,
      sub: second ? `${pointsText(mineTenths - tenthsOf(second))} ahead of ${nameOf(second)}` : null,
    };
  }
  const first = podium[0]!;
  if (mine.rank <= 3) {
    return {
      title: `You finished ${ordinal(mine.rank)}`,
      sub: `${pointsText(tenthsOf(first) - mineTenths)} behind ${nameOf(first)}`,
    };
  }
  const third = podium[podium.length - 1]!;
  return {
    title: `You finished ${ordinal(mine.rank)}${scorers > 0 ? ` of ${scorers}` : ""}`,
    sub: `${pointsText(tenthsOf(third) - mineTenths)} behind ${nameOf(third)} on ${ordinal(third.rank)}`,
  };
}

/**
 * What the recap says to a player who did not score in it, at [nowMs]: the month now is wide open, and why; from its
 * eighth day on how many days are left.
 */
export function recapInvite(nowMs: number): { title: string; body: string } {
  const s = seasonOf(nowMs);
  const month = formatMonth(s);
  const days = Math.floor((nowMs - seasonStartMs(s)) / DAY_MS);
  const title = `${month} is wide open`;
  if (days < 7) {
    return {
      title,
      body: "Everyone started again at 0 points, and old land earns less the longer nobody runs it again. One closed loop puts you on the board.",
    };
  }
  const left = Math.round((seasonEndMs(s) - seasonStartMs(s)) / DAY_MS) - days - 1;
  const next = formatMonth(nextSeason(s));
  const lead =
    left <= 0 ? `${month} ends today.` : left === 1 ? `1 day of ${month} left.` : `${left} days of ${month} left.`;
  return {
    title,
    body: `${lead} One closed loop puts you on the board, and the land keeps scoring in ${next}.`,
  };
}

/** One column of the podium: its row and the height of its step. */
export interface PodiumPlace {
  row: StandingDto;
  step: number;
}

/** The podium's steps by rank: first, second, third and below. */
export const PODIUM_STEPS = [128, 88, 60] as const;

/**
 * The podium's three columns from its [rows] (the first three that scored): second on the left, first in the middle,
 * third on the right, a column left empty (null) when fewer scored. Steps by rank, so ties stand equally high.
 */
export function podiumColumns(rows: StandingDto[]): (PodiumPlace | null)[] {
  const place = (r: StandingDto | undefined): PodiumPlace | null =>
    r ? { row: r, step: PODIUM_STEPS[Math.min(r.rank, 3) - 1]! } : null;
  return [place(rows[1]), place(rows[0]), place(rows[2])];
}

/** The label of the runs tile: "runs that claimed land". */
export function runsLabel(runs: number): string {
  return runs === 1 ? "run that claimed land" : "runs that claimed land";
}

/** The label of the biggest loop's tile: "biggest loop · yours, Dec 10" or "biggest loop · Ann's, Dec 10". */
export function biggestLabel(name: string, isMe: boolean, day: string): string {
  return `biggest loop · ${isMe ? "yours" : `${name}'s`}, ${day}`;
}

/**
 * Who of [players] (with when they joined, absent: counted in) was in [season] without scoring in it, given the
 * [scorers]' ids: "Ann, Bob and Cat did not score in December." with me as "You" first; null when nobody.
 */
export function didNotScore(
  players: { id: string; name: string; isMe: boolean; createdAtMs?: number }[],
  scorers: ReadonlySet<string>,
  season: Season,
): string | null {
  const end = seasonEndMs(season);
  const out = players.filter((p) => !scorers.has(p.id) && (p.createdAtMs == null || p.createdAtMs < end));
  if (!out.length) return null;
  out.sort((a, b) => (a.isMe !== b.isMe ? (a.isMe ? -1 : 1) : a.name.localeCompare(b.name)));
  return `${joinNames(out.map((p) => (p.isMe ? "You" : p.name)))} did not score in ${formatMonth(season)}.`;
}

/** A folded past month: my place under the winner's row, "You: 3rd · 4,084 pts"; null when I won or did not score. */
export function foldedMine(mine: StandingDto | undefined): string | null {
  if (!mine || mine.rank === 1 || tenthsOf(mine) <= 0) return null;
  return `You: ${ordinal(mine.rank)} · ${formatPoints(tenthsOf(mine))} pts`;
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
  return `${isMe ? "You" : name} won ${month} with ${pointsText(tenths)}`;
}
