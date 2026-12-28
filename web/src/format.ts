// How numbers, dates and names read, as the app writes them (app/src/main/kotlin/de/gebites/app/ui/Format.kt and
// Owners.kt). English with a 24-hour clock; moments in the device's time zone like the app, seasons in German time
// (Europe/Berlin, rule 6).

const M2_PER_HA = 10_000;

/** Below this many points the score shows one decimal (`DECIMAL_POINTS_BELOW` in core's Scoring.kt). */
export const DECIMAL_POINTS_BELOW = 10;

const fixed = (v: number, digits: number) => v.toFixed(digits);

/**
 * Hectares: two decimals below 10 ha ("0.42"), one below 100 ("12.4"), none above with thousands separators ("1,003");
 * none at all ("0") for no land.
 */
export function formatHa(m2: number): string {
  const ha = m2 / M2_PER_HA;
  if (ha < 0.005) return "0";
  if (ha < 10) return fixed(ha, 2);
  if (ha < 100) return fixed(ha, 1);
  return Math.round(ha).toLocaleString("en-US");
}

/** Kilometres with two decimals, for example "3.27". */
export function formatKm(metres: number): string {
  return fixed(metres / 1000, 2);
}

/** Elapsed time as "m:ss" below an hour, else "h:mm:ss". */
export function formatDuration(ms: number): string {
  const total = Math.floor(Math.max(0, ms) / 1000);
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  const pad = (n: number) => String(n).padStart(2, "0");
  return h > 0 ? `${h}:${pad(m)}:${pad(s)}` : `${m}:${pad(s)}`;
}

/**
 * Points from tenths (core's `shownTenths`): one decimal below 10 points ("0.3", "9.9"), else whole with thousands
 * separators ("1,284"); no points at all are "0".
 */
export function formatPoints(tenths: number): string {
  const t = Math.floor(tenths);
  if (t <= 0) return "0";
  if (t < DECIMAL_POINTS_BELOW * 10) return `${Math.floor(t / 10)}.${t % 10}`;
  return Math.floor(t / 10).toLocaleString("en-US");
}

/**
 * Whole points as the server's standings carry them (`StandingDto.points`, floored): "0", "7", "1,284". The tenths
 * below 10 points are not on the wire, so no decimal shows.
 */
export function formatWholePoints(points: number): string {
  return Math.floor(points).toLocaleString("en-US");
}

/** A standings row's score as the app shows it: one decimal below 10 points when the server sends tenths. */
export function formatRowPoints(row: { points: number; shownTenths?: number }): string {
  return row.shownTenths == null ? formatWholePoints(row.points) : formatPoints(row.shownTenths);
}

/** Whether a row has points as shown: a row without has no rank (rule 5), its badge shows a dash. */
export function hasPoints(row: { points: number; shownTenths?: number }): boolean {
  return (row.shownTenths ?? Math.floor(row.points) * 10) > 0;
}

/** A row's rank as its badge shows it: a dash for a row without points. */
export function rankText(row: { rank: number; points: number; shownTenths?: number }): string {
  return hasPoints(row) ? String(row.rank) : "–";
}

/** A row's points in tenths as they are shown: one decimal below 10 points, whole points above. */
function visibleTenths(row: { points: number; shownTenths?: number }): number {
  const t = row.shownTenths ?? Math.floor(row.points) * 10;
  return t < DECIMAL_POINTS_BELOW * 10 ? t : Math.floor(t / 10) * 10;
}

/**
 * How far [meId] is from the next rank, over the score in the map's header: "21 behind Lena", "6 ahead of Tom" on
 * rank 1, "level with Mia" when both show the same points. The difference is that of the points shown.
 */
