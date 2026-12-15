import { describe, expect, it } from "vitest";
import { ApiError } from "./api";
import {
  backoffUntil,
  clipFeedbackText,
  FEEDBACK_BACKOFF_MS,
  FEEDBACK_MAX_FAILURES,
  FEEDBACK_QUEUE_MAX,
  FEEDBACK_RUN_POINTS,
  FEEDBACK_TEXT_MAX,
  FEEDBACK_TRAIL_MAX,
  FeedbackQueue,
  FeedbackTrail,
  feedbackBytes,
  fitFeedback,
  runOffer,
  sendQueued,
  syncFailureName,
  thinRun,
  trailEvents,
  webDiagnostics,
  type KeyStore,
} from "./feedback";
import type { FeedbackResult, FeedbackRun, FeedbackUpload, MyRunDto, RunDetailDto } from "./types";

function memoryStore(): KeyStore & { data: Map<string, string>; full: boolean } {
  const data = new Map<string, string>();
  const s = {
    data,
    full: false,
    get: (k: string) => data.get(k) ?? null,
    set: (k: string, v: string | null) => {
      if (s.full && v !== null) throw new Error("QuotaExceededError");
      if (v === null) data.delete(k);
      else data.set(k, v);
    },
  };
  return s;
}

const DIAGNOSTICS = webDiagnostics(
  { screen: "map", sync: "ok" },
  {
    userAgent: "Mozilla/5.0 (X11; Linux x86_64; rv:140.0) Gecko/20100101 Firefox/140.0",
    maxTouchPoints: 0,
    width: 1280,
    height: 800,
    pixelRatio: 2,
    fontPx: 16,
    locale: "en-GB",
    zone: "Europe/Berlin",
  },
  "0.12.0",
);

let n = 0;
function report(over: Partial<FeedbackUpload> = {}): FeedbackUpload {
  n++;
  return {
    id: `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`,
    createdAtMs: 1_000 + n,
    kind: "bug",
    text: "The map is too dark",
    diagnostics: DIAGNOSTICS,
    trail: [{ atMs: 1, what: "start: map" }],
    ...over,
  };
}

function run(points: number, segmentStarts: number[] = [0]): FeedbackRun {
  return {
    source: "last",
    runId: "r1",
    startedAtMs: 0,
    endedAtMs: points,
    points: Array.from({ length: points }, (_, i) => ({ lat: 50 + i / 1e5, lon: 8 + i / 1e5, tMs: i * 1000 })),
    segmentStarts,
  };
}

describe("trail", () => {
  it("records only while on, keeps the last 50 and forgets everything when switched off", () => {
    let now = 0;
    const t = new FeedbackTrail(() => now++);
    t.record({ kind: "start", screen: "map" });
    expect(t.snapshot()).toEqual([]);
    t.on(true);
    for (let i = 0; i < 60; i++) t.record({ kind: "screen", from: "map", to: `s${i}` });
    const lines = t.snapshot();
    expect(lines).toHaveLength(FEEDBACK_TRAIL_MAX);
    expect(lines[0]!.what).toBe("screen: map to s10");
    expect(lines.at(-1)!.what).toBe("screen: map to s59");
    t.on(false);
    t.on(true);
    expect(t.snapshot()).toEqual([]);
  });

  it("words what changed in fixed words", () => {
    const t = new FeedbackTrail(() => 5);
    t.on(true);
    const events = [
      ...trailEvents(null, { screen: "map", sync: "failed-network" }),
      ...trailEvents({ screen: "map", sync: "failed-network" }, { screen: "settings", sync: "ok" }),
      ...trailEvents({ screen: "settings", sync: "ok" }, { screen: "settings", sync: "ok" }),
    ];
    events.forEach((e) => t.record(e));
    t.record({ kind: "shown", shown: false });
    t.record({ kind: "feedback", action: "opened" });
    t.record({ kind: "message", what: "toast" });
    expect(t.snapshot().map((l) => l.what)).toEqual([
      "start: map",
      "sync: failed-network",
      "screen: map to settings",
      "sync: ok",
      "app hidden",
      "feedback: opened",
      "message: toast",
    ]);
  });

  it("classes a failed poll as the app does", () => {
    expect(syncFailureName(new ApiError(0, "network", ""))).toBe("failed-network");
    expect(syncFailureName(new ApiError(0, "bad_body", ""))).toBe("failed-unexpected");
    expect(syncFailureName(new ApiError(503, "http_503", ""))).toBe("failed-server");
    expect(syncFailureName(new ApiError(400, "bad_json", ""))).toBe("failed-refused");
    expect(syncFailureName(new Error("x"))).toBe("failed-unexpected");
  });
});

