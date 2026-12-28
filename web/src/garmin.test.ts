import { describe, expect, it } from "vitest";
import { ApiError } from "./api";
import {
  canCheckNow,
  canImportAgain,
  canImportAnyway,
  garminConnectable,
  garminErrorText,
  garminImportsOpen,
  garminPollDelay,
  garminWaiting,
  garminOutcomeText,
  garminRowTitle,
  garminStatusText,
} from "./garmin";
import { GarminErrors, type GarminActivityDto, type GarminStateDto } from "./types";

const BERLIN = "Europe/Berlin";
// Dec 7, 2026, 21:47 in Berlin
const CHECKED = Date.UTC(2026, 11, 7, 20, 47);
const NOW = CHECKED + 10 * 60_000;

const activity = (outcome: string, more: Partial<GarminActivityDto> = {}): GarminActivityDto => ({
  id: 1,
  startMs: Date.UTC(2026, 11, 7, 17, 30),
  endMs: Date.UTC(2026, 11, 7, 18, 10),
  typeKey: "running",
  outcome,
  ...more,
});

const onServer = (more: Partial<GarminStateDto>): GarminStateDto => ({ offered: true, place: "server", ...more });

describe("the Garmin status line", () => {
  it("says when it checked and what came of it", () => {
    const s = onServer({
      status: "ok",
      lastCheckedMs: CHECKED,
      activities: [
        activity("imported"),
        activity("imported"),
        activity("imported"),
        activity("skipped_fast"),
        activity("no_gps"),
      ],
    });
    expect(garminStatusText(s, NOW, BERLIN)).toBe("Checked Dec 7, 21:47 · 3 imported, 1 skipped");
  });

  it("says Checking while a check runs, whatever the last one said", () => {
    expect(garminStatusText(onServer({ status: "failing", checking: true }), NOW, BERLIN)).toBe("Checking Garmin…");
  });

  it("says in plain words what is wrong, and when it tries again", () => {
    const next = Date.UTC(2026, 11, 7, 21, 30);
    expect(garminStatusText(onServer({}), NOW, BERLIN)).toBe("Key saved, not checked yet");
    expect(garminStatusText(onServer({ status: "key_rejected" }), NOW, BERLIN)).toBe(
      "Garmin key expired or deleted. Add a new key.",
    );
    expect(garminStatusText(onServer({ status: "rate_limited", nextCheckMs: next }), NOW, BERLIN)).toBe(
      "Garmin is busy, trying again at 22:30",
    );
    expect(garminStatusText(onServer({ status: "rate_limited" }), NOW, BERLIN)).toBe(
      "Garmin is busy, trying again later",
    );
    expect(garminStatusText(onServer({ status: "failing", nextCheckMs: next }), NOW, BERLIN)).toBe(
      "Garmin did not answer, trying again at 22:30",
    );
    expect(garminStatusText(onServer({ status: "failing" }), NOW, BERLIN)).toBe("Garmin did not answer");
  });
});

describe("Check now", () => {
  it("waits five minutes after a check, and for a running check, a refused key or Garmin's wait", () => {
    expect(canCheckNow(onServer({ status: "ok", lastCheckedMs: NOW - 4 * 60_000 }), NOW)).toBe(false);
    expect(canCheckNow(onServer({ status: "ok", lastCheckedMs: NOW - 5 * 60_000 }), NOW)).toBe(true);
    expect(canCheckNow(onServer({}), NOW)).toBe(true);
    expect(canCheckNow(onServer({ checking: true }), NOW)).toBe(false);
    expect(canCheckNow(onServer({ status: "key_rejected" }), NOW)).toBe(false);
    expect(canCheckNow(onServer({ offered: false }), NOW)).toBe(false);
  });

  it("comes back once Garmin's wait is over", () => {
    const limited = (nextCheckMs: number) =>
      onServer({ status: "rate_limited", lastCheckedMs: NOW - 20 * 60_000, nextCheckMs });
    expect(canCheckNow(limited(NOW + 60_000), NOW)).toBe(false);
    expect(canCheckNow(limited(NOW), NOW)).toBe(true);
    expect(garminWaiting(limited(NOW + 60_000), NOW)).toBe(true);
    expect(garminWaiting(limited(NOW - 1), NOW)).toBe(false);
  });
});

describe("asking for the Garmin state", () => {
  it("backs off while a check runs", () => {
    const s = onServer({ checking: true });
    expect([0, 1, 2, 3, 9].map((n) => garminPollDelay(s, n, NOW))).toEqual([3_000, 10_000, 30_000, 30_000, 30_000]);
  });

  it("asks again shortly after the next planned check, and not at all without one", () => {
    expect(garminPollDelay(onServer({ status: "ok", nextCheckMs: NOW + 10 * 60_000 }), 0, NOW)).toBe(605_000);
    expect(garminPollDelay(onServer({ status: "ok", nextCheckMs: NOW }), 0, NOW)).toBe(30_000);
    expect(garminPollDelay(onServer({ status: "ok", nextCheckMs: NOW - 10 * 60_000 }), 0, NOW)).toBeNull();
    expect(garminPollDelay(onServer({ status: "key_rejected" }), 0, NOW)).toBeNull();
    expect(garminPollDelay({ offered: true, place: "none" }, 0, NOW)).toBeNull();
  });
});