export function gapText(
  rows: { playerId: string; name: string; points: number; shownTenths?: number }[],
  meId: string,
): string {
  const at = rows.findIndex((r) => r.playerId === meId);
  const mine = rows[at];
  if (!mine || !hasPoints(mine)) return "No points yet";
  const other = at > 0 ? rows[at - 1]! : rows[1];
  if (!other || !hasPoints(other)) return "In the lead";
  const gap = Math.abs(visibleTenths(other) - visibleTenths(mine));
  if (gap === 0) return `level with ${other.name}`;
  // Whole points apart need no decimal, however close
  const points = gap % 10 === 0 ? formatPointsCompact(gap / 10) : formatPoints(gap);
  return at > 0 ? `${points} behind ${other.name}` : `${points} ahead of ${other.name}`;
}

/** The two others in the map's header: the best two of [rows] besides [meId], as they are ranked. */
export function rivalsOf<T extends { playerId: string }>(rows: T[], meId: string): T[] {
  return rows.filter((r) => r.playerId !== meId).slice(0, 2);
}

/**
 * A standings row's land column: [hectares] ("1,003 ha"; null without land, shown as "–") and the landmarks held as
 * their bonus in hectares ([landmarkHa], 20 per landmark; null without one), with how it is read out.
 */
export function landColumn(row: { areaM2: number; bonusM2?: number }): {
  hectares: string | null;
  landmarkHa: number | null;
  spoken: string;
} {
  const ha = formatHa(row.areaM2);
  const hectares = ha === "0" ? null : `${ha} ha`;
  const bonus = Math.round((row.bonusM2 ?? 0) / M2_PER_HA);
  const landmarkHa = bonus > 0 ? bonus : null;
  const spoken =
    hectares === null ? "No land" : landmarkHa === null ? hectares : `${hectares} plus ${landmarkHa} ha from landmarks`;
  return { hectares, landmarkHa, spoken };
}

/**
 * Whether a tap on a row's strip card opens that player's view on the map (my own card: "show my land"); a player
 * without land has nothing to frame, so their card opens the standings instead.
 */
export function stripOpensPlayer(row: { areaM2: number }): boolean {
  return formatHa(row.areaM2) !== "0";
}

/** Whole points for the map's header: in full below 100,000 ("22,562"), else floored to 0.1k ("123.4k") or 0.1M. */
export function formatPointsCompact(points: number): string {
  const p = Math.floor(points);
  if (p < 100_000) return formatWholePoints(p);
  const [unit, suffix] = p < 1_000_000 ? [1_000, "k"] : [1_000_000, "M"];
  const tenths = Math.floor(p / (unit / 10));
  return `${Math.floor(tenths / 10)}.${tenths % 10}${suffix}`;
}

const MONTHS = [
  "January",
  "February",
  "March",
  "April",
  "May",
  "June",
  "July",
  "August",
  "September",
  "October",
  "November",
  "December",
];

interface Parts {
  year: number;
  month: number;
  day: number;
  hour: number;
  minute: number;
  second: number;
  weekday: string;
}

const partFormats = new Map<string, Intl.DateTimeFormat>();

/** The calendar parts of [ms] in [timeZone] (undefined: the device's). */
function partsOf(ms: number, timeZone?: string): Parts {
  const key = timeZone ?? "";
  let f = partFormats.get(key);
  if (!f) {
    f = new Intl.DateTimeFormat("en-US", {
      timeZone,
      year: "numeric",
      month: "numeric",
      day: "numeric",
      hour: "numeric",
      minute: "numeric",
      second: "numeric",
      weekday: "short",
      hourCycle: "h23",
    });
    partFormats.set(key, f);
  }
  const p: Record<string, string> = {};
  for (const part of f.formatToParts(new Date(ms))) p[part.type] = part.value;
  return {
    year: Number(p.year),
    month: Number(p.month),
    day: Number(p.day),
    hour: Number(p.hour) % 24,
    minute: Number(p.minute),
    second: Number(p.second),
    weekday: p.weekday ?? "",
  };
}

const pad2 = (n: number) => String(n).padStart(2, "0");
const shortMonth = (m: number) => MONTHS[m - 1]!.slice(0, 3);

/** About eleven months: a moment closer than this to now goes without its year. */
const YEARLESS_MS = 334 * 86_400_000;

