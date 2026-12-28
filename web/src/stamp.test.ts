import { describe, expect, it } from "vitest";
import { GLOW_WIDTH } from "./palette";
import { Owners } from "./owners";
import {
  badgesFilter,
  CHANGE_MS,
  changeFrame,
  fadeFeatures,
  inView,
  oldBadgesShown,
  slotCount,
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
  slot: seq - 1,
});
/** [land] taken from Bob, whose badge was in it. */
const taken = (seq: number, x = 0): StampLand => ({
  ...land(seq, x),
  from: { pastel: "#BBBBBB", base: "#222222", badges: [{ at: [x + 0.5, 50.5], area: 10_000, icon: "badge-bob" }] },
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
    expect(down.casing).toBeCloseTo(GLOW_WIDTH);
    expect(stampFrame(STAMP_DROP_MS + 80)!.casing).toBeGreaterThan(GLOW_WIDTH + 5);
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

describe("changing hands", () => {
  it("fades from the old look, the badges swapping halfway", () => {
    expect(changeFrame(-1)).toEqual({ fill: 0.88, oldBadges: true });
    expect(changeFrame(0)!.fill).toBeCloseTo(0.88);
    expect(changeFrame(CHANGE_MS / 2 - 1)!.oldBadges).toBe(true);
    const half = changeFrame(CHANGE_MS / 2)!;
    expect(half.oldBadges).toBe(false);
    expect(half.fill).toBeLessThan(0.88 * 0.25);
    expect(changeFrame(CHANGE_MS)).toBeNull();
  });

  it("puts all land of a claim into one slot, the newest claims up to the limit", () => {
    const n = MAX_STAMPS + 2;
    const lands = Array.from({ length: n }, (_, i) => [land(i + 1), taken(i + 1)]).flat();
    const view: [[number, number], [number, number]] = [
      [-1, 49],
      [2, 52],
    ];
    const shown = inView(lands, view);
    expect(shown).toHaveLength(2 * MAX_STAMPS);
    expect(shown[0]!.seq).toBe(3);
    expect(shown.slice(0, 4).map((l) => l.slot)).toEqual([0, 0, 1, 1]);
    expect(slotCount(shown)).toBe(MAX_STAMPS);
  });

  it("fades taken land in the fade source and stamps the rest", () => {
    const lands = [
      { ...land(1), slot: 0 },
      { ...taken(1, 5), slot: 0 },
    ];
    expect(stampFeatures(lands, 10).features).toHaveLength(1);
    const start = fadeFeatures(lands, 10).features;
    expect(start.map((f) => f.geometry.type)).toEqual(["MultiPolygon", "Point"]);
    expect(start[0]!.properties).toMatchObject({ pastel: "#BBBBBB" });
    expect(start[1]!.properties).toMatchObject({ icon: "badge-bob", area: 10_000, o: 1 });
    expect(fadeFeatures(lands, CHANGE_MS / 2).features).toHaveLength(1);
    expect(fadeFeatures(lands, CHANGE_MS).features).toHaveLength(0);
    expect(oldBadgesShown(lands, 0)).toEqual([lands[1]]);
    expect(oldBadgesShown(lands, CHANGE_MS / 2)).toEqual([]);
  });

  it("hides the map's badges within the land until halfway", () => {
    const original = ["has", "icon"] as ["has", string];
    expect(badgesFilter(original, [])).toBe(original);
    const narrowed = badgesFilter(original, [taken(1)]);
    expect(narrowed).toEqual(["all", original, ["!", ["within", { type: "MultiPolygon", coordinates: [square(0)] }]]]);
  });

  it("gives taken land its old owners' look and badges", () => {
    const fresh: FreshDto = {
      lastSeq: 8,
      lands: [
        {
          seq: 8,
          owners: ["ann"],
          polygons: [square(0)],
          agingPercent: 100,
          bounds: [0, 50, 1, 51],
          from: ["ann", "bob"],
          fromAgingPercent: 50,
          fromBadges: [[0.5, 50.5, 20_000]],
        },
      ],
    };
    const { lands, images } = stampLandsOf(fresh, 8, owners);
    const from = lands[0]!.from!;
    expect(from.pattern).toBeDefined();
    expect(images.has(from.pattern!)).toBe(true);
    expect(from.badges).toEqual([{ at: [0.5, 50.5], area: 20_000, icon: expect.any(String) }]);
    expect(images.has(from.badges[0]!.icon)).toBe(true);
    // Land nobody held stamps
    expect(
      stampLandsOf({ ...fresh, lands: [{ ...fresh.lands![0]!, from: [] }] }, 8, owners).lands[0]!.from,
    ).toBeUndefined();
  });
});
