import { describe, expect, it } from "vitest";
import {
  changeAfter,
  changeBefore,
  claimReached,
  floorMinute,
  indexAt,
  mergeChanges,
  nearestClaimTime,
  playStep,
  PLAY_STEP_MS,
  spreadLabels,
  valuesAt,
} from "./historyMath";

const M = 60_000;
const marks = [{ ms: 10 * M }, { ms: 20 * M }, { ms: 20 * M }, { ms: 50 * M }];

describe("history time", () => {
  it("counts the claims shown at a time", () => {
    expect(indexAt(marks, 0)).toBe(0);
    expect(indexAt(marks, 10 * M)).toBe(1);
    expect(indexAt(marks, 20 * M)).toBe(3);
    expect(indexAt(marks, 99 * M)).toBe(4);
  });

  it("finds the previous and next change", () => {
    expect(changeBefore(marks, 20 * M)).toBe(10 * M);
    expect(changeBefore(marks, 10 * M)).toBeNull();
    expect(changeAfter(marks, 20 * M)).toBe(50 * M);
    expect(changeAfter(marks, 50 * M)).toBeNull();
  });

  it("names the claim reached by a move", () => {
    expect(claimReached(marks, 0, 30 * M)).toBe(2);
    expect(claimReached(marks, 60 * M, 50 * M)).toBe(3);
    expect(claimReached(marks, 60 * M, 15 * M)).toBe(1);
    expect(claimReached(marks, 30 * M, 40 * M)).toBeNull();
  });

  it("snaps to a claim nearby", () => {
    expect(nearestClaimTime(marks, 21 * M, 2 * M)).toBe(20 * M);
    expect(nearestClaimTime(marks, 35 * M, 2 * M)).toBeNull();
  });

  it("plays a step at a time up to now", () => {
    expect(playStep(0, 10 * PLAY_STEP_MS)).toBe(PLAY_STEP_MS);
    expect(playStep(0, PLAY_STEP_MS / 2 + 30_000)).toBe(floorMinute(PLAY_STEP_MS / 2 + 30_000));
  });

  it("merges close claims into one bar in the colours of their leading players", () => {
    const bars = mergeChanges(
      [
        { ms: 0, playerId: "a" },
        { ms: 1, playerId: "b", takesFromMe: true },
        { ms: 100, playerId: "a" },
      ],
      0,
      100,
      100,
      9,
    );
    expect(bars).toHaveLength(2);
    // Two players, one claim each: the newest leads, the other shows too; one took land from me
    expect(bars[0]).toMatchObject({ count: 2, playerId: "b", otherPlayerId: "a", lost: true, mine: false });
    expect(bars[1]).toMatchObject({ count: 1, playerId: "a", otherPlayerId: null, lost: false, x: 100 });
  });

  it("leads a merged bar with the player of most claims and stands it tall with one of mine", () => {
    const group = [
      { ms: 0, playerId: "p2" },
      { ms: 1, playerId: "p2" },
      { ms: 2, playerId: "p3" },
      { ms: 3, playerId: "me", mine: true },
    ];
    expect(mergeChanges(group, 0, 1000, 1000, 10)).toEqual([
      { x: 1.5, count: 4, playerId: "p2", otherPlayerId: "me", lost: false, mine: true },
    ]);
    expect(mergeChanges(group.slice(0, 3), 0, 1000, 1000, 10)).toEqual([
      { x: 1, count: 3, playerId: "p2", otherPlayerId: "p3", lost: false, mine: false },
    ]);
  });

  it("keeps bars at least the gap apart", () => {
    const times = Array.from({ length: 200 }, (_, i) => Math.floor((i * i * 7) % 1000));
    times.sort((a, b) => a - b);
    const bars = mergeChanges(
      times.map((ms) => ({ ms, playerId: ms % 2 ? "a" : "b" })),
      0,
      1000,
      300,
      14,
    );
    expect(bars.reduce((n, b) => n + b.count, 0)).toBe(times.length);
    bars.slice(1).forEach((b, i) => expect(b.x - bars[i]!.x).toBeGreaterThanOrEqual(14));
  });
});

describe("graph", () => {
  it("spreads end labels apart within the plot", () => {
    expect(spreadLabels([50, 52, 100], 10, 0, 100)).toEqual([50, 60, 100]);
    expect(spreadLabels([99, 100], 10, 0, 100)).toEqual([90, 100]);
  });

  it("reads points straight between times and land in steps, most first", () => {
    const lines = [
      { playerId: "a", values: [0, 10] },
      { playerId: "b", values: [4, 4] },
    ];
    expect(valuesAt([0, 100], lines, 50, false)).toEqual([
      { playerId: "a", value: 5 },
      { playerId: "b", value: 4 },
    ]);
    expect(valuesAt([0, 100], lines, 50, true)).toEqual([
      { playerId: "b", value: 4 },
      { playerId: "a", value: 0 },
    ]);
  });
});