/** ", 2025" for a moment more than about eleven months from [nowMs] (before or after), else "". */
function yearOf(ms: number, at: Parts, nowMs: number): string {
  return Math.abs(ms - nowMs) < YEARLESS_MS ? "" : `, ${at.year}`;
}

/** A moment, for example "Dec 5, 18:30"; more than about eleven months from [nowMs] "Dec 5, 2025, 18:30". */
export function formatRunTime(ms: number, nowMs: number = Date.now(), timeZone?: string): string {
  const at = partsOf(ms, timeZone);
  return `${shortMonth(at.month)} ${at.day}${yearOf(ms, at, nowMs)}, ${pad2(at.hour)}:${pad2(at.minute)}`;
}

/** A day in lists, for example "Dec 6"; more than about eleven months from [nowMs] "Dec 6, 2025". */
export function formatShortDay(ms: number, nowMs: number = Date.now(), timeZone?: string): string {
  const at = partsOf(ms, timeZone);
  return `${shortMonth(at.month)} ${at.day}${yearOf(ms, at, nowMs)}`;
}

/** "Tue" */
export const formatWeekday = (ms: number, timeZone?: string): string => partsOf(ms, timeZone).weekday;

/** A day for headers, for example "Sun, Dec 6, 2026". */
export function formatDay(ms: number, timeZone?: string): string {
  const at = partsOf(ms, timeZone);
  return `${at.weekday}, ${shortMonth(at.month)} ${at.day}, ${at.year}`;
}

/**
 * A run's day and times in one line, for example "Mon, Dec 7 · 13:36–13:47"; more than about eleven months from
 * [nowMs] "Mon, Dec 7, 2025 · 13:36–13:47".
 */
export function formatRunSpan(startMs: number, endMs: number, nowMs: number = Date.now(), timeZone?: string): string {
  const at = partsOf(startMs, timeZone);
  const day = `${at.weekday}, ${shortMonth(at.month)} ${at.day}${yearOf(startMs, at, nowMs)}`;
  return `${day} · ${formatClock(startMs, timeZone)}–${formatClock(endMs, timeZone)}`;
}

/**
 * Time left until [untilMs]: from an hour on in whole hours, rounded (at least 1), else in minutes rounded up (at least
 * 1); short "33 h", "45 min" or long "33 hours", "1 minute".
 */
export function formatTimeLeft(untilMs: number, nowMs: number, long = false): string {
  const left = Math.max(0, untilMs - nowMs);
  const unit = (n: number, short: string, word: string) =>
    long ? `${n} ${word}${n === 1 ? "" : "s"}` : `${n} ${short}`;
  if (left >= 3_600_000) return unit(Math.max(1, Math.round(left / 3_600_000)), "h", "hour");
  return unit(Math.max(1, Math.ceil(left / 60_000)), "min", "minute");
}

/** "Jan 3": the day (in German time) a season became final at [finalAtMs]. */
export function formatFinalDay(finalAtMs: number, nowMs: number = Date.now()): string {
  return formatShortDay(finalAtMs, nowMs, BERLIN);
}

/** "1st", "2nd", "3rd", "4th", "11th", "21st". */
export function ordinal(n: number): string {
  const tens = n % 100;
  if (tens >= 11 && tens <= 13) return `${n}th`;
  return `${n}${["th", "st", "nd", "rd"][n % 10] ?? "th"}`;
}

const DAY_MS = 86_400_000;

// Seasons: a month in German time, keyed "2026-12" as the server's StandingsDto.season

const BERLIN = "Europe/Berlin";

/** How far Berlin's wall clock is ahead of UTC at [utcMs]. */
function berlinOffsetMs(utcMs: number): number {
  const p = partsOf(utcMs, BERLIN);
  const wall = Date.UTC(p.year, p.month - 1, p.day, p.hour, p.minute, p.second);
  return wall - Math.floor(utcMs / 1000) * 1000;
}

