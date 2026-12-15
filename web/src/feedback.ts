// Feedback mode (concept, rule 16), as the app has it: the trail of recent screens and actions, the reports waiting
// in this browser for the next poll, sending them with the server's answers handled as the app does, and the details
// a report holds. Nothing here is typed by the player except a report's own words.
import { ApiError } from "./api";
import { deviceLabel } from "./device";
import type {
  FeedbackDiagnostics,
  FeedbackResult,
  FeedbackRun,
  FeedbackTrailLine,
  FeedbackUpload,
  MyViewDto,
  RunDetailDto,
  RunTrackDto,
} from "./types";

/** The most lines of a trail (ApiLimits.MAX_FEEDBACK_TRAIL). */
export const FEEDBACK_TRAIL_MAX = 50;

/** The most code points of a report's words (ApiLimits.MAX_FEEDBACK_TEXT_CHARS). */
export const FEEDBACK_TEXT_MAX = 4_000;

/** The largest request the server takes (ApiLimits.MAX_FEEDBACK_BYTES). */
export const FEEDBACK_MAX_BYTES = 4 * 1024 * 1024;

/** Room for the request around the report: the fit aims this much below [FEEDBACK_MAX_BYTES]. */
export const FEEDBACK_FIT_BYTES = FEEDBACK_MAX_BYTES - 16 * 1024;

/** The most points of a run thinned to fit a report. */
export const FEEDBACK_RUN_POINTS = 5_000;

/** The most reports that wait in the browser; a new one beyond is refused. */
export const FEEDBACK_QUEUE_MAX = 10;

/** How long the queue rests after an error answer (at least, for rate limited). */
export const FEEDBACK_BACKOFF_MS = 60 * 60 * 1000;

/** A report is dropped after this many error answers (no answer at all and 429 do not count). */
export const FEEDBACK_MAX_FAILURES = 5;

// ---- The trail ----

/** What the trail can hold: fixed words only (a screen, a state, a message's kind), never anything typed or a name. */
export type TrailEvent =
  | { kind: "start"; screen: string }
  | { kind: "screen"; from: string; to: string }
  | { kind: "sync"; state: string }
  | { kind: "message"; what: string }
  | { kind: "shown"; shown: boolean }
  | { kind: "feedback"; action: string }
  | { kind: "action"; what: string };

export function trailLine(e: TrailEvent): string {
  switch (e.kind) {
    case "start":
      return `start: ${e.screen}`;
    case "screen":
      return `screen: ${e.from} to ${e.to}`;
    case "sync":
      return `sync: ${e.state}`;
    case "message":
      return `message: ${e.what}`;
    case "shown":
      return e.shown ? "app shown" : "app hidden";
    case "feedback":
      return `feedback: ${e.action}`;
    case "action":
      return `action: ${e.what}`;
  }
}

/** What the trail watches: the screen and the sync, in its fixed words. */
export interface TrailView {
  screen: string;
  sync: string;
}

/** The trail lines for the change from [before] (null at the start) to [after]; none when nothing changed. */
export function trailEvents(before: TrailView | null, after: TrailView): TrailEvent[] {
  if (!before) {
    const start: TrailEvent[] = [{ kind: "start", screen: after.screen }];
    if (after.sync !== "ok") start.push({ kind: "sync", state: after.sync });
    return start;
  }
  const events: TrailEvent[] = [];
  if (before.screen !== after.screen) events.push({ kind: "screen", from: before.screen, to: after.screen });
  if (before.sync !== after.sync) events.push({ kind: "sync", state: after.sync });
  return events;
}

/**
 * The last [FEEDBACK_TRAIL_MAX] screen changes and actions, in memory only and gone with the page. It records only
 * while switched on; switching it off empties it. It goes nowhere but into a report the player sends.
 */
export class FeedbackTrail {
  private lines: FeedbackTrailLine[] = [];
  private enabled = false;

  constructor(private readonly now: () => number = Date.now) {}

  record(e: TrailEvent) {
    if (!this.enabled) return;
    this.lines.push({ atMs: this.now(), what: trailLine(e) });
    if (this.lines.length > FEEDBACK_TRAIL_MAX) this.lines.splice(0, this.lines.length - FEEDBACK_TRAIL_MAX);
  }

  on(enabled: boolean) {
    this.enabled = enabled;
    if (!enabled) this.lines = [];
  }