describe("queue", () => {
  it("keeps reports oldest first, once each, at most 10", () => {
    const q = new FeedbackQueue(memoryStore());
    const later = report({ createdAtMs: 9_000 });
    const first = report({ createdAtMs: 1 });
    expect(q.add(later)).toBe(true);
    expect(q.add(first)).toBe(true);
    expect(q.add(later)).toBe(true);
    expect(q.ids()).toEqual([first.id, later.id]);
    for (let i = q.count(); i < FEEDBACK_QUEUE_MAX; i++) expect(q.add(report())).toBe(true);
    expect(q.add(report())).toBe(false);
    expect(q.count()).toBe(FEEDBACK_QUEUE_MAX);
    q.remove(first.id);
    expect(q.load(first.id)).toBeNull();
    expect(q.load(later.id)).toEqual(later);
  });

  it("throws when the browser cannot keep a report, and starts over from an unreadable entry", () => {
    const store = memoryStore();
    const q = new FeedbackQueue(store);
    store.full = true;
    expect(() => q.add(report())).toThrow();
    store.full = false;
    store.data.set("gebites.feedbackQueue", "{not json");
    expect(q.count()).toBe(0);
    expect(q.add(report())).toBe(true);
  });

  it("tells its listeners the count, and whether a report came in", () => {
    const q = new FeedbackQueue(memoryStore());
    const seen: [number, boolean][] = [];
    const stop = q.subscribe((count, added) => seen.push([count, added]));
    const r = report();
    q.add(r);
    q.remove(r.id);
    stop();
    q.add(report());
    expect(seen).toEqual([
      [1, true],
      [0, false],
    ]);
  });
});

describe("sending", () => {
  const ok = (u: FeedbackUpload): Promise<FeedbackResult> => Promise.resolve({ id: u.id });
  const fail = (status: number, code: string) => () => Promise.reject(new ApiError(status, code, ""));

  it("sends every report and lets each go once the server took it", async () => {
    const q = new FeedbackQueue(memoryStore());
    q.add(report());
    q.add(report());
    const sent: string[] = [];
    await sendQueued(q, 0, (u) => {
      sent.push(u.id);
      return ok(u);
    });
    expect(sent).toHaveLength(2);
    expect(q.count()).toBe(0);
  });

  it("keeps everything without an answer, and sends nothing while it rests", async () => {
    const q = new FeedbackQueue(memoryStore());
    q.add(report());
    await sendQueued(q, 0, fail(0, "network"));
    expect(q.count()).toBe(1);
    expect(q.notBeforeMs()).toBe(0);
    q.setNotBefore(100);
    let called = false;
    await sendQueued(q, 50, (u) => {
      called = true;
      return ok(u);
    });
    expect(called).toBe(false);
  });

  it("drops a report the server refuses for good and goes on with the next", async () => {
    const q = new FeedbackQueue(memoryStore());
    const bad = report({ createdAtMs: 1 });
    const good = report({ createdAtMs: 2 });
    q.add(bad);
    q.add(good);
    await sendQueued(q, 0, (u) => (u.id === bad.id ? fail(400, "bad_feedback")() : ok(u)));
    expect(q.count()).toBe(0);
  });

  it("rests an hour after an error answer and drops the report after 5 of them", async () => {
    const q = new FeedbackQueue(memoryStore());
    const r = report();
    q.add(r);
    for (let i = 1; i < FEEDBACK_MAX_FAILURES; i++) {
      await sendQueued(q, i * 10 * FEEDBACK_BACKOFF_MS, fail(503, "http_503"));
      expect(q.count()).toBe(1);
      expect(q.notBeforeMs()).toBe(i * 10 * FEEDBACK_BACKOFF_MS + FEEDBACK_BACKOFF_MS);
    }
    await sendQueued(q, 100 * FEEDBACK_BACKOFF_MS, fail(404, "http_404"));
    expect(q.count()).toBe(0);
  });

  it("does not count rate limited, which rests until midnight at least", async () => {
    const q = new FeedbackQueue(memoryStore());
    q.add(report());
    for (let i = 0; i < FEEDBACK_MAX_FAILURES + 1; i++) {
      await sendQueued(q, i * 100 * FEEDBACK_BACKOFF_MS, fail(429, "rate_limited"));
    }
    expect(q.count()).toBe(1);
    const now = new Date(2026, 11, 15, 9, 30).getTime();
    expect(backoffUntil(429, now)).toBe(new Date(2026, 11, 16).getTime());
    const late = new Date(2026, 11, 15, 23, 30).getTime();
    expect(backoffUntil(429, late)).toBe(late + FEEDBACK_BACKOFF_MS);
    expect(backoffUntil(500, now)).toBe(now + FEEDBACK_BACKOFF_MS);
  });

  it("throws 401 on and keeps the report", async () => {
    const q = new FeedbackQueue(memoryStore());
    q.add(report());
    await expect(sendQueued(q, 0, fail(401, "unauthorized"))).rejects.toBeInstanceOf(ApiError);
    expect(q.count()).toBe(1);
  });
});

