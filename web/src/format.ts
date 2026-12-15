// How numbers, dates and names read, as the app writes them (app/src/main/kotlin/de/gebites/app/ui/Format.kt and
// Owners.kt). English with a 24-hour clock; moments in the device's time zone like the app, seasons in German time
// (Europe/Berlin, rule 6).

const M2_PER_HA = 10_000;

/** Below this many points the score shows one decimal (`DECIMAL_POINTS_BELOW` in core's Scoring.kt). */
export const DECIMAL_POINTS_BELOW = 10;

const fixed = (v: number, digits: number) => v.toFixed(digits);

/** Hectares: two decimals below 10 ha ("0.42"), one below 100 ("12.4"), none above ("186"). */
export function formatHa(m2: number): string {
  const ha = m2 / M2_PER_HA;
  if (ha < 10) return fixed(ha, 2);
  if (ha < 100) return fixed(ha, 1);
  return fixed(ha, 0);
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
 * separators ("1,284").
 */
export function formatPoints(tenths: number): string {
  const t = Math.floor(tenths);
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

/** Whole points for the narrow strip: as [formatWholePoints] below 10,000, else floored to 0.1k ("12.3k") or 0.1M. */
export function formatPointsCompact(points: number): string {
  const p = Math.floor(points);
  if (p < 10_000) return formatWholePoints(p);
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

/** A moment, for example "Dec 5, 18:30"; outside the year of [nowMs] "Dec 5, 2025, 18:30". */
export function formatRunTime(ms: number, nowMs: number = Date.now(), timeZone?: string): string {
  const at = partsOf(ms, timeZone);
  const year = at.year === partsOf(nowMs, timeZone).year ? "" : `, ${at.year}`;
  return `${shortMonth(at.month)} ${at.day}${year}, ${pad2(at.hour)}:${pad2(at.minute)}`;
}

/** A day in lists, for example "Dec 6"; outside the year of [nowMs] "Dec 6, 2025". */
export function formatShortDay(ms: number, nowMs: number = Date.now(), timeZone?: string): string {
  const at = partsOf(ms, timeZone);
  const year = at.year === partsOf(nowMs, timeZone).year ? "" : `, ${at.year}`;
  return `${shortMonth(at.month)} ${at.day}${year}`;
}

/** A day for headers, for example "Sun, Dec 6, 2026". */
export function formatDay(ms: number, timeZone?: string): string {
  const at = partsOf(ms, timeZone);
  return `${at.weekday}, ${shortMonth(at.month)} ${at.day}, ${at.year}`;
}

/** A day and time, for example "Sun, Jan 3, 00:00". */
export function formatDayTime(ms: number, timeZone?: string): string {
  const at = partsOf(ms, timeZone);
  return `${at.weekday}, ${shortMonth(at.month)} ${at.day}, ${pad2(at.hour)}:${pad2(at.minute)}`;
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

/** "Ends in 3 days" / "Ends today": the days from today to the season's last day, in German time. */
export function seasonEndsIn(s: Season, nowMs: number): string {
  const today = partsOf(nowMs, BERLIN);
  const lastDay = new Date(Date.UTC(s.year, s.month, 0)).getUTCDate();
  const days = (Date.UTC(s.year, s.month - 1, lastDay) - Date.UTC(today.year, today.month - 1, today.day)) / DAY_MS;
  if (days <= 0) return "Ends today";
  return days === 1 ? "Ends in 1 day" : `Ends in ${days} days`;
}

const HOUR_MS = 3_600_000;

/** "4 days left", "5 hours left": whole days from a day on, else whole hours (at least 1), rounded up. */
export function timeLeft(expiresAtMs: number, nowMs: number): string {
  const left = Math.max(0, expiresAtMs - nowMs);
  if (left >= DAY_MS) {
    const days = Math.ceil(left / DAY_MS);
    return days === 1 ? "1 day left" : `${days} days left`;
  }
  const hours = Math.max(1, Math.ceil(left / HOUR_MS));
  return hours === 1 ? "1 hour left" : `${hours} hours left`;
}

/** "1 of 2 approvals" */
export function approvals(yes: number, needed: number): string {
  return `${yes} of ${needed} ${needed === 1 ? "approval" : "approvals"}`;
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
 * Aging as a chip: "−25 % aged" (the land earns 75 %) with the next step, "−50 % from Feb 5"; at the floor of 10 %
 * no next step. Fresh land shows no chip, only its first step in grey ("−25 % from Feb 5"). Null when the server sends
 * no aging (an older one).
 */
export function agingEffect(f: AgingFacts, nowMs: number = Date.now(), timeZone?: string): Effect | null {
  if (f.agingPercent == null) return null;
  const next =
    f.nextAgingPercent != null && f.nextAgingAtMs != null
      ? `${MINUS}${100 - f.nextAgingPercent} % from ${formatShortDay(f.nextAgingAtMs, nowMs, timeZone)}`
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
 * Where a run of mine came from, as My runs and its detail say it: "Imported from Polar" or "Imported from Garmin"
 * for a run the server fetched ([source]), else "Imported" or "Recorded".
 */
export function runSourceText(imported: boolean | undefined, source?: string): string {
  if (source === "polar") return "Imported from Polar";
  if (source === "garmin") return "Imported from Garmin";
  return imported ? "Imported" : "Recorded";
}