describe("the Garmin card's rows", () => {
  it("names the activity, its times and distance", () => {
    expect(garminRowTitle(activity("imported", { distanceM: 6_420 }), NOW, BERLIN)).toBe(
      "Run · Dec 7, 18:30–19:10 · 6.42 km",
    );
    expect(garminRowTitle(activity("no_gps", { typeKey: "hiking" }), NOW, BERLIN)).toBe("Hike · Dec 7, 18:30–19:10");
  });

  it("says what became of each", () => {
    expect(garminOutcomeText(activity("skipped_fast", { kmh: 24 }))).toBe("Looks like a ride (24 km/h)");
    expect(garminOutcomeText(activity("skipped_duplicate"), CHECKED, NOW, BERLIN)).toBe(
      "Covers your run of Dec 7, 21:47",
    );
    expect(garminOutcomeText(activity("skipped_duplicate"))).toBe("Covers one of your runs");
    expect(garminOutcomeText(activity("deleted"))).toBe("Deleted");
    expect(garminOutcomeText(activity("something_new"))).toBe("Can't be imported");
  });

  it("imports by hand only while Garmin takes the key, does not ask to wait, and the host offers it", () => {
    expect(garminImportsOpen(onServer({ status: "ok" }), NOW)).toBe(true);
    expect(garminImportsOpen(onServer({ status: "failing" }), NOW)).toBe(true);
    expect(garminImportsOpen(onServer({ offered: false, status: "ok" }), NOW)).toBe(false);
    expect(garminImportsOpen(onServer({ status: "key_rejected" }), NOW)).toBe(false);
    expect(garminImportsOpen(onServer({ status: "rate_limited", nextCheckMs: NOW + 1 }), NOW)).toBe(false);
    expect(garminImportsOpen(onServer({ status: "ok", checking: true }), NOW)).toBe(false);
  });

  it("offers Import anyway and Import again only while the activity can still claim", () => {
    const until = NOW + 60_000;
    expect(canImportAnyway(activity("skipped_fast", { importUntilMs: until }), NOW)).toBe(true);
    expect(canImportAnyway(activity("skipped_duplicate", { importUntilMs: NOW }), NOW)).toBe(false);
    expect(canImportAnyway(activity("deleted", { importUntilMs: until }), NOW)).toBe(false);
    expect(canImportAgain(activity("deleted", { importUntilMs: until }), NOW)).toBe(true);
    expect(canImportAgain(activity("deleted"), NOW)).toBe(false);
  });
});

describe("the Garmin errors", () => {
  it("says every error code in plain words, never the code", () => {
    for (const code of [...Object.values(GarminErrors), "unavailable", "something_new"]) {
      const text = garminErrorText(new ApiError(code === "unavailable" ? 503 : 409, code, "a message"));
      expect(text).not.toContain(code);
      expect(text).not.toContain("a message");
      expect(text).not.toContain("—");
      expect(text.length).toBeGreaterThan(10);
    }
  });

  it("tells the cases apart", () => {
    const text = (status: number, code: string) => garminErrorText(new ApiError(status, code, ""));
    expect(text(422, "key_rejected")).toBe("Garmin refused this key");
    expect(text(400, "bad_key")).toBe("That doesn't look like a key");
    expect(text(429, "too_soon")).toBe("Garmin was checked a moment ago. Try again in a few minutes.");
    expect(text(409, "garmin_on_phone")).toBe("Your Garmin key is on your phone. Remove it in the app first.");
    expect(text(409, "too_old")).toBe("This run ended more than 7 days ago, so it can't claim land.");
    expect(text(503, "unavailable")).toBe("The server is restarting. Try again in a moment.");
    expect(text(502, "http_502")).toBe("No connection. Try again later.");
    expect(text(503, "claim_failed")).toContain("right now");
    expect(garminErrorText(new ApiError(0, "network", "Failed to fetch"))).toBe("No connection. Try again later.");
    expect(garminErrorText(new Error("boom"))).toBe("No connection. Try again later.");
  });
});

describe("connecting from the Import screen", () => {
  it("offers Garmin while the host does and my key is nowhere", () => {
    expect(garminConnectable({ offered: true, place: "none" })).toBe(true);
    expect(garminConnectable({ offered: true })).toBe(true);
    expect(garminConnectable(onServer({}))).toBe(false);
    expect(garminConnectable({ offered: true, place: "phone" })).toBe(false);
    expect(garminConnectable({ offered: false, place: "none" })).toBe(false);
    expect(garminConnectable(null)).toBe(false);
  });
});
