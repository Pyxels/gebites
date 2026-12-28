// History's time, as the app's HistoryUi.kt and HistoryChanges.kt: whole minutes, the claims as marks on the slider
// (each at the minute it shows from, in order), Play's steps, the previous and next change, the claim reached by a
// move and the dots of close claims merged. Pure, for the tests.

export const MS_PER_MINUTE = 60_000;

/** Play moves this much history time per frame ([PLAY_FRAME_MS]): one day per second. */
export const PLAY_STEP_MS = 144 * MS_PER_MINUTE;
export const PLAY_FRAME_MS = 100;

export const floorMinute = (ms: number) => ms - (((ms % MS_PER_MINUTE) + MS_PER_MINUTE) % MS_PER_MINUTE);

/** Play's next time: a step on, at most to now. */
export const playStep = (atMs: number, endMs: number) => Math.min(atMs + PLAY_STEP_MS, floorMinute(endMs));

/** A claim on the slider: shown from the minute [ms]. */
export interface Mark {
  ms: number;
}

/** How many of [marks] (in order) show at [t]: those from a minute at or before it. */
export function indexAt(marks: Mark[], t: number): number {
  let lo = 0;
  let hi = marks.length;
  while (lo < hi) {
    const mid = (lo + hi) >> 1;
    if (marks[mid]!.ms <= t) lo = mid + 1;
    else hi = mid;
  }
  return lo;
}

/** Previous change: the latest minute before the minute of [atMs] a claim shows from; null when none is before. */
export function changeBefore(marks: Mark[], atMs: number): number | null {
  const i = indexAt(marks, floorMinute(atMs) - 1);
  return i === 0 ? null : marks[i - 1]!.ms;
}

/** Next change: the first minute after [atMs] a claim shows from; null when none is after. */
export function changeAfter(marks: Mark[], atMs: number): number | null {
  const i = indexAt(marks, atMs);
  return i >= marks.length ? null : marks[i]!.ms;
}

/**
 * The claim reached moving the time shown from [fromMs] to [toMs]: forward the newest claim that came in; else the
 * claim landed on; else, going back past claims, the one taken back last. Null when no claim was passed or landed on.
 */
export function claimReached(marks: Mark[], fromMs: number, toMs: number): number | null {
  const a = indexAt(marks, fromMs);
  const b = indexAt(marks, toMs);
  if (b > a) return b - 1;
  if (floorMinute(fromMs) === floorMinute(toMs)) return null;
  if (b > 0 && marks[b - 1]!.ms === floorMinute(toMs)) return b - 1;
  if (b < a) return b;
  return null;
}

/** Snapping on release: the minute of the claim nearest to [ms] when it is within [toleranceMs], else null. */
export function nearestClaimTime(marks: Mark[], ms: number, toleranceMs: number): number | null {
  const i = indexAt(marks, ms);
  let best: number | null = null;
  for (const j of [i - 1, i]) {
    const m = marks[j];
    if (!m) continue;
    const d = Math.abs(m.ms - ms);
    if (d <= toleranceMs && (best === null || d < Math.abs(best - ms))) best = m.ms;
  }
  return best;
}

/** A run as the slider draws it: when it claimed how much land, who ran it and whether it took land from me. */
export interface SkylineRun extends Mark {
  m2: number;
  runners: string[];
  takesFromMe?: boolean;
}

/**
 * One bar on the track, [x] px from its start: [count] runs merged, together [m2] of land, in [players]' colours from
 * the most land to the least (a tie: the later first; runners of one run share its land); [lost] when one of them took
 * land from me.
 */
export interface SkylineBar {
  x: number;
  count: number;
  m2: number;
  players: string[];
  lost: boolean;
}

/** The most colours a bar is split into. */
const MAX_BAR_PLAYERS = 3;

/**
 * The bars for [runs] (in time order) on a track [widthPx] wide from [startMs] to [endMs]: a bar sits midway between
 * its first and last run, and a run closer than [gapPx] to the bar before (where it is drawn) joins it. So no two bars
 * are closer than [gapPx].
 */
