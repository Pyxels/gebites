import { describe, expect, it } from "vitest";
import { formatDayTime, ordinal } from "./format";
import {
  agingLine,
  existed,
  isAfterSeen,
  monthAge,
  monthStartDue,
  monthStartText,
  recapDue,
  recapParts,
  shownMonthStart,
  winnerLine,
} from "./recap";
import type { MonthStartDto, RecapDto } from "./types";

const BERLIN = "Europe/Berlin";
/** Dec 1, 2026, 00:00 in Berlin */
const DEC = Date.UTC(2026, 10, 30, 23);
const HOUR = 3_600_000;

const breakdown = {
  land: 21_976.4,
  agingCost: 0,
  groupBonus: 0,
  stealBonus: 111.2,
  landmarks: 476.9,
  landTenths: 219_760,
  agingCostTenths: 0,
  groupBonusTenths: 0,
  stealBonusTenths: 1_110,
  landmarksTenths: 4_760,
};

describe("whether I was in last month", () => {
  it("reads a server's answer without the key as yes", () => {
    // As the server sent it while the key was left out at its default
    const start = JSON.parse('{"season":"2026-11","finalAtMs":1796252400000}') as MonthStartDto;
    expect(existed(start)).toBe(true);
    expect(shownMonthStart(start, "2026-11")).toBe(start);
    const recap = JSON.parse('{"season":"2026-11","podium":[]}') as RecapDto;
    expect(existed(recap)).toBe(true);
    expect(existed({ ...recap, existed: true })).toBe(true);
  });

  it("shows no card to a player who joined after it ended, or for another month", () => {
    const start = JSON.parse('{"season":"2026-11","finalAtMs":1796252400000,"existed":false}') as MonthStartDto;
    expect(existed(start)).toBe(false);
    expect(shownMonthStart(start, "2026-11")).toBeNull();
    expect(shownMonthStart({ ...start, existed: true }, "2026-10")).toBeNull();
    expect(shownMonthStart({ ...start, existed: true }, null)).toBeNull();
    expect(shownMonthStart(null, "2026-11")).toBeNull();
  });
});

describe("the new month's card", () => {
  it("tells that my land stays mine only when I hold some", () => {
    expect(monthStartText("January", true)).toContain("Your land stays yours");
    expect(monthStartText("January", false)).not.toContain("Your land");
    expect(monthStartText("January", false)).toContain("scoring for January right away");
  });
});

describe("the recap", () => {
  it("opens by itself once last month is final, once", () => {
    // November is final on Dec 3, 00:00 in Berlin
    expect(recapDue(DEC + 48 * HOUR - 1, null)).toBeNull();
    expect(recapDue(DEC + 48 * HOUR, null)).toBe("2026-11");
    expect(recapDue(DEC + 20 * 24 * HOUR, "2026-10")).toBe("2026-11");
    expect(recapDue(DEC + 20 * 24 * HOUR, "2026-11")).toBeNull();
    expect(recapDue(DEC + 20 * 24 * HOUR, "2026-12")).toBeNull();
    expect(isAfterSeen("2026-11", "garbage")).toBe(true);
  });

  it("shows the new month's card while last month is provisional", () => {
    expect(monthStartDue(DEC - 1, null)).toBeNull();
    expect(monthStartDue(DEC, null)).toBe("2026-11");
    expect(monthStartDue(DEC + 47 * HOUR, "2026-10")).toBe("2026-11");
    expect(monthStartDue(DEC + 47 * HOUR, "2026-11")).toBeNull();
    expect(monthStartDue(DEC + 48 * HOUR, null)).toBeNull();
  });

  it("says where my points came from", () => {
    const { parts, aging } = recapParts(breakdown, 225_630);
    expect(parts.map((p) => p.text)).toEqual(["Land 21,976", "+476 landmarks", "+111 steal"]);
    expect(parts.map((p) => p.tenths)).toEqual([219_760, 4_760, 1_110]);
    expect(aging).toBeNull();
    const aged = recapParts({ ...breakdown, agingCostTenths: 340 }, 225_630);
    expect(aged.aging).toBe("−34 aged");
    // Below 10 points with one decimal
    const small = recapParts({ ...breakdown, landTenths: 42, landmarksTenths: 0, stealBonusTenths: 5 }, 47);
    expect(small.parts.map((p) => p.text)).toEqual(["Land 4.2", "+0.5 steal"]);
  });

  it("tells what ages next and who won", () => {
    const step = { m2: 12_080_000, percent: 75, atMs: Date.UTC(2027, 0, 9, 10) };
    expect(agingLine(step, DEC, BERLIN)).toEqual({
      lead: "Your 1208 ha ages to 75 % on Jan 9, 2027.",
      rest: "Run a loop around it again to keep it at full points.",
    });
    expect(agingLine({ ...step, percent: 50 }, Date.UTC(2027, 0, 2), BERLIN).rest).toBe(
      "Run a loop around it again to bring it back to full points.",
    );
    expect(winnerLine("Ann", false, "2026-12", 225_620)).toBe("Ann won December with 22,562 points");
    expect(winnerLine("You", true, "2026-12", 10)).toBe("You won December with 1 point");
    expect(monthAge(Date.UTC(2027, 0, 3, 9))).toBe("January is 2 days old");
    expect(monthAge(Date.UTC(2027, 0, 1, 9))).toBe("January has just begun");
  });

  it("reads the lock time and ranks as the card says them", () => {
    expect(formatDayTime(Date.UTC(2027, 0, 2, 23), BERLIN)).toBe("Sun, Jan 3, 00:00");
    expect([1, 2, 3, 4, 11, 12, 13, 21, 22, 101].map(ordinal)).toEqual([
      "1st",
      "2nd",
      "3rd",
      "4th",
      "11th",
      "12th",
      "13th",
      "21st",
      "22nd",
      "101st",
    ]);
  });
});
