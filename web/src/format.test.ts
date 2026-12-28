import { describe, expect, it } from "vitest";
import {
  approvals,
  rejections,
  chipInitials,
  formatDay,
  formatDuration,
  deleteRunText,
  deletionLine,
  formatFinalDay,
  formatHa,
  formatTimeLeft,
  hasPoints,
  rankText,
  runSourceLine,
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
  landColumn,
  parseSeason,
  previousSeason,
  runRowLabel,
  runSourceText,
  seasonEndMs,
  seasonDaysChip,
  seasonDaysSpoken,
  seasonKey,
  seasonOf,
  seasonStartMs,
  gapText,
  rivalsOf,
  stripOpensPlayer,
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
    // Thousands grouped as the points are; no land is a plain 0
    expect(formatHa(10_030_000)).toBe("1,003");
    expect(formatHa(0)).toBe("0");
    expect(formatHa(40)).toBe("0");
    expect(formatHa(60)).toBe("0.01");
  });

  it("shows no points as 0 and no rank for them", () => {
    expect(formatPoints(0)).toBe("0");
    expect(formatRowPoints({ points: 0, shownTenths: 0 })).toBe("0");
    expect(formatRowPoints({ points: 0 })).toBe("0");
    expect(rankText({ rank: 4, points: 0, shownTenths: 0 })).toBe("–");
    expect(rankText({ rank: 4, points: 0 })).toBe("–");
    expect(rankText({ rank: 3, points: 0, shownTenths: 4 })).toBe("3");
    expect(hasPoints({ points: 0, shownTenths: 4 })).toBe(true);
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
    // In full up to 99,999, so the strip keeps one precision
    expect(formatPointsCompact(22_562)).toBe("22,562");
    expect(formatPointsCompact(99_999)).toBe("99,999");
    expect(formatPointsCompact(123_456)).toBe("123.4k");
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

  it("writes moments short, with the year only more than about eleven months away", () => {
    expect(formatRunTime(at, at, BERLIN)).toBe("Dec 6, 21:47");
    // A few weeks into the next year: still without it
    expect(formatRunTime(at, Date.UTC(2027, 0, 20), BERLIN)).toBe("Dec 6, 21:47");
    expect(formatRunTime(at, Date.UTC(2027, 11, 1), BERLIN)).toBe("Dec 6, 2026, 21:47");
    expect(formatRunTime(Date.UTC(2026, 6, 1, 0, 5), at, BERLIN)).toBe("Jul 1, 02:05");
    expect(formatRunTime(at, at, "UTC")).toBe("Dec 6, 20:47");
  });

  it("writes days for lists", () => {
    expect(formatShortDay(at, at, BERLIN)).toBe("Dec 6");
    expect(formatShortDay(at, Date.UTC(2027, 0, 2), BERLIN)).toBe("Dec 6");
    expect(formatShortDay(at, Date.UTC(2028, 0, 2), BERLIN)).toBe("Dec 6, 2026");
  });

  it("says how long is left", () => {
    expect(formatTimeLeft(at + 33 * 3_600_000, at)).toBe("33 h");
    expect(formatTimeLeft(at + 33 * 3_600_000, at, true)).toBe("33 hours");
    expect(formatTimeLeft(at + 3_600_000, at, true)).toBe("1 hour");
    expect(formatTimeLeft(at + 45 * 60_000 - 1, at)).toBe("45 min");
    expect(formatTimeLeft(at + 60_000, at, true)).toBe("1 minute");
    expect(formatTimeLeft(at, at)).toBe("1 min");
    expect(formatFinalDay(Date.UTC(2027, 0, 2, 23), Date.UTC(2027, 0, 20))).toBe("Jan 3");
  });

  it("writes days for headers", () => {
    expect(formatDay(at, BERLIN)).toBe("Sun, Dec 6, 2026");
  });

  it("says the time left of a proposal", () => {
    expect(timeLeft(at + 3.5 * 86_400_000, at)).toBe("4 d left");
    expect(timeLeft(at + 86_400_000, at)).toBe("1 d left");
    expect(timeLeft(at + 5 * 3_600_000 - 1, at)).toBe("5 h left");
    expect(timeLeft(at, at)).toBe("1 h left");
    expect(approvals(1, 2)).toBe("1 of 2 approvals");
    expect(rejections(1, 2)).toBe("1 of 2 rejections");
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
    expect(seasonDaysChip(dec, Date.UTC(2026, 11, 31, 12))).toBe("Last day");
    expect(seasonDaysChip(dec, Date.UTC(2026, 11, 30, 12))).toBe("1 d left");
    expect(seasonDaysChip(dec, Date.UTC(2026, 11, 14, 12))).toBe("17 d left");
    expect(seasonDaysSpoken(dec, Date.UTC(2026, 11, 14, 12))).toBe("17 days left");
    expect(seasonDaysSpoken(dec, Date.UTC(2026, 11, 30, 12))).toBe("1 day left");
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

  it("names the land story's run only when its runner holds none of the land", () => {
    const me = { name: "You", isMe: true };
    const bob = { name: "Bob", isMe: false };
    expect(runRowLabel(bob, true, 349_000)).toBe("Run · 34.9 ha");
    expect(runRowLabel(me, true)).toBe("Run");
    expect(runRowLabel(bob, false, 21_000)).toBe("Bob's run · 2.10 ha");
    expect(runRowLabel(bob, false)).toBe("Bob's run");
    expect(runRowLabel(me, false, 21_000)).toBe("Your run · 2.10 ha");
    expect(runRowLabel(me, false)).toBe("Your run");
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

  it("says in a run's detail where it came from and when it was uploaded", () => {
    const up = Date.UTC(2027, 0, 19, 8, 12);
    expect(runSourceLine(true, undefined, up, up)).toMatch(/^Imported · uploaded Jan 19, \d\d:12$/);
    expect(runSourceLine(false, undefined, undefined)).toBe("Recorded on a phone");
    expect(runSourceLine(true, "polar", undefined)).toBe("From Polar");
    expect(runSourceLine(true, "garmin", undefined)).toBe("From Garmin");
  });
});

describe("deleting a run", () => {
  // Jan 19, 2027, 09:12 in Berlin
  const up = Date.UTC(2027, 0, 19, 8, 12);

  it("says why it can no longer be deleted, and nothing while it can", () => {
    expect(deletionLine(up, undefined, up + 3_600_000)).toBeNull();
    // Uploaded on Dec 31: December is final before its 7 days are over
    const dec31 = Date.UTC(2026, 11, 31, 9);
    expect(deletionLine(dec31, undefined, dec31 + 3_600_000)).toBeNull();
    expect(deletionLine(dec31, undefined, Date.UTC(2027, 0, 3))).toBe("No longer deletable: December is final");
    expect(deletionLine(up, undefined, up + 8 * 86_400_000)).toBe("No longer deletable: uploaded over 7 days ago");
    expect(deletionLine(undefined, undefined, up)).toBeNull();
  });

  it("asks with what deleting does to this run, in two sentences within the dialog budget", () => {
    expect(deleteRunText(202_000, false, false)).toBe(
      "Its 20.2 ha go back and points are counted again. This can't be undone.",
    );
    const longest = deleteRunText(12_140_000, true, true);
    expect(longest).toBe(
      "Its 1,214 ha go back, the loop closed by hand too, and points are counted again. This can't be undone, but you can import it again.",
    );
    expect(longest.length).toBeLessThanOrEqual(140);
    expect(deleteRunText(0, false, true)).toBe(
      "It goes as if it never happened. This can't be undone, but you can import it again.",
    );
    expect(deleteRunText(0, false, false)).toBe("It goes as if it never happened. This can't be undone.");
  });
});

describe("standings columns", () => {
  it("puts the land in its own column, landmarks before it, a dash without land", () => {
    expect(landColumn({ areaM2: 10_032_000, bonusM2: 200_000 })).toEqual({
      hectares: "1,003 ha",
      landmarkHa: 20,
      spoken: "1,003 ha plus 20 ha from landmarks",
    });
    expect(landColumn({ areaM2: 125_000 })).toEqual({ hectares: "12.5 ha", landmarkHa: null, spoken: "12.5 ha" });
    // Nothing, or what would read "0 ha": the dash, read out as no land
    expect(landColumn({ areaM2: 0, bonusM2: 0 })).toEqual({ hectares: null, landmarkHa: null, spoken: "No land" });
    expect(landColumn({ areaM2: 10 }).hectares).toBeNull();
  });

  it("opens a strip card's player where there is land to frame, else the standings", () => {
    expect(stripOpensPlayer({ areaM2: 10_000 })).toBe(true);
    expect(stripOpensPlayer({ areaM2: 0 })).toBe(false);
    expect(stripOpensPlayer({ areaM2: 10 })).toBe(false);
  });
});

describe("the map's header", () => {
  const row = (playerId: string, points: number, shownTenths?: number) => ({
    playerId,
    name: playerId === "me" ? "Kim" : playerId,
    points,
    shownTenths,
  });

  it("says how far the next rank is", () => {
    expect(gapText([row("Tom", 2395), row("Lena", 1023), row("me", 1002)], "me")).toBe("21 behind Lena");
    expect(gapText([row("me", 64), row("Tom", 58)], "me")).toBe("6 ahead of Tom");
    expect(gapText([row("Tom", 58), row("me", 58)], "me")).toBe("level with Tom");
  });

  it("counts from the points as shown", () => {
    // 12.9 shows as 12, 9.4 as 9.4
    expect(gapText([row("Tom", 12.9, 129), row("me", 9.4, 94)], "me")).toBe("2.6 behind Tom");
  });

  it("has words without a rival or without points", () => {
    expect(gapText([row("me", 5), row("Tom", 0)], "me")).toBe("In the lead");
    expect(gapText([row("me", 5)], "me")).toBe("In the lead");
    expect(gapText([row("Tom", 5), row("me", 0)], "me")).toBe("No points yet");
    expect(gapText([row("Tom", 5)], "me")).toBe("No points yet");
  });

  it("shows the best two others, whatever my rank", () => {
    const rows = [row("Tom", 9), row("me", 8), row("Mia", 7), row("Ole", 6)];
    expect(rivalsOf(rows, "me").map((r) => r.playerId)).toEqual(["Tom", "Mia"]);
    expect(rivalsOf(rows, "Ole").map((r) => r.playerId)).toEqual(["Tom", "me"]);
  });
});