/** The moment Berlin's clock shows midnight starting day [day] of [month] (1-based) in [year]. */
function berlinMidnight(year: number, month: number, day = 1): number {
  const wall = Date.UTC(year, month - 1, day);
  const first = wall - berlinOffsetMs(wall);
  return wall - berlinOffsetMs(first);
}

export interface Season {
  year: number;
  /** 1 to 12 */
  month: number;
}

export function parseSeason(key: string): Season | null {
  const m = /^(\d{4})-(\d{2})$/.exec(key);
  if (!m) return null;
  const month = Number(m[2]);
  return month >= 1 && month <= 12 ? { year: Number(m[1]), month } : null;
}

export function seasonKey(s: Season): string {
  return `${s.year}-${pad2(s.month)}`;
}

/** The season [ms] falls in. */
export function seasonOf(ms: number): Season {
  const p = partsOf(ms, BERLIN);
  return { year: p.year, month: p.month };
}

export function previousSeason(s: Season): Season {
  return s.month === 1 ? { year: s.year - 1, month: 12 } : { year: s.year, month: s.month - 1 };
}

export function nextSeason(s: Season): Season {
  return s.month === 12 ? { year: s.year + 1, month: 1 } : { year: s.year, month: s.month + 1 };
}

export function seasonStartMs(s: Season): number {
  return berlinMidnight(s.year, s.month);
}

export function seasonEndMs(s: Season): number {
  return seasonStartMs(nextSeason(s));
}

/** A season is final 48 hours after its end (rule 6). */
export const FINAL_AFTER_MS = 48 * 60 * 60 * 1000;

/** "December" */
export function formatMonth(s: Season): string {
  return MONTHS[s.month - 1]!;
}

/** "December 2026" */
export function formatSeason(s: Season): string {
  return `${formatMonth(s)} ${s.year}`;
}

/** The days from today to the season's last day, in German time: 0 on the last day. */
export function seasonDaysLeft(s: Season, nowMs: number): number {
  const today = partsOf(nowMs, BERLIN);
  const lastDay = new Date(Date.UTC(s.year, s.month, 0)).getUTCDate();
  const days = (Date.UTC(s.year, s.month - 1, lastDay) - Date.UTC(today.year, today.month - 1, today.day)) / DAY_MS;
  return Math.max(0, days);
}

/** The leaderboard's chip beside the month: "24 d left", "Last day". */
export function seasonDaysChip(s: Season, nowMs: number): string {
  const days = seasonDaysLeft(s, nowMs);
  return days <= 0 ? "Last day" : `${days} d left`;
}

/** The days left spoken: "24 days left", "1 day left", "last day". */
export function seasonDaysSpoken(s: Season, nowMs: number): string {
  const days = seasonDaysLeft(s, nowMs);
  return days <= 0 ? "last day" : days === 1 ? "1 day left" : `${days} days left`;
}

const HOUR_MS = 3_600_000;

/** "4 d left", "5 h left": whole days from a day on, else whole hours (at least 1), rounded up. */
export function timeLeft(expiresAtMs: number, nowMs: number): string {
  const left = Math.max(0, expiresAtMs - nowMs);
  if (left >= DAY_MS) return `${Math.ceil(left / DAY_MS)} d left`;
  return `${Math.max(1, Math.ceil(left / HOUR_MS))} h left`;
}

/** "1 of 2 approvals" */
export function approvals(yes: number, needed: number): string {
  return `${yes} of ${needed} ${needed === 1 ? "approval" : "approvals"}`;
}

/** "1 of 2 rejections". */
export function rejections(no: number, needed: number): string {
  return `${no} of ${needed} ${needed === 1 ? "rejection" : "rejections"}`;
}

const segmenter = typeof Intl.Segmenter === "function" ? new Intl.Segmenter("en", { granularity: "grapheme" }) : null;

/** The first character of [name] as the eye sees it (a whole emoji or accented letter), upper case; "" for none. */
export function initialOf(name: string): string {
  const text = name.trim();
  if (!text) return "";
  const first = segmenter ? (segmenter.segment(text)[Symbol.iterator]().next().value?.segment ?? "") : [...text][0]!;
  return first.toUpperCase();
}

