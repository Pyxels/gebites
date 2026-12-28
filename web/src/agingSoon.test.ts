import { describe, expect, it } from "vitest";
import { agingLineOf, aroundOf, fillNow, isQuiet, outlineOf, stepsOf, withQuiet } from "./agingSoon";
import { agedPastel, playerColor } from "./palette";
import type { AgingStepDto } from "./types";

const DAY = 86_400_000;
const NOW = Date.UTC(2026, 11, 28, 12);
const step = (days: number, percent = 75, fromMs = NOW + (days - 30) * DAY): AgingStepDto => ({
  m2: 124_000,
  percent,
  atMs: NOW + days * DAY,
  fromMs,
});

describe("land about to age", () => {
  it("takes every step still to come, and the one of an older server", () => {
    expect(stepsOf({ lastSeq: 1, aging: step(1), agingSoon: [step(-1), step(1), step(2)] }, NOW)).toHaveLength(2);
    expect(stepsOf({ lastSeq: 1, aging: step(1) }, NOW)).toHaveLength(1);
    expect(stepsOf({ lastSeq: 1 }, NOW)).toEqual([]);
    expect(stepsOf(null, NOW)).toEqual([]);
  });

  it("says the soonest and how many follow", () => {
    expect(agingLineOf([], NOW)).toBeNull();
    expect(agingLineOf([step(1)], NOW)).toEqual({ text: "12.4 ha → 75 % on Dec 29", more: null });
    expect(agingLineOf([step(1), step(2), step(3)], NOW)?.more).toBe("and 2 more");
  });

  it("keeps land let age quiet at its next step too, until a new claim", () => {
    const quiet = withQuiet([], step(1), true, NOW);
    expect(isQuiet(step(1), quiet)).toBe(true);
    expect(isQuiet(step(31, 50, step(1).fromMs), quiet)).toBe(true);
    expect(isQuiet(step(2), quiet)).toBe(false);
    expect(withQuiet(quiet, step(1), false, NOW)).toEqual([]);
  });

  it("forgets quiet land without a step left, and leaves land of an older server alone", () => {
    expect(withQuiet([NOW - 121 * DAY, NOW - 119 * DAY], step(1), false, NOW)).toEqual([NOW - 119 * DAY]);
    const old = { ...step(1), fromMs: undefined };
    expect(withQuiet([5], old, true, NOW)).toEqual([5]);
    expect(isQuiet(old, [5])).toBe(false);
  });

  it("draws the land as it is now, in its box", () => {
    expect(fillNow(playerColor(0), step(1, 50))).toBe(agedPastel(playerColor(0), 75));
    const square = [
      [0, 0],
      [2, 0],
      [2, 1],
      [0, 1],
      [0, 0],
    ];
    const land = { ...step(1), polygons: [[square]], bounds: [0, 0, 2, 1] } as AgingStepDto;
    expect(outlineOf(land, 40)).toBe("M0.0 30.0L40.0 30.0L40.0 10.0L0.0 10.0L0.0 30.0Z");
    expect(outlineOf(step(1), 40)).toBeNull();
    expect(aroundOf(land)).toEqual([-1, -0.5, 3, 1.5]);
    expect(aroundOf(step(1))).toBeNull();
  });
});
