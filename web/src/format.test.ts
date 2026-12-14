import { describe, expect, it } from "vitest";
import {
  approvals,
  chipInitials,
  formatDay,
  formatDuration,
  formatHa,
  formatKm,
  formatPoints,
  formatPointsCompact,
  formatRowPoints,
  formatRunTime,
  formatSeason,
  formatShortDay,
  formatWholePoints,
  initialOf,
  joinNames,
  parseSeason,
  previousSeason,
  runSourceText,
  seasonEndMs,
  seasonEndsIn,
  seasonKey,
  seasonOf,
  seasonStartMs,
  timeLeft,
} from "./format";

const BERLIN = "Europe/Berlin";

describe("numbers", () => {
  it("formats hectares as the app does", () => {
    expect(formatHa(4_200)).toBe("0.42");
    // As the app: 9.9999 ha is below 10, so two decimals
    expect(formatHa(99_999)).toBe("10.00");
    expect(formatHa(124_000)).toBe("12.4");
    expect(formatHa(1_860_000)).toBe("186");
    expect(formatHa(0)).toBe("0.00");
  });

  it("shows one decimal below 10 points", () => {
    expect(formatPoints(3)).toBe("0.3");
    expect(formatPoints(99)).toBe("9.9");
    expect(formatPoints(100)).toBe("10");
    expect(formatPoints(12_840)).toBe("1,284");
  });

  it("shows a standings row's tenths when the server sends them", () => {
    expect(formatRowPoints({ points: 4, shownTenths: 47 })).toBe("4.7");
    expect(formatRowPoints({ points: 1284, shownTenths: 12_840 })).toBe("1,284");
    expect(formatRowPoints({ points: 4 })).toBe("4");
  });

  it("formats whole points and compacts large ones", () => {
    expect(formatWholePoints(7.9)).toBe("7");
    expect(formatWholePoints(1284)).toBe("1,284");
    expect(formatPointsCompact(9_999)).toBe("9,999");
    expect(formatPointsCompact(12_345)).toBe("12.3k");
    expect(formatPointsCompact(2_345_678)).toBe("2.3M");
  });

  it("formats distance and duration", () => {
    expect(formatKm(3_274)).toBe("3.27");
    expect(formatDuration(65_000)).toBe("1:05");
    expect(formatDuration(3_725_000)).toBe("1:02:05");
  });
});

describe("dates", () => {
  // Sun, Dec 6, 2026, 21:47 in Berlin (UTC+1)
  const at = Date.UTC(2026, 11, 6, 20, 47);

  it("writes moments short, with the year only outside this one", () => {
    expect(formatRunTime(at, at, BERLIN)).toBe("Dec 6, 21:47");
    expect(formatRunTime(at, Date.UTC(2027, 0, 2), BERLIN)).toBe("Dec 6, 2026, 21:47");
    expect(formatRunTime(Date.UTC(2026, 6, 1, 0, 5), at, BERLIN)).toBe("Jul 1, 02:05");
    expect(formatRunTime(at, at, "UTC")).toBe("Dec 6, 20:47");
  });

  it("writes days for lists", () => {
    expect(formatShortDay(at, at, BERLIN)).toBe("Dec 6");
    expect(formatShortDay(at, Date.UTC(2027, 0, 2), BERLIN)).toBe("Dec 6, 2026");
  });

  it("writes days for headers", () => {
    expect(formatDay(at, BERLIN)).toBe("Sun, Dec 6, 2026");
  });

  it("says the time left of a proposal", () => {
    expect(timeLeft(at + 3.5 * 86_400_000, at)).toBe("4 days left");
    expect(timeLeft(at + 86_400_000, at)).toBe("1 day left");
    expect(timeLeft(at + 5 * 3_600_000 - 1, at)).toBe("5 hours left");
    expect(timeLeft(at, at)).toBe("1 hour left");
    expect(approvals(1, 2)).toBe("1 of 2 approvals");
  });
});