/** Who uses a colour, as short as a chip holds: "A", "AB", else the first and how many more ("A+2"). */
export function chipInitials(names: string[]): string {
  const initials = names.map(initialOf).filter((s) => s);
  return initials.length <= 2 ? initials.join("") : `${initials[0]}+${initials.length - 1}`;
}

/** "Ann", "Ann and Bob", "Ann, Bob and Cat". */
export function joinNames(names: string[]): string {
  if (names.length <= 1) return names[0] ?? "";
  return `${names.slice(0, -1).join(", ")} and ${names[names.length - 1]}`;
}

/** A distance: "91 m" below a kilometre, else "1.27 km". */
export function formatDistance(metres: number): string {
  const m = Math.round(metres);
  return m < 1000 ? `${m} m` : `${formatKm(metres)} km`;
}

/** A pace, "5:42 /km". */
export function formatPace(msPerKm: number): string {
  const total = Math.floor((Math.max(0, msPerKm) + 500) / 1000);
  return `${Math.floor(total / 60)}:${pad2(total % 60)} /km`;
}

/** A time of day, "18:42". */
export function formatClock(ms: number, timeZone?: string): string {
  const at = partsOf(ms, timeZone);
  return `${pad2(at.hour)}:${pad2(at.minute)}`;
}

/** "Dec 6, 18:42", without a year: the graph's crosshair. */
export function formatDayClock(ms: number, timeZone?: string): string {
  const at = partsOf(ms, timeZone);
  return `${shortMonth(at.month)} ${at.day}, ${pad2(at.hour)}:${pad2(at.minute)}`;
}

/** A hold that ended within this of its start shows times on both ends, even across midnight. */
const SHORT_HOLD_MS = DAY_MS;

/**
 * When an owner held land (the app's formatHoldRange): "Nov 4 – Dec 4"; within a day "Dec 6, 20:32 – 20:47", or
 * "Dec 6, 23:50 – Dec 7, 00:10" across midnight; within one minute "Dec 6, 20:47"; still held ([untilMs] null)
 * "since Dec 4". Days carry their year when the two ends differ in year or one is not in the year of [nowMs].
 */
export function formatHoldRange(fromMs: number, untilMs: number | null, nowMs: number, timeZone?: string): string {
  const from = partsOf(fromMs, timeZone);
  const until = untilMs == null ? null : partsOf(untilMs, timeZone);
  const year = partsOf(nowMs, timeZone).year;
  const withYear = from.year !== year || (until !== null && until.year !== from.year);
  const day = (p: Parts) => `${shortMonth(p.month)} ${p.day}${withYear ? `, ${p.year}` : ""}`;
  const clock = (p: Parts) => `${pad2(p.hour)}:${pad2(p.minute)}`;
  const fromDay = day(from);
  if (until === null || untilMs == null) return `since ${fromDay}`;
  const untilDay = day(until);
  if (fromDay === untilDay && clock(from) === clock(until)) return `${fromDay}, ${clock(from)}`;
  if (fromDay === untilDay) return `${fromDay}, ${clock(from)} – ${clock(until)}`;
  if (untilMs - fromMs < SHORT_HOLD_MS) return `${fromDay}, ${clock(from)} – ${untilDay}, ${clock(until)}`;
  return `${fromDay} – ${untilDay}`;
}

const POINTS_EPSILON = 1e-6;

/** Exact points as shown, in tenths (core's `shownTenths`): one decimal below 10 points. */
export function shownTenths(exact: number): number {
  const whole = Math.floor(exact + POINTS_EPSILON);
  return whole < DECIMAL_POINTS_BELOW ? Math.floor(exact * 10 + POINTS_EPSILON) : whole * 10;
}

// Aging and bonuses (rules 30 to 32)

const MINUS = "−";

/** Exact points as a bonus reads: one decimal below 10 points ("+0.4"), whole above ("+12"), as the score shows. */
export function formatBonusPoints(exact: number): string {
  return `+${formatPoints(shownTenths(Math.max(0, exact)))}`;
}

