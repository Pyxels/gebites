import { describe, expect, it } from "vitest";
import { askJoinOffer, closeOffer, deletable, disputeLabel, myRunRows, openDisputes } from "./runActions";
import type { MyRunDto, MyUnclaimedRunDto, RunDetailDto } from "./types";

const NOW = Date.UTC(2026, 11, 7, 12, 0);
const HOUR = 3_600_000;

const run = (more: Partial<RunDetailDto> = {}): RunDetailDto => ({
  runId: "r",
  runner: "p-ann",
  mine: true,
  startedAtMs: NOW - 2 * HOUR,
  endedAtMs: NOW - HOUR,
  uploadedAtMs: NOW - HOUR,
  ...more,
});

describe("openDisputes", () => {
  const disputes = [
    { seq: 1, partners: ["p-bob"], disputable: true, untilMs: NOW + HOUR },
    { seq: 2, partners: ["p-cleo"], disputable: true, untilMs: NOW - 1 },
    { seq: 3, partners: ["p-dan"], disputable: false },
    { seq: 4, partners: ["p-eve"], disputable: true },
  ];

  it("lists each partner's dispute still open", () => {
    expect(openDisputes(run({ sharedWith: ["p-bob"], disputes }), NOW).map((d) => d.seq)).toEqual([1, 4]);
  });

  it("offers none once the run is no longer shared", () => {
    expect(openDisputes(run({ sharedWith: [], disputes }), NOW)).toEqual([]);
  });
});

describe("closeOffer", () => {
  const offer = { possible: true, lineM: 91, addedM2: 6_200, untilMs: NOW + HOUR };

  it("offers closing my run while possible and open", () => {
    expect(closeOffer(run({ close: offer }), NOW)).toBe(offer);
  });

  it("offers nothing past its window, when not possible, or on another's run", () => {
    expect(closeOffer(run({ close: offer }), NOW + HOUR)).toBeNull();
    expect(closeOffer(run({ close: { possible: false, refusal: "nothing_to_close" } }), NOW)).toBeNull();
    expect(closeOffer(run({ mine: false, close: offer }), NOW)).toBeNull();
  });
});

describe("askJoinOffer and deletable", () => {
  it("asks only with someone to ask", () => {
    const candidates = [{ seq: 5, playerId: "p-bob", atMs: NOW, overlapM2: 100 }];
    expect(askJoinOffer(run({ askJoin: { claimSeq: 1, candidates } }))?.claimSeq).toBe(1);
    expect(askJoinOffer(run({ askJoin: { claimSeq: 1, candidates: [] } }))).toBeNull();
  });

  it("deletes my run until its time is up", () => {
    expect(deletable(run({ deleteUntilMs: NOW + 1 }), NOW)).toBe(true);
    expect(deletable(run({ deleteUntilMs: NOW }), NOW)).toBe(false);
    expect(deletable(run({ mine: false, deleteUntilMs: NOW + 1 }), NOW)).toBe(false);
  });
});

describe("disputeLabel", () => {
  it("names the partners when there is more than one dispute", () => {
    expect(disputeLabel(1, "Bob")).toBe("We didn't run together");
    expect(disputeLabel(2, "Bob and Cleo")).toBe("Not with Bob and Cleo");
  });
});

describe("myRunRows", () => {
  const claimed = (runId: string, startedAtMs: number): MyRunDto => ({
    runId,
    seq: 1,
    startedAtMs,
    endedAtMs: startedAtMs + HOUR,
    acceptedAtMs: startedAtMs + HOUR,
    imported: false,
    claimM2: 1_000,
    gainedM2: 1_000,
    takenFrom: {},
    sharedWith: [],
    sharedM2: 0,
  });
  const unclaimed = (runId: string, startedAtMs: number): MyUnclaimedRunDto => ({
    runId,
    startedAtMs,
    endedAtMs: startedAtMs + HOUR,
    uploadedAtMs: startedAtMs + HOUR,
    imported: true,
  });

  it("lists runs with and without land together, newest first", () => {
    const rows = myRunRows([claimed("a", NOW - 3 * HOUR), claimed("c", NOW)], [unclaimed("b", NOW - HOUR)]);
    expect(rows.map((r) => [r.run.runId, r.claimed])).toEqual([
      ["c", true],
      ["b", false],
      ["a", true],
    ]);
  });

  it("takes an answer without unclaimed runs (an older server)", () => {
    expect(myRunRows([claimed("a", NOW)]).map((r) => r.run.runId)).toEqual(["a"]);
  });
});
