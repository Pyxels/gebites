import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "./api";
import {
  canPolarCheckNow,
  polarCheckNowAtMs,
  polarConnectable,
  polarErrorText,
  polarImportsOpen,
  polarPollDelay,
  polarReturnOf,
  polarReturnText,
  polarRowTitle,
  polarSportName,
  polarStatusText,
  takePolarReturn,
} from "./polar";
import { PolarErrors, PolarReturn, type PolarExerciseDto, type PolarStateDto } from "./types";

const BERLIN = "Europe/Berlin";
// Dec 7, 2026, 21:47 in Berlin
const CHECKED = Date.UTC(2026, 11, 7, 20, 47);
const NOW = CHECKED + 10 * 60_000;

const exercise = (outcome: string, more: Partial<PolarExerciseDto> = {}): PolarExerciseDto => ({
  id: "aQlC83",
  startMs: Date.UTC(2026, 11, 7, 17, 30),
  endMs: Date.UTC(2026, 11, 7, 18, 10),
  sport: "RUNNING",
  outcome,
  ...more,
});

const connected = (more: Partial<PolarStateDto>): PolarStateDto => ({ offered: true, connected: true, ...more });

describe("the Polar status line", () => {
  it("says when it checked and what came of it", () => {
    const s = connected({
      status: "ok",
      lastCheckedMs: CHECKED,
      activities: [exercise("imported"), exercise("imported"), exercise("skipped_duplicate"), exercise("no_gps")],
    });
    expect(polarStatusText(s, NOW, BERLIN)).toBe("Checked Dec 7, 21:47 · 2 imported, 1 skipped");
  });

  it("says Checking while a check runs", () => {
    expect(polarStatusText(connected({ status: "failing", checking: true }), NOW, BERLIN)).toBe("Checking Polar…");
  });

  it("says in plain words what is wrong, and when it tries again", () => {
    const next = Date.UTC(2026, 11, 7, 21, 30);
    expect(polarStatusText(connected({}), NOW, BERLIN)).toBe("Connected, not checked yet");
    expect(polarStatusText(connected({ status: "rate_limited", nextCheckMs: next }), NOW, BERLIN)).toBe(
      "Polar is busy, trying again at 22:30",
    );
    expect(polarStatusText(connected({ status: "failing", nextCheckMs: next }), NOW, BERLIN)).toBe(
      "Polar did not answer, trying again at 22:30",
    );
    expect(polarStatusText(connected({ status: "revoked" }), NOW, BERLIN)).toBe(
      "Polar withdrew the access. Connect again to go on importing.",
    );
    expect(polarStatusText(connected({ status: "consents" }), NOW, BERLIN)).toBe(
      "Polar's consents are not accepted. Accept them in Polar Flow, then connect again.",
    );
  });
});

describe("Check now and importing by hand", () => {
  it("is offered when connected and not checked for a few minutes", () => {
    expect(canPolarCheckNow(connected({ status: "ok", lastCheckedMs: CHECKED }), NOW)).toBe(true);
    expect(canPolarCheckNow(connected({}), NOW)).toBe(true);
    expect(canPolarCheckNow(connected({ status: "ok", lastCheckedMs: NOW - 60_000 }), NOW)).toBe(false);
    expect(polarCheckNowAtMs(connected({ lastCheckedMs: NOW - 60_000 }))).toBe(NOW + 4 * 60_000);
  });

  it("is not offered while checking, stopped, waiting for Polar, not connected or not offered", () => {
    expect(canPolarCheckNow(connected({ checking: true }), NOW)).toBe(false);
    expect(canPolarCheckNow(connected({ status: "revoked" }), NOW)).toBe(false);
    expect(canPolarCheckNow(connected({ status: "consents" }), NOW)).toBe(false);
    expect(canPolarCheckNow(connected({ status: "rate_limited", nextCheckMs: NOW + 60_000 }), NOW)).toBe(false);
    expect(canPolarCheckNow(connected({ status: "rate_limited", nextCheckMs: NOW - 60_000 }), NOW)).toBe(true);
    expect(canPolarCheckNow({ offered: true, connected: false }, NOW)).toBe(false);
    expect(canPolarCheckNow(connected({ offered: false }), NOW)).toBe(false);
  });

  it("imports by hand only while Polar takes the access and no check runs", () => {
    expect(polarImportsOpen(connected({ status: "ok" }), NOW)).toBe(true);
    expect(polarImportsOpen(connected({ status: "ok", checking: true }), NOW)).toBe(false);
    expect(polarImportsOpen(connected({ status: "revoked" }), NOW)).toBe(false);
    expect(polarImportsOpen({ offered: true }, NOW)).toBe(false);
  });
});