describe("seasons", () => {
  it("follow German time", () => {
    // 23:30 UTC on Nov 30 is already December in Berlin
    expect(seasonOf(Date.UTC(2026, 10, 30, 23, 30))).toEqual({ year: 2026, month: 12 });
    expect(seasonStartMs({ year: 2026, month: 12 })).toBe(Date.UTC(2026, 10, 30, 23, 0));
    // Summer time: midnight is 22:00 UTC
    expect(seasonStartMs({ year: 2026, month: 7 })).toBe(Date.UTC(2026, 5, 30, 22, 0));
    expect(seasonEndMs({ year: 2026, month: 12 })).toBe(Date.UTC(2026, 11, 31, 23, 0));
  });

  it("parse, step and name", () => {
    expect(parseSeason("2026-12")).toEqual({ year: 2026, month: 12 });
    expect(parseSeason("2026-13")).toBeNull();
    expect(seasonKey(previousSeason({ year: 2027, month: 1 }))).toBe("2026-12");
    expect(formatSeason({ year: 2026, month: 12 })).toBe("December 2026");
  });

  it("count the days to the end", () => {
    const dec = { year: 2026, month: 12 };
    expect(seasonEndsIn(dec, Date.UTC(2026, 11, 31, 12))).toBe("Ends today");
    expect(seasonEndsIn(dec, Date.UTC(2026, 11, 30, 12))).toBe("Ends in 1 day");
    expect(seasonEndsIn(dec, Date.UTC(2026, 11, 14, 12))).toBe("Ends in 17 days");
  });
});

describe("names", () => {
  it("takes whole characters as initials", () => {
    expect(initialOf(" lena")).toBe("L");
    expect(initialOf("👍🏽 Max")).toBe("👍🏽");
    expect(initialOf("")).toBe("");
    expect(chipInitials(["Ann", "Bob"])).toBe("AB");
    expect(chipInitials(["Ann", "Bob", "Cat"])).toBe("A+2");
  });

  it("joins names", () => {
    expect(joinNames(["Ann"])).toBe("Ann");
    expect(joinNames(["Ann", "Bob"])).toBe("Ann and Bob");
    expect(joinNames(["Ann", "Bob", "Cat"])).toBe("Ann, Bob and Cat");
  });
});

describe("story formats", () => {
  const tz = "Europe/Berlin";
  const at = (iso: string) => Date.parse(iso);
  it("writes distances, paces and hold ranges as the app", async () => {
    const { formatDistance, formatPace, formatHoldRange, shownTenths } = await import("./format");
    expect(formatDistance(91.4)).toBe("91 m");
    expect(formatDistance(1270)).toBe("1.27 km");
    expect(formatPace(342_000)).toBe("5:42 /km");
    const now = at("2026-12-14T12:00:00Z");
    expect(formatHoldRange(at("2026-11-04T10:00:00Z"), at("2026-12-04T10:00:00Z"), now, tz)).toBe("Nov 4 – Dec 4");
    expect(formatHoldRange(at("2026-12-06T19:32:00Z"), at("2026-12-06T19:47:00Z"), now, tz)).toBe(
      "Dec 6, 20:32 – 20:47",
    );
    expect(formatHoldRange(at("2026-12-06T22:50:00Z"), at("2026-12-06T23:10:00Z"), now, tz)).toBe(
      "Dec 6, 23:50 – Dec 7, 00:10",
    );
    expect(formatHoldRange(at("2026-12-04T10:00:00Z"), null, now, tz)).toBe("since Dec 4");
    expect(formatHoldRange(at("2025-12-04T10:00:00Z"), at("2026-01-04T10:00:00Z"), now, tz)).toBe(
      "Dec 4, 2025 – Jan 4, 2026",
    );
    expect(shownTenths(9.96)).toBe(99);
    expect(shownTenths(12.7)).toBe(120);
  });
});

describe("where a run came from", () => {
  it("names Polar and Garmin for runs the server fetched", () => {
    expect(runSourceText(true, "polar")).toBe("Imported from Polar");
    expect(runSourceText(true, "garmin")).toBe("Imported from Garmin");
  });

  it("says Imported or Recorded otherwise, also for a source it does not know", () => {
    expect(runSourceText(true)).toBe("Imported");
    expect(runSourceText(true, "strava")).toBe("Imported");
    expect(runSourceText(false)).toBe("Recorded");
    expect(runSourceText(undefined)).toBe("Recorded");
  });
});
