import { describe, expect, it } from "vitest";
import { Owners } from "./owners";
import {
  inView,
  MAX_STAMPS,
  scaled,
  STAMP_DROP_MS,
  STAMP_MS,
  STAMP_SCALE,
  STAMP_STAGGER_MS,
  stampFeatures,
  stampFrame,
  stampLandsOf,
  stampsMs,
  type StampLand,
} from "./stamp";
import type { FreshDto, PlayerDto, PolygonCoords } from "./types";

const players: PlayerDto[] = [
  { id: "ann", name: "Ann", colorIndex: 0 },
  { id: "bob", name: "Bob", colorIndex: 1 },
];
const owners = new Owners(players, players[0]!);

const square = (x: number): PolygonCoords => [
  [
    [x, 50],
    [x + 1, 50],
    [x + 1, 51],
    [x, 51],
    [x, 50],
  ],
];
const land = (seq: number, x = 0): StampLand => ({
  seq,
  polygons: [square(x)],
  bounds: [
    [x, 50],
    [x + 1, 51],
  ],
  pastel: "#AAAAAA",
  base: "#111111",
});

describe("stampFrame", () => {
  it("comes down from larger and faint, then its border pulses, then it is over", () => {
    expect(stampFrame(-1)).toBeNull();
    const first = stampFrame(0)!;
    expect(first.scale).toBeCloseTo(STAMP_SCALE);
    expect(first.fill).toBe(0);
    const down = stampFrame(STAMP_DROP_MS)!;
    expect(down.scale).toBe(1);
    expect(down.fill).toBeCloseTo(0.88);
    expect(down.casing).toBeCloseTo(6);
    expect(stampFrame(STAMP_DROP_MS + 80)!.casing).toBeGreaterThan(11);
    expect(stampFrame(STAMP_MS - 1)!.fill).toBeLessThan(0.01);
    expect(stampFrame(STAMP_MS)).toBeNull();
  });

  it("a batch takes its stagger", () => {
    expect(stampsMs(0)).toBe(0);
    expect(stampsMs(1)).toBe(STAMP_MS);
    expect(stampsMs(3)).toBe(2 * STAMP_STAGGER_MS + STAMP_MS);
  });
});

describe("stampFeatures", () => {
  it("staggers the lands, oldest first, each scaled around its middle", () => {
    const lands = [land(1), land(2, 5)];
    const early = stampFeatures(lands, 10);
    expect(early.features).toHaveLength(1);
    const later = stampFeatures(lands, STAMP_STAGGER_MS + 10);
    expect(later.features).toHaveLength(2);
    expect(stampFeatures(lands, stampsMs(2)).features).toHaveLength(0);
    expect(later.features[0]!.properties).toMatchObject({ pastel: "#AAAAAA", base: "#111111" });
    const big = scaled([square(0)], land(1).bounds, 2);
    expect(big[0]![0]![0]).toEqual([-0.5, 49.5]);
  });
});

describe("inView", () => {
  it("keeps the newest few that show", () => {
    const n = MAX_STAMPS + 3;
    const lands = Array.from({ length: n }, (_, i) => land(i + 1));
    const view: [[number, number], [number, number]] = [
      [-1, 49],
      [2, 52],
    ];
    expect(inView(lands, view).map((l) => l.seq)).toEqual(Array.from({ length: MAX_STAMPS }, (_, i) => i + 4));
    expect(inView([land(1, 10)], view)).toEqual([]);
  });
});

describe("stampLandsOf", () => {
  it("takes the land up to the map's claim, in its holders' look, co-owners striped", () => {
    const fresh: FreshDto = {
      lastSeq: 9,
      lands: [
        { seq: 7, owners: ["ann"], polygons: [square(0)], agingPercent: 100, bounds: [0, 50, 1, 51] },
        { seq: 8, owners: ["ann", "bob"], polygons: [square(2)], agingPercent: 75, bounds: [2, 50, 3, 51] },
        { seq: 9, owners: ["bob"], polygons: [square(4)], agingPercent: 100, bounds: [4, 50, 5, 51] },
      ],
    };
    const { lands, images } = stampLandsOf(fresh, 8, owners);
    expect(lands.map((l) => l.seq)).toEqual([7, 8]);
    expect(lands[0]!.pattern).toBeUndefined();
    expect(lands[1]!.pattern).toBeDefined();
    expect(images.has(lands[1]!.pattern!)).toBe(true);
    expect(lands[0]!.bounds).toEqual([
      [0, 50],
      [1, 51],
    ]);
    expect(stampLandsOf({ lastSeq: 3 }, 3, owners).lands).toEqual([]);
  });
});
