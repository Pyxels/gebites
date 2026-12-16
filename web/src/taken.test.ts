import { describe, expect, it } from "vitest";
import { landTakenOf, landTakenText, lostBounds, newLosses, seenAfter, takenStep, takenTotals } from "./taken";
import type { PlayerEntryDto, PlayerDto } from "./types";

const players: PlayerDto[] = [
  { id: "ann", name: "Ann", colorIndex: 0 },
  { id: "bob", name: "Bob", colorIndex: 1 },
  { id: "cleo", name: "Cleo", colorIndex: 2 },
];
const owners = { players: () => players };

const loss = (seq: number, takers: string[], m2: number, claimSeqs = [seq]): PlayerEntryDto => ({
  kind: "loss",
  seq,
  atMs: seq * 1_000,
  runId: `run-${seq}`,
  m2,
  takers,
  claimSeqs,
});
const run = (seq: number): PlayerEntryDto => ({ kind: "run", seq, atMs: seq * 1_000, runId: `mine-${seq}`, m2: 5_000 });

describe("takenStep", () => {
  it("starts without a baseline or when the log went back, checks when claims came", () => {
    expect(takenStep(null, 12)).toBe("start");
    expect(takenStep(20, 12)).toBe("start");
    expect(takenStep(12, 12)).toBe("none");
    expect(takenStep(10, 12)).toBe("check");
  });
});

describe("newLosses", () => {
  it("keeps the losses after the baseline, not my runs", () => {
    const entries = [run(14), loss(13, ["bob"], 2_000), loss(9, ["ann"], 3_000)];
    expect(newLosses(entries, 10).map((e) => e.seq)).toEqual([13]);
  });

  it("counts a joint run whose later claim took land", () => {
    const entries = [loss(8, ["ann", "bob"], 2_000, [8, 12])];
    expect(newLosses(entries, 10)).toHaveLength(1);
    expect(newLosses(entries, 12)).toHaveLength(0);
  });
});

describe("takenTotals", () => {
  it("adds up per taker, a joint run's owners as one", () => {
    const totals = takenTotals([loss(11, ["bob"], 1_000), loss(12, ["bob", "ann"], 500), loss(13, ["bob"], 2_000)]);
    expect([...totals]).toEqual([
      ["bob", 3_000],
      ["ann+bob", 500],
    ]);
  });
});

describe("landTakenOf", () => {
  it("is null without losses", () => {
    expect(landTakenOf([], owners)).toBeNull();
  });

  it("names one taker with the area in all", () => {
    const t = landTakenOf([loss(11, ["bob"], 8_000), loss(12, ["bob"], 4_000)], owners)!;
    expect(t).toEqual({ names: ["Bob"], m2: 12_000, takers: 1, seqs: [11, 12] });
    expect(landTakenText(t)).toBe("Bob took 1.20 ha from you");
  });

  it("joins the names of a run run together", () => {
    const t = landTakenOf([loss(11, ["cleo", "ann"], 20_000)], owners)!;
    expect(landTakenText(t)).toBe("Ann and Cleo took 2.00 ha from you");
  });

  it("says Someone for a player the list does not know yet", () => {
    const t = landTakenOf([loss(11, ["eve"], 20_000)], owners)!;
    expect(landTakenText(t)).toBe("Someone took 2.00 ha from you");
  });

  it("counts the takers when there are several", () => {
    const t = landTakenOf([loss(11, ["bob"], 10_000), loss(12, ["ann"], 24_000)], owners)!;
    expect(t.takers).toBe(2);
    expect(t.names).toEqual(["Ann"]);
    expect(landTakenText(t)).toBe("2 players took 3.40 ha from you");
  });
});

describe("seenAfter", () => {
  it("moves past what the player view already knows", () => {
    expect(seenAfter(12, [loss(8, ["ann"], 500, [8, 14]), run(13)])).toBe(14);
    expect(seenAfter(12, [])).toBe(12);
  });
});

describe("lostBounds", () => {
  it("frames the outer rings", () => {
    expect(
      lostBounds([
        [
          [
            [10, 53],
            [10.2, 53],
            [10.2, 53.1],
            [10, 53],
          ],
        ],
      ]),
    ).toEqual([
      [10, 53],
      [10.2, 53.1],
    ]);
    expect(lostBounds([])).toBeNull();
  });
});
