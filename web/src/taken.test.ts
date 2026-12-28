import { describe, expect, it } from "vitest";
import { landTakenOf, landTakenText, takenStep } from "./taken";
import type { PlayerDto, PolygonCoords, TakenDto } from "./types";

const players: PlayerDto[] = [
  { id: "ann", name: "Ann", colorIndex: 0 },
  { id: "bob", name: "Bob", colorIndex: 1 },
  { id: "cleo", name: "Cleo", colorIndex: 2 },
];
const owners = { players: () => players };

const square: PolygonCoords = [
  [
    [10, 53],
    [10.2, 53],
    [10.2, 53.1],
    [10, 53],
  ],
];
const taken = (takers: [string[], number][], extra: Partial<TakenDto> = {}): TakenDto => ({
  lastSeq: 14,
  takers: takers.map(([o, m2]) => ({ owners: o, m2 })),
  polygons: [square],
  bounds: [10, 53, 10.2, 53.1],
  ...extra,
});

describe("takenStep", () => {
  it("starts without a baseline or when the log went back, checks when claims came", () => {
    expect(takenStep(null, 12)).toBe("start");
    expect(takenStep(20, 12)).toBe("start");
    expect(takenStep(12, 12)).toBe("none");
    expect(takenStep(10, 12)).toBe("check");
  });
});

describe("landTakenOf", () => {
  it("is null when nothing was taken", () => {
    expect(landTakenOf({ lastSeq: 14 }, owners)).toBeNull();
    expect(landTakenOf(taken([]), owners)).toBeNull();
  });

  it("names one taker, with the land, its box and the claim it covers", () => {
    const t = landTakenOf(taken([[["bob"], 12_000]]), owners)!;
    expect(t).toEqual({
      names: ["Bob"],
      owners: ["bob"],
      m2: 12_000,
      takers: 1,
      polygons: [square],
      bounds: [
        [10, 53],
        [10.2, 53.1],
      ],
      seen: 14,
    });
    expect(landTakenText(t)).toBe("Bob took 1.20 ha from you");
  });

  it("boxes the land itself without the server's box", () => {
    expect(landTakenOf(taken([[["bob"], 12_000]], { bounds: null }), owners)!.bounds).toEqual([
      [10, 53],
      [10.2, 53.1],
    ]);
  });

  it("joins the names of a run run together", () => {
    const t = landTakenOf(taken([[["ann", "cleo"], 20_000]]), owners)!;
    expect(landTakenText(t)).toBe("Ann and Cleo took 2.00 ha from you");
  });

  it("says Someone for a player the list does not know yet", () => {
    const t = landTakenOf(taken([[["eve"], 20_000]]), owners)!;
    expect(landTakenText(t)).toBe("Someone took 2.00 ha from you");
  });

  it("counts the takers when there are several, the largest named", () => {
    const t = landTakenOf(
      taken([
        [["bob"], 10_000],
        [["ann"], 24_000],
      ]),
      owners,
    )!;
    expect(t.takers).toBe(2);
    expect(t.names).toEqual(["Ann"]);
    expect(landTakenText(t)).toBe("2 players took 3.40 ha from you");
  });
});
