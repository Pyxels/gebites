import { describe, expect, it } from "vitest";
import type { LandTaken } from "./taken";
import type { NewsDto } from "./types";
import { markLeaving, takenRow, VISIT_GAP_MS, visitOf, heardOf } from "./visit";

const owners = {
  players: () => [
    { id: "tom", name: "Tom", colorIndex: 1 },
    { id: "lena", name: "Lena", colorIndex: 2 },
  ],
};
const mark = { atMs: 1_000, claimSeq: 3 };
const news = (visit: NewsDto["visit"]): NewsDto => ({ lastSeq: 9, visit });
const taken: LandTaken = {
  names: ["Tom"],
  owners: ["tom"],
  m2: 12_000,
  takers: 1,
  polygons: [],
  bounds: null,
  seen: 9,
};

describe("visitOf", () => {
  it("tells rank, points and the land others claimed", () => {
    const v = visitOf(
      news({ pointsTenths: 380, rankFrom: 5, rankTo: 4, claimed: { top: ["lena"], others: 2, m2: 241_000 } }),
      mark,
      taken,
      owners,
    )!;
    expect([v.rank, v.points, v.claimed?.text]).toEqual(["Up to 4th", "+38 points", "Lena and 2 others claimed"]);
    expect(v.lastSeq).toBe(9);
    expect(takenRow(v.taken!)).toEqual({ text: "Tom took from you", ha: "1.20 ha" });
  });

  it("says a rank lost, a first rank and one other", () => {
    const of = (v: NewsDto["visit"]) => visitOf(news(v), mark, null, owners);
    expect(of({ rankFrom: 1, rankTo: 2 })?.rank).toBe("Down to 2nd");
    expect(of({ rankTo: 3 })?.rank).toBe("Up to 3rd");
    expect(of({ claimed: { top: ["gone"], others: 1, m2: 5_000 } })?.claimed?.text).toBe("Someone and 1 other claimed");
  });

  it("tells nothing when only my points grew, or the server had nothing to compare", () => {
    expect(visitOf(news({ pointsTenths: 380 }), mark, null, owners)).toBeNull();
    expect(visitOf(news(undefined), mark, taken, owners)).toBeNull();
    expect(visitOf(undefined, mark, taken, owners)).toBeNull();
    // Land taken is enough
    expect(visitOf(news({ pointsTenths: 380 }), mark, taken, owners)?.points).toBe("+38 points");
  });
});

describe("markLeaving", () => {
  const now = 10 * VISIT_GAP_MS;
  const old = { atMs: now - VISIT_GAP_MS, claimSeq: 3 };
  const moved = { atMs: now, claimSeq: 9 };

  it("moves when nothing was to tell, and starts where there is none", () => {
    expect(markLeaving(old, 9, true, now, now)).toEqual(moved);
    expect(markLeaving(null, 9, true, now, now)).toEqual(moved);
    // The clock was set back
    expect(markLeaving({ atMs: now + 1, claimSeq: 3 }, 9, true, now, now)).toEqual(moved);
  });

  it("stays while something waits, while it is young, offline and without claims", () => {
    const young = { atMs: now - 1, claimSeq: 3 };
    expect(markLeaving(old, 9, false, now, now)).toBe(old);
    expect(markLeaving(young, 9, true, now, now)).toBe(young);
    expect(markLeaving(old, 9, true, null, now)).toBe(old);
    expect(markLeaving(old, 9, true, now - 6 * 60_000, now)).toBe(old);
    expect(markLeaving(null, 0, true, now, now)).toBeNull();
  });
});

describe("heardOf", () => {
  const old = { atMs: 0, claimSeq: 3 };
  it("has nothing to hear without a mark or while it is young", () => {
    expect(heardOf(null, false, false, VISIT_GAP_MS)).toBe(true);
    expect(heardOf(old, false, false, VISIT_GAP_MS - 1)).toBe(true);
  });

  it("is not heard on an old mark the server was not asked with yet, or has not answered", () => {
    expect(heardOf(old, false, true, VISIT_GAP_MS)).toBe(false);
    expect(heardOf(old, true, false, VISIT_GAP_MS)).toBe(false);
    expect(heardOf(old, true, true, VISIT_GAP_MS)).toBe(true);
  });
});
