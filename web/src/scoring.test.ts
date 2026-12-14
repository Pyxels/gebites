import { describe, expect, it } from "vitest";
import {
  agingText,
  breakdownLines,
  formatBonusPoints,
  formatPart,
  groupBonusText,
  runStealText,
  stealBonusText,
} from "./format";
import { agedPastel, agedWhite, lighten, playerColor } from "./palette";

const UTC = "UTC";
const NOW = Date.UTC(2027, 0, 20, 12);
const day = (m: number, d: number, y = 2027) => Date.UTC(y, m - 1, d, 9, 30);

describe("aging text", () => {
  it("names the step, since when and the next one", () => {
    const text = agingText(
      { agingPercent: 75, agingSinceMs: day(1, 6), nextAgingPercent: 50, nextAgingAtMs: day(2, 5) },
      NOW,
      UTC,
    );
    expect(text).toBe("Aging: 75 % since Jan 6 · 50 % from Feb 5");
  });

  it("names fresh land's first step", () => {
    const text = agingText(
      { agingPercent: 100, agingSinceMs: day(1, 18), nextAgingPercent: 75, nextAgingAtMs: day(2, 17) },
      NOW,
      UTC,
    );
    expect(text).toBe("Aging: 100 % since Jan 18 · 75 % from Feb 17");
  });

  it("has no next step at the floor", () => {
    expect(agingText({ agingPercent: 10, agingSinceMs: day(12, 3, 2026) }, NOW, UTC)).toBe(
      "Aging: 10 % since Dec 3, 2026",
    );
  });

  it("is left out when an older server sends no aging", () => {
    expect(agingText({}, NOW, UTC)).toBeNull();
  });
});

describe("bonus texts", () => {
  it("shows the group bonus with its runners", () => {
    expect(groupBonusText(10, 3)).toBe("Group bonus +10 % · 3 runners");
    expect(groupBonusText(20, 6)).toBe("Group bonus +20 % · 6 runners");
  });

  it("shows no group bonus for solo land", () => {
    expect(groupBonusText(0, 1)).toBeNull();
    expect(groupBonusText(undefined, undefined)).toBeNull();
  });

  it("shows the steal bonus as points are shown, with whom it came from", () => {
    expect(stealBonusText(12.37, ["Ann"])).toBe("Steal bonus +12 from Ann");
    expect(stealBonusText(0.45, ["you", "Bob"])).toBe("Steal bonus +0.4 from you and Bob");
    expect(stealBonusText(3, [])).toBe("Steal bonus +3.0");
    expect(stealBonusText(0, ["Ann"])).toBeNull();
    expect(stealBonusText(undefined)).toBeNull();
  });

  it("shows a run's steal bonus in points", () => {
    expect(runStealText(6.2)).toBe("Steal bonus +6.2 pts");
    expect(runStealText(1234.5)).toBe("Steal bonus +1,234 pts");
    expect(runStealText(0)).toBeNull();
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
      { label: "Land", points: "120", note: "aging −34" },
      { label: "Group bonus", points: "9" },
      { label: "Steal bonus", points: "6" },
      { label: "Landmarks", points: "40" },
    ]);
  });

  it("shows one decimal next to a score below 10", () => {
    const lines = breakdownLines({ ...zero, landTenths: 42, agingCostTenths: 5, stealBonusTenths: 13 }, 55);
    expect(lines).toEqual([
      { label: "Land", points: "4.2", note: "aging −0.5" },
      { label: "Steal bonus", points: "1.3" },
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
