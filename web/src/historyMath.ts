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

/** A claim as the slider draws it: its minute, its claimer, whether it took land from me and whether it is mine. */
export interface ChangeMark extends Mark {
  playerId: string;
  takesFromMe?: boolean;
  mine?: boolean;
}

/**
 * One bar on the track, [x] px from its start: [count] claims merged. [playerId] is the player with the most of them
 * (the newest such claim's on a tie), [otherPlayerId] the runner-up's when they are of several players, so the bar
 * shows both; [lost] when one of them took land from me; [mine] when one of them is mine (a full height bar).
 */
export interface ChangeBar {
  x: number;
  count: number;
  playerId: string;
  otherPlayerId: string | null;
  lost: boolean;
  mine: boolean;
}

/**
 * The bars for [changes] (in time order) on a track [widthPx] wide from [startMs] to [endMs]: a bar sits midway
 * between its first and last claim, and a claim closer than [gapPx] to the bar before (where it is drawn) joins it.
 * So no two bars are closer than [gapPx]. As the app's `mergeChanges`.
 */
export function mergeChanges(
  changes: ChangeMark[],
  startMs: number,
  endMs: number,
  widthPx: number,
  gapPx: number,
): ChangeBar[] {
  if (!changes.length || widthPx <= 0) return [];
  const span = Math.max(1, endMs - startMs);
  const xOf = (ms: number) => Math.min(widthPx, Math.max(0, (widthPx * (ms - startMs)) / span));
  const bars: ChangeBar[] = [];
  let first = 0;
  while (first < changes.length) {
    const x0 = xOf(changes[first]!.ms);
    let last = first;
    // Joining moves the bar on (never back), so the gap to the bar before only grows
    while (last + 1 < changes.length && xOf(changes[last + 1]!.ms) - (x0 + xOf(changes[last]!.ms)) / 2 < gapPx) last++;
    const group = changes.slice(first, last + 1);
    const [top, second] = leadingPlayers(group);
    bars.push({
      x: (x0 + xOf(group[group.length - 1]!.ms)) / 2,
      count: group.length,
      playerId: top,
      otherPlayerId: second,
      lost: group.some((c) => c.takesFromMe === true),
      mine: group.some((c) => c.mine === true),
    });
    first = last + 1;
  }
  return bars;
}

/** The player with the most claims in [group] and the runner-up (null for one player only); a tie goes to the later. */
function leadingPlayers(group: ChangeMark[]): [string, string | null] {
  const byPlayer = new Map<string, { count: number; last: number }>();
  group.forEach((c, i) => {
    const p = byPlayer.get(c.playerId);
    byPlayer.set(c.playerId, { count: (p?.count ?? 0) + 1, last: i });
  });
  const ranked = [...byPlayer.entries()].sort((a, b) => b[1].count - a[1].count || b[1].last - a[1].last);
  return [ranked[0]![0], ranked[1]?.[0] ?? null];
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