/** What the land of a story earns and when the next step starts. */
export interface AgingFacts {
  agingPercent?: number;
  agingSinceMs?: number;
  nextAgingPercent?: number;
  nextAgingAtMs?: number;
}

/**
 * An effect (aging or a bonus) as a chip (Look, "Effects"): its [text] such as "−25 % aged" or "+12 steal", green
 * for a bonus and amber for aging, and its [detail] in small grey text after it. Without [text] only the detail shows.
 */
export interface Effect {
  kind: "bonus" | "aging";
  text?: string;
  detail?: string;
}

/**
 * Aging as a chip: "−25 % aged" (the land earns 75 %) with the next step, "−50 % on Feb 5"; at the floor of 10 %
 * no next step. Fresh land shows no chip, only its first step in grey ("−25 % on Feb 5"). Null when the server sends
 * no aging (an older one).
 */
export function agingEffect(f: AgingFacts, nowMs: number = Date.now(), timeZone?: string): Effect | null {
  if (f.agingPercent == null) return null;
  const next =
    f.nextAgingPercent != null && f.nextAgingAtMs != null
      ? `${MINUS}${100 - f.nextAgingPercent} % on ${formatShortDay(f.nextAgingAtMs, nowMs, timeZone)}`
      : undefined;
  if (f.agingPercent >= 100) return next ? { kind: "aging", detail: next } : null;
  const effect: Effect = { kind: "aging", text: `${MINUS}${100 - f.agingPercent} % aged` };
  if (next) effect.detail = next;
  return effect;
}

/** The group bonus as a chip: "+10 % group" with "3 runners"; null for solo land (no bonus). */
export function groupEffect(percent: number | undefined, runners: number | undefined): Effect | null {
  if (!percent) return null;
  return { kind: "bonus", text: `+${percent} % group`, detail: `${runners ?? 2} runners` };
}

/** The steal bonus as a chip, "+12 steal", on the land story and a run's summary and detail; null when none was paid. */
export function stealEffect(points: number | undefined): Effect | null {
  if (!points || points <= 0) return null;
  return { kind: "bonus", text: `${formatBonusPoints(points)} steal` };
}

/** Tenths of a breakdown part as shown next to a score of [rowTenths]: one decimal below 10 points, else whole. */
export function formatPart(tenths: number, rowTenths: number): string {
  const t = Math.max(0, Math.floor(tenths));
  if (rowTenths < DECIMAL_POINTS_BELOW * 10) return `${Math.floor(t / 10)}.${t % 10}`;
  return Math.floor(t / 10).toLocaleString("en-US");
}

/**
 * A line of a folded open standings row: "Land" "120" "−34 aged". A [bonus] line's points show in the bonus green;
 * the [note] (what aging cost) in the aging amber.
 */
export interface BreakdownLine {
  label: string;
  points: string;
  bonus?: boolean;
  note?: string;
}

/** The parts of a breakdown, as the server shows them (`…Tenths`; they add up to the row's score). */
export interface BreakdownTenths {
  landTenths: number;
  agingCostTenths: number;
  groupBonusTenths: number;
  stealBonusTenths: number;
  landmarksTenths: number;
}

/**
 * Where a row's points come from (Leaderboard, folded open): land always, with what aging cost next to it when it
 * cost anything ("Land 120 · −34 aged"), then the group bonus, the steal bonus and landmarks when they show more
 * than 0. [rowTenths] is the row's score as shown, which they add up to.
 */
export function breakdownLines(b: BreakdownTenths, rowTenths: number): BreakdownLine[] {
  const part = (t: number) => formatPart(t, rowTenths);
  const shows = (t: number) => part(t) !== part(0);
  const land: BreakdownLine = { label: "Land", points: part(b.landTenths) };
  if (shows(b.agingCostTenths)) land.note = `${MINUS}${part(b.agingCostTenths)} aged`;
  const lines = [land];
  if (shows(b.groupBonusTenths))
    lines.push({ label: "Group bonus", points: `+${part(b.groupBonusTenths)}`, bonus: true });
  if (shows(b.stealBonusTenths))
    lines.push({ label: "Steal bonus", points: `+${part(b.stealBonusTenths)}`, bonus: true });
  if (shows(b.landmarksTenths)) lines.push({ label: "Landmarks", points: part(b.landmarksTenths) });
  return lines;
}

