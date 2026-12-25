// The season recap and the new month's card: when each shows by itself, and how their numbers read (the app's
// SeasonRecap.kt). Pure.
import {
  FINAL_AFTER_MS,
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
import type { Owner, Owners } from "./owners";
import type { AgingStepDto, AwardDto, AwardPlaceDto, BreakdownDto, StandingDto } from "./types";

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

/** What the new month's card says first; that my land stays only when I hold some. */
export function monthStartText(holdsLand: boolean): string {
  return holdsLand
    ? "Points are back to 0. Your land stays and keeps scoring."
    : "Points are back to 0. Land stays and keeps scoring.";
}

/**
 * The new month's chip about my place in last month so far when I scored, "You 1st · 22,562" (spoken "You are 1st
 * with 22,562 points so far"). When last month is final the pill next to the season says, not the card.
 */
export function monthStartChips(mine: { rank: number; tenths: number } | null): {
  mine: string | null;
  mineSpoken: string | null;
} {
  return {
    mine: mine ? `You ${ordinal(mine.rank)} · ${formatPoints(mine.tenths)}` : null,
    mineSpoken: mine ? `You are ${ordinal(mine.rank)} with ${pointsText(mine.tenths)} so far` : null,
  };
}

/** The new month's card for a player with no land and no points last month: one card in place of the first card. */
export const MONTH_START_NEWCOMER =
  "Everyone starts at 0 points: a good moment to start. Run a closed loop and the land inside is yours.";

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

/** The leaderboard's note on a provisional month: for how long, and what can still change it. */
export function provisionalNote(season: Season, nowMs: number): string {
  const finalAtMs = seasonEndMs(season) + FINAL_AFTER_MS;
  return `Provisional for ${formatTimeLeft(finalAtMs, nowMs)}: deleting a run or a dispute can still change it.`;
}

/** The new month's aging chip: "115 ha → 75 % on Jan 7". */
export function agingChip(step: AgingStepDto, nowMs: number, timeZone?: string): string {
  return `${formatHa(step.m2)} ha → ${step.percent} % on ${formatShortDay(step.atMs, nowMs, timeZone)}`;
}

/**
 * The next aging step of my land as the recap and the new month's card say it: the first step "115 ha of your land
 * drop to 75 % on Jan 7." with "Run a loop around them again to keep full points.", a later one "… drop to 50 %
 * on Feb 6." with "… to get back to full points."
 */
export function agingLine(step: AgingStepDto, nowMs: number, timeZone?: string): { lead: string; rest: string } {
  const ha = formatHa(step.m2);
  const day = formatShortDay(step.atMs, nowMs, timeZone);
  return {
    lead: `${ha} ha of your land drop to ${step.percent} % on ${day}.`,
    rest:
      step.percent === 75
        ? "Run a loop around them again to keep full points."
        : "Run a loop around them again to get back to full points.",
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
      body: "One closed loop puts you on the board.",
    };
  }
  const left = Math.round((seasonEndMs(s) - seasonStartMs(s)) / DAY_MS) - days - 1;
  const next = formatMonth(nextSeason(s));
  const lead =
    left <= 0 ? `${month} ends today.` : left === 1 ? `1 day of ${month} left.` : `${left} days of ${month} left.`;
  return {
    title,
    body: `${lead} One loop puts you on the board; its land keeps scoring in ${next}.`,
  };
}

/** One column of the podium: its row and the height of its step. */
export interface PodiumPlace {
  row: StandingDto;
  step: number;
}

/** The podium's steps by rank: first, second, third and below. */
export const PODIUM_STEPS = [96, 64, 40] as const;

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

/** The awards this app knows (rule 42), in the order "How it works" tells them: name and what each goes to. */
export const AWARDS: Record<string, { title: string; help: string }> = {
  bite: { title: "Biggest bite", help: "The largest single claim." },
  thief: { title: "Land thief", help: "The most land taken from others." },
  explorer: { title: "Explorer", help: "The most land claimed that nobody held." },
  gardener: { title: "Gardener", help: "The most of your own land run again." },
  landmarks: { title: "Landmark keeper", help: "The most days holding landmarks, each landmark counted." },
  circle: { title: "Full circle", help: "The roundest runs for their distance, on average." },
  team: { title: "Dream team", help: "The two players with the most land run together." },
};

/** [value] of an award of [kind] with its unit: "1,208" "ha", "41" "days" for the landmark keeper, "39.1" "%" for Full circle. */
export function awardAmount(kind: string, value: number): { value: string; unit: string } {
  if (kind === "circle") return { value: value.toFixed(1), unit: "%" };
  if (kind === "landmarks") return { value: String(value), unit: value === 1 ? "day" : "days" };
  return { value: formatHa(value), unit: "ha" };
}