export function skyline(
  runs: SkylineRun[],
  startMs: number,
  endMs: number,
  widthPx: number,
  gapPx: number,
): SkylineBar[] {
  if (!runs.length || widthPx <= 0) return [];
  const span = Math.max(1, endMs - startMs);
  const xOf = (ms: number) => Math.min(widthPx, Math.max(0, (widthPx * (ms - startMs)) / span));
  const bars: SkylineBar[] = [];
  let first = 0;
  while (first < runs.length) {
    const x0 = xOf(runs[first]!.ms);
    let last = first;
    // Joining moves the bar on (never back), so the gap to the bar before only grows
    while (last + 1 < runs.length && xOf(runs[last + 1]!.ms) - (x0 + xOf(runs[last]!.ms)) / 2 < gapPx) last++;
    const group = runs.slice(first, last + 1);
    bars.push({
      x: (x0 + xOf(group[group.length - 1]!.ms)) / 2,
      count: group.length,
      m2: group.reduce((sum, r) => sum + r.m2, 0),
      players: leadingPlayers(group),
      lost: group.some((r) => r.takesFromMe === true),
    });
    first = last + 1;
  }
  return bars;
}

function leadingPlayers(group: SkylineRun[]): string[] {
  const land = new Map<string, { m2: number; last: number }>();
  group.forEach((run, i) =>
    run.runners.forEach((id) => {
      land.set(id, { m2: (land.get(id)?.m2 ?? 0) + run.m2 / run.runners.length, last: i });
    }),
  );
  return [...land.entries()]
    .sort((a, b) => b[1].m2 - a[1].m2 || b[1].last - a[1].last)
    .slice(0, MAX_BAR_PLAYERS)
    .map(([id]) => id);
}

/** Label positions for values at [ys], at least [gap] apart, kept within [min, max] (the graph's end names). */
export function spreadLabels(ys: number[], gap: number, min: number, max: number): number[] {
  const order = ys.map((_, i) => i).sort((a, b) => ys[a]! - ys[b]!);
  const out = new Array<number>(ys.length).fill(0);
  let above = -Infinity;
  for (const i of order) {
    out[i] = Math.max(ys[i]!, above + gap, min);
    above = out[i]!;
  }
  let below = Infinity;
  for (const i of [...order].reverse()) {
    out[i] = Math.min(out[i]!, below - gap, max);
    below = out[i]!;
  }
  return out;
}

/**
 * Everyone's value at [atMs] in a season graph ([stepped] for land: each value holds until the next time; points are
 * straight in between), most first.
 */
export function valuesAt(
  timesMs: number[],
  lines: { playerId: string; values: number[] }[],
  atMs: number,
  stepped: boolean,
): { playerId: string; value: number }[] {
  if (!timesMs.length) return [];
  const t = Math.min(timesMs[timesMs.length - 1]!, Math.max(timesMs[0]!, atMs));
  const at =
    indexAt(
      timesMs.map((ms) => ({ ms })),
      t,
    ) - 1;
  let rows: { playerId: string; value: number }[];
  if (stepped || timesMs.length < 2) {
    const i = Math.max(0, Math.min(at, timesMs.length - 1));
    rows = lines.map((l) => ({ playerId: l.playerId, value: l.values[i] ?? 0 }));
  } else {
    const i = Math.max(0, Math.min(at, timesMs.length - 2));
    const t0 = timesMs[i]!;
    const t1 = timesMs[i + 1]!;
    const f = t1 > t0 ? (t - t0) / (t1 - t0) : 0;
    rows = lines.map((l) => {
      const a = l.values[i] ?? 0;
      const b = l.values[i + 1] ?? a;
      return { playerId: l.playerId, value: a + (b - a) * f };
    });
  }
  return rows.sort((a, b) => b.value - a.value);
}