/**
 * Where a run of mine came from, as My runs says it: "Imported from Polar" or "Imported from Garmin" for a run the
 * server fetched ([source]), else "Imported" or "Recorded".
 */
export function runSourceText(imported: boolean | undefined, source?: string): string {
  if (source === "polar") return "Imported from Polar";
  if (source === "garmin") return "Imported from Garmin";
  return imported ? "Imported" : "Recorded";
}

/**
 * Where a run of mine came from and when it was uploaded, as its detail says it in grey: "Recorded on a phone ·
 * uploaded Jan 19, 09:12", "Imported · …", "From Garmin · …", "From Polar · …".
 */
export function runSourceLine(
  imported: boolean | undefined,
  source: string | undefined,
  acceptedAtMs: number | undefined,
  nowMs: number = Date.now(),
): string {
  const from =
    source === "polar"
      ? "From Polar"
      : source === "garmin"
        ? "From Garmin"
        : imported
          ? "Imported"
          : "Recorded on a phone";
  return acceptedAtMs == null ? from : `${from} · uploaded ${formatRunTime(acceptedAtMs, nowMs)}`;
}

/** How long a run's deletion stays open after the server took it (rule 15). */
const DELETE_WINDOW_MS = 7 * DAY_MS;

/**
 * Why my run (taken at [acceptedAtMs]) can no longer be deleted, as its detail says it: its month is final or its 7
 * days are over. [deleteUntilMs] is the server's last moment (absent: worked out here). Null while it can be deleted
 * (its Delete says so) and without [acceptedAtMs].
 */
export function deletionLine(
  acceptedAtMs: number | undefined,
  deleteUntilMs: number | undefined,
  nowMs: number,
): string | null {
  if (acceptedAtMs == null) return null;
  const season = seasonOf(acceptedAtMs);
  const finalAtMs = seasonEndMs(season) + FINAL_AFTER_MS;
  const byWindow = acceptedAtMs + DELETE_WINDOW_MS;
  const until = deleteUntilMs ?? Math.min(byWindow, finalAtMs - 1);
  if (nowMs < until) return null;
  return nowMs >= finalAtMs
    ? `No longer deletable: ${formatMonth(season)} is final`
    : "No longer deletable: uploaded over 7 days ago";
}

/**
 * What "Delete the run of Jan 19?" says, in two sentences at most: where its [landM2] goes (with the loop [closed] by
 * hand), then that it cannot be undone, though an [imported] file can be imported again.
 */
export function deleteRunText(landM2: number, closed: boolean, imported: boolean): string {
  const gone =
    landM2 <= 0
      ? "It goes as if it never happened."
      : closed
        ? `Its ${formatHa(landM2)} ha go back, the loop closed by hand too, and points are counted again.`
        : `Its ${formatHa(landM2)} ha go back and points are counted again.`;
  return `${gone} ${imported ? "This can't be undone, but you can import it again." : "This can't be undone."}`;
}

/**
 * The land story's run row (the app's LandStoryCard RunLine): "Run · 4.0 ha" when its runner holds the land
 * ([byHolder], a joint holding too), else "Your run · 2.1 ha" for mine and "Bob's run · 2.1 ha" for another's; just
 * "Run", "Your run" or "Bob's run" when the land the claim took is not known.
 */
export function runRowLabel(claimer: { name: string; isMe: boolean }, byHolder: boolean, claimM2?: number): string {
  const run = byHolder ? "Run" : claimer.isMe ? "Your run" : `${claimer.name}'s run`;
  return claimM2 != null ? `${run} · ${formatHa(claimM2)} ha` : run;
}