describe("an exercise's row", () => {
  it("names runs, walks and hikes from Polar's sports", () => {
    for (const s of ["RUNNING", "TRAIL_RUNNING", "TREADMILL_RUNNING", "ORIENTEERING", "running"]) {
      expect(polarSportName(s)).toBe("Run");
    }
    expect(polarSportName("WALKING")).toBe("Walk");
    expect(polarSportName("NORDIC_WALKING")).toBe("Walk");
    expect(polarSportName("HIKING")).toBe("Hike");
    expect(polarSportName("MOUNTAINEERING")).toBe("Hike");
  });

  it("credits Polar, with times and distance", () => {
    const e = exercise("imported", { sport: "HIKING", distanceM: 5_230 });
    expect(polarRowTitle(e, NOW, BERLIN)).toBe("Hike from Polar · Dec 7, 18:30–19:10 · 5.23 km");
    expect(polarRowTitle(exercise("no_gps"), NOW, BERLIN)).toBe("Run from Polar · Dec 7, 18:30–19:10");
  });
});

describe("the errors of the Polar routes", () => {
  it("has words for every code a player can meet", () => {
    const codes = Object.values(PolarErrors).filter((c) => c !== PolarErrors.BAD_SIGNATURE);
    const generic = polarErrorText(new ApiError(400, "something_else", ""));
    for (const code of codes) {
      expect(polarErrorText(new ApiError(409, code, "raw")), code).not.toBe(generic);
    }
    expect(polarErrorText(new ApiError(409, PolarErrors.CONNECTED, ""))).toBe("Polar is connected already.");
  });

  it("says when the server did not answer", () => {
    expect(polarErrorText(new ApiError(0, "network", ""))).toBe("No connection. Try again later.");
    expect(polarErrorText(new ApiError(503, "unavailable", ""))).toBe(
      "The server is restarting. Try again in a moment.",
    );
    expect(polarErrorText(new Error("boom"))).toBe("No connection. Try again later.");
  });
});

describe("asking again for the state", () => {
  it("backs off while a check runs", () => {
    expect(polarPollDelay(connected({ checking: true }), 0, NOW)).toBe(3_000);
    expect(polarPollDelay(connected({ checking: true }), 9, NOW)).toBe(30_000);
  });

  it("asks shortly after the next planned check, and not when stopped or long overdue", () => {
    expect(polarPollDelay(connected({ nextCheckMs: NOW + 60 * 60_000 }), 0, NOW)).toBe(60 * 60_000 + 5_000);
    expect(polarPollDelay(connected({ nextCheckMs: NOW - 10 * 60_000 }), 0, NOW)).toBeNull();
    expect(polarPollDelay(connected({ status: "revoked", nextCheckMs: NOW + 60_000 }), 0, NOW)).toBeNull();
    expect(polarPollDelay({ offered: true, connected: false }, 0, NOW)).toBeNull();
  });
});

describe("coming back from Polar's page", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("reads how it went from the address' hash", () => {
    expect(polarReturnOf("#polar=connected")).toBe(PolarReturn.CONNECTED);
    expect(polarReturnOf("#polar=denied")).toBe(PolarReturn.DENIED);
    expect(polarReturnOf("polar=expired")).toBe(PolarReturn.EXPIRED);
    expect(polarReturnOf("#polar=consents")).toBe(PolarReturn.CONSENTS);
    expect(polarReturnOf("#polar=something_new")).toBe(PolarReturn.FAILED);
    expect(polarReturnOf("#pair=abcd2345")).toBeNull();
    expect(polarReturnOf("")).toBeNull();
  });

  it("says each outcome in words", () => {
    expect(polarReturnText(PolarReturn.CONNECTED)).toBe("Polar is connected. New runs come in by themselves.");
    const texts = Object.values(PolarReturn).map(polarReturnText);
    expect(new Set(texts).size).toBe(texts.length);
  });

  it("takes it out of the address, keeping the path and query", () => {
    const replaceState = vi.fn();
    vi.stubGlobal("location", { hash: "#polar=connected", pathname: "/", search: "?x=1" });
    vi.stubGlobal("history", { state: null, replaceState });
    expect(takePolarReturn()).toBe("connected");
    expect(replaceState).toHaveBeenCalledWith(null, "", "/?x=1");
  });

  it("leaves another address alone", () => {
    const replaceState = vi.fn();
    vi.stubGlobal("location", { hash: "#pair=abcd2345", pathname: "/", search: "" });
    vi.stubGlobal("history", { state: null, replaceState });
    expect(takePolarReturn()).toBeNull();
    expect(replaceState).not.toHaveBeenCalled();
  });
});

describe("connecting from the Import screen", () => {
  it("offers Polar while the host does and I am not connected", () => {
    expect(polarConnectable({ offered: true })).toBe(true);
    expect(polarConnectable({ offered: true, connected: false })).toBe(true);
    expect(polarConnectable(connected({}))).toBe(false);
    expect(polarConnectable({ offered: false })).toBe(false);
    expect(polarConnectable(undefined)).toBe(false);
  });
});