/** [awardAmount] as one text: "340 ha", "1 day". */
export function awardAmountText(kind: string, value: number): string {
  const a = awardAmount(kind, value);
  return `${a.value} ${a.unit}`;
}

/** With whom I won an award of [winners]: my [partners], one from each winning pair of mine, and the [others] it is tied with. */
function awardCompany(winners: Owner[][]): { partners: Owner[]; others: Owner[][] } {
  const mine = winners.filter((w) => w.some((o) => o.isMe));
  return { partners: mine.flat().filter((o) => !o.isMe), others: winners.filter((w) => !mine.includes(w)) };
}

/**
 * The line under an award of mine: whom I won it with or share it with ("with Lena", "shared with Bob and Cleo"), else
 * what it counts: "Nov 9", "most from Lena" ([from]), "new land". [winners] as [awardWinners] gives them, me first.
 */
export function myAwardDetail(
  award: AwardDto,
  winners: Owner[][],
  from: Owner | null,
  nowMs: number,
  timeZone?: string,
): string {
  const { partners, others } = awardCompany(winners);
  const parts = partners.length ? [`with ${joinNames(partners.map((o) => o.name))}`] : [];
  if (others.length) parts.push(`shared with ${winnerNames(others)}`);
  if (parts.length) return parts.join(" · ");
  switch (award.kind) {
    case "bite":
      return award.atMs == null ? "in one claim" : formatShortDay(award.atMs, nowMs, timeZone);
    case "thief":
      return from ? `most from ${from.name}` : "taken from others";
    case "explorer":
      return "new land";
    case "gardener":
      return "kept fresh";
    case "circle":
      return "of a perfect circle";
    default:
      return "holding landmarks";
  }
}

/** The [winners] of an award as shown: me first, then by name, within a pair and among those who share it. */
export function awardWinners(winners: string[][], owners: Owners): Owner[][] {
  return winners
    .map((ids) => owners.group(ids).members)
    .sort((a, b) => {
      const mine = Number(b[0]!.isMe) - Number(a[0]!.isMe);
      return mine || a[0]!.name.toLowerCase().localeCompare(b[0]!.name.toLowerCase());
    });
}

/** "Bob", "Bob and Cleo" on a tie, a pair as "You & Bob". */
export function winnerNames(winners: Owner[][]): string {
  return joinNames(winners.map((w) => w.map((o) => o.name).join(" & ")));
}

/** My best place when I won no award, as [myBestAward] says it. */
export interface BestAward {
  kind: string;
  /** "2nd Land thief" */
  title: string;
  /** "40.0 ha behind Bob" */
  behind: string;
  winners: Owner[][];
  /** The winners' value and mine, each "340 ha", and my bar's share of theirs (0 to 1). */
  best: string;
  mine: string;
  share: number;
}

/**
 * My best place [place] next to the award of its kind in [awards]; null without that award or for one not known here.
 * Mine is what the winners' value as shown leaves after the gap, so the three numbers add up.
 */
export function myBestAward(place: AwardPlaceDto, awards: AwardDto[], owners: Owners): BestAward | null {
  const known = AWARDS[place.kind];
  const award = awards.find((a) => a.kind === place.kind);
  if (!known || !award || !place.winners.length) return null;
  const best = ["landmarks", "circle"].includes(place.kind) ? award.value : shownM2(award.value);
  const mine = Math.max(0, best - place.gap);
  const winners = awardWinners(place.winners, owners);
  return {
    kind: place.kind,
    title: `${ordinal(place.rank)} ${known.title}`,
    behind: `${awardAmountText(place.kind, place.gap)} behind ${winnerNames(winners)}`,
    winners,
    // As in the list below: a value rounded up to 100 ha reads "100.0 ha" there
    best: awardAmountText(place.kind, award.value),
    mine: awardAmountText(place.kind, mine),
    share: best > 0 ? mine / best : 0,
  };
}

/** [m2] as its hectares show ([formatHa]). */
function shownM2(m2: number): number {
  return Math.round(Number(formatHa(m2).replaceAll(",", "")) * 10_000);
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

/** A folded past month: my place under the winner's row, "You: 3rd · 4,084"; null when I won or did not score. */
export function foldedMine(mine: StandingDto | undefined): string | null {
  if (!mine || mine.rank === 1 || tenthsOf(mine) <= 0) return null;
  return `You: ${ordinal(mine.rank)} · ${formatPoints(tenthsOf(mine))}`;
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
