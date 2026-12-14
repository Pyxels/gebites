import { describe, expect, it } from "vitest";
import { agingEffect, breakdownLines, formatBonusPoints, formatPart, groupEffect, stealEffect } from "./format";
import { agedPastel, agedWhite, lighten, playerColor } from "./palette";

const UTC = "UTC";
const NOW = Date.UTC(2027, 0, 20, 12);
const day = (m: number, d: number, y = 2027) => Date.UTC(y, m - 1, d, 9, 30);

describe("aging chip", () => {
  it("shows the reduction and the next step", () => {
    const effect = agingEffect(
      { agingPercent: 75, agingSinceMs: day(1, 6), nextAgingPercent: 50, nextAgingAtMs: day(2, 5) },
      NOW,
      UTC,
    );
    expect(effect).toEqual({ kind: "aging", text: "−25 % aged", detail: "−50 % from Feb 5" });
  });

  it("shows only fresh land's first step, without a chip", () => {
    const effect = agingEffect(
      { agingPercent: 100, agingSinceMs: day(1, 18), nextAgingPercent: 75, nextAgingAtMs: day(2, 17) },
      NOW,
      UTC,
    );
    expect(effect).toEqual({ kind: "aging", detail: "−25 % from Feb 17" });
  });

  it("has no next step at the floor", () => {
    expect(agingEffect({ agingPercent: 10, agingSinceMs: day(12, 3, 2026) }, NOW, UTC)).toEqual({
      kind: "aging",
      text: "−90 % aged",
    });
  });

  it("is left out when an older server sends no aging", () => {
    expect(agingEffect({}, NOW, UTC)).toBeNull();
  });
});

describe("bonus chips", () => {
  it("shows the group bonus with its runners", () => {
    expect(groupEffect(10, 3)).toEqual({ kind: "bonus", text: "+10 % group", detail: "3 runners" });
    expect(groupEffect(20, 6)).toEqual({ kind: "bonus", text: "+20 % group", detail: "6 runners" });
  });

  it("shows no group bonus for solo land", () => {
    expect(groupEffect(0, 1)).toBeNull();
    expect(groupEffect(undefined, undefined)).toBeNull();
  });

  it("shows the steal bonus as points are shown", () => {
    expect(stealEffect(12.37)).toEqual({ kind: "bonus", text: "+12 steal" });
    expect(stealEffect(0.45)).toEqual({ kind: "bonus", text: "+0.4 steal" });
    expect(stealEffect(1234.5)).toEqual({ kind: "bonus", text: "+1,234 steal" });
    expect(stealEffect(0)).toBeNull();
    expect(stealEffect(undefined)).toBeNull();
  });

  it("floors bonus points like the score", () => {
    expect(formatBonusPoints(9.99)).toBe("+9.9");
    expect(formatBonusPoints(10)).toBe("+10");
  });
});

describe("breakdown", () => {
  const zero = { landTenths: 0, agingCostTenths: 0, groupBonusTenths: 0, stealBonusTenths: 0, landmarksTenths: 0 };

  it("shows whole points next to a score of 10 or more, with what aging cost next to land", () => {
    const lines = breakdownLines(
      { landTenths: 1200, agingCostTenths: 340, groupBonusTenths: 90, stealBonusTenths: 60, landmarksTenths: 400 },
      1750,
    );
    expect(lines).toEqual([
      { label: "Land", points: "120", note: "−34 aged" },
      { label: "Group bonus", points: "+9", bonus: true },
      { label: "Steal bonus", points: "+6", bonus: true },
      { label: "Landmarks", points: "40" },
    ]);
  });

  it("shows one decimal next to a score below 10", () => {
    const lines = breakdownLines({ ...zero, landTenths: 42, agingCostTenths: 5, stealBonusTenths: 13 }, 55);
    expect(lines).toEqual([
      { label: "Land", points: "4.2", note: "−0.5 aged" },
      { label: "Steal bonus", points: "+1.3", bonus: true },
    ]);
  });

  it("shows land alone when nothing aged and no bonus was paid", () => {
    expect(breakdownLines({ ...zero, landTenths: 30 }, 30)).toEqual([{ label: "Land", points: "3.0" }]);
  });

  it("uses thousands separators above 1,000 points", () => {
    expect(formatPart(12_840, 13_000)).toBe("1,284");
    expect(formatPart(0, 13_000)).toBe("0");
    expect(formatPart(7, 50)).toBe("0.7");
  });
});

describe("aged land colours", () => {
  it("mixes more white in at each step", () => {
    const steps = [100, 75, 50, 25, 10].map(agedWhite);
    expect(steps[0]).toBe(0);
    for (let i = 1; i < steps.length; i++) expect(steps[i]!).toBeGreaterThan(steps[i - 1]!);
    // Still the player's pastel, not white
    expect(steps[4]!).toBeLessThan(0.6);
  });

  it("keeps fresh land in its pastel and lightens aged land", () => {
    const blue = playerColor(0);
    expect(agedPastel(blue, 100)).toBe(blue.pastel);
    expect(agedPastel(blue, undefined)).toBe(blue.pastel);
    expect(lighten("#000000", 0.5)).toBe("#808080");
    expect(agedPastel(blue, 50)).not.toBe(blue.pastel);
  });
});