  /** The lines kept, oldest first. */
  snapshot(): FeedbackTrailLine[] {
    return [...this.lines];
  }
}

/** The page's one trail. */
export const trail = new FeedbackTrail();

/** The sync's failure in the trail's words, as the app classes it. */
export function syncFailureName(e: unknown): string {
  if (e instanceof ApiError) {
    if (e.status === 0) return e.code === "network" ? "failed-network" : "failed-unexpected";
    if (e.status === 401) return "unauthorized";
    if (e.status >= 500) return "failed-server";
    if (e.status >= 400) return "failed-refused";
  }
  return "failed-unexpected";
}

// ---- The queue ----

/** Where the queue lives: localStorage, or a map in tests. [set] throws when the value cannot be kept. */
export interface KeyStore {
  get(key: string): string | null;
  set(key: string, value: string | null): void;
}

export const localKeyStore: KeyStore = {
  get: (key) => {
    try {
      return localStorage.getItem(key);
    } catch {
      return null;
    }
  },
  set: (key, value) => {
    if (value === null) localStorage.removeItem(key);
    else localStorage.setItem(key, value);
  },
};

const QUEUE_KEY = "gebites.feedbackQueue";

interface QueueData {
  reports: FeedbackUpload[];
  /** Nothing is sent before this time (0: no backoff). */
  notBeforeMs: number;
  /** How often each report failed so far. */
  attempts: Record<string, number>;
}

/**
 * Feedback reports waiting for the next poll, oldest first, in one localStorage entry with the backoff and the
 * failures per report. A report goes only once the server took it ([remove]); an unreadable entry starts over empty.
 */
export class FeedbackQueue {
  private listeners = new Set<(count: number, added: boolean) => void>();

  constructor(private readonly store: KeyStore = localKeyStore) {}

  private read(): QueueData {
    const empty: QueueData = { reports: [], notBeforeMs: 0, attempts: {} };
    const raw = this.store.get(QUEUE_KEY);
    if (!raw) return empty;
    try {
      const d = JSON.parse(raw) as Partial<QueueData>;
      return {
        reports: Array.isArray(d.reports) ? d.reports.filter((r) => typeof r?.id === "string") : [],
        notBeforeMs: typeof d.notBeforeMs === "number" ? d.notBeforeMs : 0,
        attempts: d.attempts && typeof d.attempts === "object" ? d.attempts : {},
      };
    } catch {
      return empty;
    }
  }

  private write(d: QueueData, added = false) {
    const empty = !d.reports.length && !d.notBeforeMs && !Object.keys(d.attempts).length;
    this.store.set(QUEUE_KEY, empty ? null : JSON.stringify(d));
    this.listeners.forEach((l) => l(d.reports.length, added));
  }