describe("fit", () => {
  it("thins a run, keeping segment starts and the last point", () => {
    const thin = thinRun(run(10, [0, 5]), 4);
    expect(thin.points.map((p) => p.tMs / 1000)).toEqual([0, 3, 5, 6, 9]);
    expect(thin.segmentStarts).toEqual([0, 2]);
    expect(thin.thinnedFrom).toBe(10);
    expect(thinRun(run(3), 4)).toEqual(run(3));
  });

  it("thins the run, then leaves it out, only as far as needed", () => {
    const small = report({ run: run(10) });
    expect(fitFeedback(small)).toBe(small);
    const big = report({ run: run(FEEDBACK_RUN_POINTS * 3) });
    const thinned = fitFeedback(big, feedbackBytes(report({ run: run(FEEDBACK_RUN_POINTS * 2) })));
    expect(thinned.run!.points.length).toBeLessThanOrEqual(FEEDBACK_RUN_POINTS + 1);
    expect(thinned.dropped).toEqual(["run-thinned"]);
    const none = fitFeedback(big, feedbackBytes(report()) + 100);
    expect(none.run).toBeUndefined();
    expect(none.dropped).toEqual(["run"]);
  });

  it("cuts the words at 4000 code points", () => {
    const long = "🏃".repeat(FEEDBACK_TEXT_MAX + 5);
    expect([...clipFeedbackText(long)]).toHaveLength(FEEDBACK_TEXT_MAX);
    expect(clipFeedbackText("short")).toBe("short");
  });
});

describe("details and run", () => {
  it("says the browser, the window and the player in the app's fields", () => {
    expect(DIAGNOSTICS).toMatchObject({
      appVersion: "0.12.0",
      appVersionCode: 0,
      model: "Firefox on Linux",
      screenWidthPx: 2560,
      densityDpi: 320,
      fontScale: 1,
      client: "web",
      runState: "idle",
    });
    expect(DIAGNOSTICS.playerId).toBeUndefined();
    const d = webDiagnostics(
      { screen: "settings", sync: "failed-server", failedSinceMs: 7, lastOkMs: 3, player: { id: "p1", name: "Ann" } },
      { ...DIAGNOSTICS_FACTS },
      "dev",
    );
    expect(d).toMatchObject({ offlineSinceMs: 7, lastSyncOkMs: 3, playerId: "p1", playerName: "Ann" });
  });

  it("offers the run whose detail is open when it is mine, else my newest", () => {
    const mine = (runId: string, endedAtMs: number): MyRunDto =>
      ({ runId, startedAtMs: endedAtMs - 10, endedAtMs, imported: true }) as MyRunDto;
    const runs = { runs: [mine("a", 100), mine("b", 300), mine("c", 200)] };
    const detail = (isMine: boolean) =>
      ({ runId: "d", mine: isMine, startedAtMs: 1, endedAtMs: 2, imported: false }) as RunDetailDto;
    expect(runOffer(detail(true), runs)).toEqual({
      viewed: true,
      runId: "d",
      startedAtMs: 1,
      endedAtMs: 2,
      imported: false,
    });
    expect(runOffer(detail(false), runs)?.runId).toBe("b");
    expect(runOffer(null, { runs: [] })).toBeNull();
    expect(runOffer(undefined, undefined)).toBeNull();
  });
});

const DIAGNOSTICS_FACTS = {
  userAgent: "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) Safari/604.1",
  maxTouchPoints: 5,
  width: 390,
  height: 844,
  pixelRatio: 3,
  fontPx: 16,
  locale: "de-DE",
  zone: "Europe/Berlin",
};