  /** Called with the count after every change, [added] when a report came in. */
  subscribe(listener: (count: number, added: boolean) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  /** How many reports wait. */
  count(): number {
    return this.read().reports.length;
  }

  /** Keeps [u] until it is sent; false when [FEEDBACK_QUEUE_MAX] wait already. Throws when the browser cannot keep it. */
  add(u: FeedbackUpload): boolean {
    const d = this.read();
    if (d.reports.some((r) => r.id === u.id)) return true;
    if (d.reports.length >= FEEDBACK_QUEUE_MAX) return false;
    d.reports.push(u);
    d.reports.sort((a, b) => a.createdAtMs - b.createdAtMs);
    this.write(d, true);
    return true;
  }

  /** The ids of the waiting reports, oldest first. */
  ids(): string[] {
    return this.read().reports.map((r) => r.id);
  }

  load(id: string): FeedbackUpload | null {
    return this.read().reports.find((r) => r.id === id) ?? null;
  }

  /** Report [id] is sent, refused for good, or failed too often. */
  remove(id: string) {
    const d = this.read();
    d.reports = d.reports.filter((r) => r.id !== id);
    delete d.attempts[id];
    try {
      this.write(d);
    } catch {
      // Removing only makes it smaller: a failure here leaves the report to be sent again, a duplicate then
    }
  }

  notBeforeMs(): number {
    return this.read().notBeforeMs;
  }

  setNotBefore(ms: number) {
    const d = this.read();
    d.notBeforeMs = ms;
    this.write(d);
  }

  /** Counts one more failed attempt of report [id]; the count so far. */
  failed(id: string): number {
    const d = this.read();
    const count = (d.attempts[id] ?? 0) + 1;
    d.attempts[id] = count;
    this.write(d);
    return count;
  }
}

/** The page's one queue. */
export const feedbackQueue = new FeedbackQueue();

// ---- Sending ----

/** The server's own answers that refuse a report for good: sending it again would get the same. */
const REFUSED = new Set(["bad_feedback", "bad_json", "feedback_conflict", "too_large"]);

/** Until when the queue rests after an error answer with [status] at [nowMs]: after 429 the next local midnight. */
export function backoffUntil(status: number, nowMs: number): number {
  const hour = nowMs + FEEDBACK_BACKOFF_MS;
  if (status !== 429) return hour;
  const midnight = new Date(nowMs);
  midnight.setHours(24, 0, 0, 0);
  return Math.max(midnight.getTime(), hour);
}

/**
 * Sends the reports of [queue] with [send], oldest first, unless the queue rests until after [nowMs]. Each goes from
 * the queue once the server took it (a duplicate included) or refused it for good. No answer stops here and keeps
 * every report for the next poll. Any other error answer (rate limited, a server without feedback, a 5xx, a proxy's
 * page) stops too and rests the queue: after 429 until the next midnight or an hour, whichever is later, else an hour;
 * the report is dropped after [FEEDBACK_MAX_FAILURES] such answers (429 not counted). A 401 is thrown on.
 */
export async function sendQueued(
  queue: FeedbackQueue,
  nowMs: number,
  send: (u: FeedbackUpload) => Promise<FeedbackResult>,
): Promise<void> {
  if (nowMs < queue.notBeforeMs()) return;
  for (const id of queue.ids()) {
    const report = queue.load(id);
    if (!report) continue;
    try {
      await send(report);
    } catch (e) {
      if (!(e instanceof ApiError) || e.status === 0) return;
      if (e.status === 401) throw e;
      if (!REFUSED.has(e.code)) {
        try {
          if (e.status !== 429 && queue.failed(id) >= FEEDBACK_MAX_FAILURES) queue.remove(id);
          queue.setNotBefore(backoffUntil(e.status, nowMs));
        } catch {
          // The browser's own storage: the next poll tries again sooner, nothing is lost
        }
        return;
      }
    }
    queue.remove(id);
  }
}

// ---- Fitting a report ----

/** [run] with about [maxPoints] points: every n-th, the segment starts and the last point kept, the starts remapped. */
export function thinRun(run: FeedbackRun, maxPoints: number): FeedbackRun {
  const n = run.points.length;
  if (n <= maxPoints || maxPoints <= 0) return run;
  const stride = Math.ceil(n / maxPoints);
  const segmentStarts = run.segmentStarts ?? [];
  const starts = new Set(segmentStarts.filter((i) => i >= 0 && i < n));
  const kept: number[] = [];
  for (let i = 0; i < n; i++) if (i % stride === 0 || starts.has(i) || i === n - 1) kept.push(i);
  const position = new Map(kept.map((i, at) => [i, at]));
  return {
    ...run,
    points: kept.map((i) => run.points[i]!),
    segmentStarts: segmentStarts.flatMap((i) => (position.has(i) ? [position.get(i)!] : [])),
    thinnedFrom: run.thinnedFrom ?? n,
  };
}

/** The size of [u] as the request body. */
export function feedbackBytes(u: FeedbackUpload): number {
  return new TextEncoder().encode(JSON.stringify(u)).length;
}

/**
 * [u] made to fit [maxBytes], each step only when still needed: the run thinned to [FEEDBACK_RUN_POINTS], then the
 * run left out. [FeedbackUpload.dropped] says what went (run-thinned, run), so the admin knows.
 */
export function fitFeedback(u: FeedbackUpload, maxBytes: number = FEEDBACK_FIT_BYTES): FeedbackUpload {
  let r = u;
  if (feedbackBytes(r) <= maxBytes) return r;
  const dropped = r.dropped ?? [];
  if (r.run && r.run.points.length > FEEDBACK_RUN_POINTS) {
    r = { ...r, run: thinRun(r.run, FEEDBACK_RUN_POINTS), dropped: [...dropped, "run-thinned"] };
    if (feedbackBytes(r) <= maxBytes) return r;
  }
  if (r.run) {
    r = { ...r, dropped: [...dropped.filter((d) => d !== "run-thinned"), "run"] };
    delete r.run;
  }
  return r;
}

/** [text] cut to [FEEDBACK_TEXT_MAX] code points. */
export function clipFeedbackText(text: string): string {
  const points = [...text];
  return points.length <= FEEDBACK_TEXT_MAX ? text : points.slice(0, FEEDBACK_TEXT_MAX).join("");
}

// ---- The run a report can carry ----

/** The run a report can carry: the one whose detail is open ([viewed]) when it is mine, else my newest. */
export interface RunOffer {
  viewed: boolean;
  runId: string;
  startedAtMs: number;
  endedAtMs: number;
  imported: boolean;
}

/** The run to offer from the detail open ([detail], when mine) or my runs ([mine]); null without one. */
export function runOffer(detail: RunDetailDto | null | undefined, mine: MyViewDto | null | undefined): RunOffer | null {
  if (detail?.mine) {
    const { runId, startedAtMs, endedAtMs } = detail;
    return { viewed: true, runId, startedAtMs, endedAtMs, imported: detail.imported ?? false };
  }
  const newest = (mine?.runs ?? []).reduce<MyViewDto["runs"][number] | null>(
    (best, r) => (!best || r.endedAtMs > best.endedAtMs ? r : best),
    null,
  );
  if (!newest) return null;
  const { runId, startedAtMs, endedAtMs, imported } = newest;
  return { viewed: false, runId, startedAtMs, endedAtMs, imported };
}

/** The run of [offer] for a report, with the points of its [track]. */
export function feedbackRun(offer: RunOffer, track: RunTrackDto): FeedbackRun {
  return {
    source: offer.viewed ? "viewed" : "last",
    runId: offer.runId,
    startedAtMs: offer.startedAtMs,
    endedAtMs: offer.endedAtMs,
    imported: offer.imported,
    points: track.points,
    segmentStarts: track.segmentStarts ?? [],
  };
}

// ---- The details ----

/** What the details are made of besides the browser: the screen, the sync and the player. */
export interface DiagnosticsInput {
  screen: string;
  sync: string;
  failedSinceMs?: number | null;
  lastOkMs?: number | null;
  player?: { id: string; name: string } | null;
}

/** The browser as the details need it. */
export interface BrowserFacts {
  userAgent: string;
  maxTouchPoints: number;
  width: number;
  height: number;
  pixelRatio: number;
  /** The root font size in px (16 unless the reader made it larger). */
  fontPx: number;
  locale: string;
  zone: string;
}

export function browserFacts(): BrowserFacts {
  let fontPx = 16;
  try {
    fontPx = parseFloat(getComputedStyle(document.documentElement).fontSize) || 16;
  } catch {
    // Without a document: the usual size
  }
  return {
    userAgent: navigator.userAgent,
    maxTouchPoints: navigator.maxTouchPoints ?? 0,
    width: window.innerWidth,
    height: window.innerHeight,
    pixelRatio: window.devicePixelRatio || 1,
    fontPx,
    locale: navigator.language,
    zone: Intl.DateTimeFormat().resolvedOptions().timeZone,
  };
}

/** The details of a report from the web app: the version code, SDK and manufacturer the app has are 0, 0 and "". */
export function webDiagnostics(input: DiagnosticsInput, b: BrowserFacts, appVersion: string): FeedbackDiagnostics {
  const d: FeedbackDiagnostics = {
    appVersion,
    appVersionCode: 0,
    sdkInt: 0,
    manufacturer: "",
    model: deviceLabel(b.userAgent, b.maxTouchPoints),
    screenWidthPx: Math.round(b.width * b.pixelRatio),
    screenHeightPx: Math.round(b.height * b.pixelRatio),
    densityDpi: Math.round(160 * b.pixelRatio),
    fontScale: Math.round((b.fontPx / 16) * 100) / 100,
    locale: b.locale,
    zone: b.zone,
    screen: input.screen,
    syncStatus: input.sync,
    pendingRuns: 0,
    runState: "idle",
    runPoints: 0,
    client: "web",
    userAgent: b.userAgent.slice(0, 400),
  };
  if (input.failedSinceMs != null) d.offlineSinceMs = input.failedSinceMs;
  if (input.lastOkMs != null) d.lastSyncOkMs = input.lastOkMs;
  if (input.player) {
    d.playerId = input.player.id;
    d.playerName = input.player.name;
  }
  return d;
}
