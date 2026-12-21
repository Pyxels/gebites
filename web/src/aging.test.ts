import { describe, expect, it } from "vitest";
import type { LineString } from "geojson";
import { AGING_MS, agingFeatures, agingFrame, agingInView, agingLandsOf, trimLine, type AgingLand } from "./aging";
import { Owners } from "./owners";
import { agedPastel, playerColor } from "./palette";
import type { AgedDto, LonLat, PlayerDto, PolygonCoords } from "./types";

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
/** Land of [ids] at [x] that went from [from] to [to], its east side its new border. */
const aged = (ids: string[], x: number, from = 100, to = 75) => ({
  owners: ids,
  polygons: [square(x)],
  edge: [
    [
      [x + 1, 50],
      [x + 1, 51],
    ] as LonLat[],
  ],
  fromPercent: from,
  toPercent: to,
  bounds: [x, 50, x + 1, 51],
});

describe("aging", () => {
  it("lets the old look give way while the border draws in, as the app", () => {
    expect(agingFrame(-1)).toBeNull();
    expect(agingFrame(0)).toEqual({ old: 1, drawn: 0 });
    // Ease out: more than half way at half time
    expect(agingFrame(AGING_MS / 2)!.drawn).toBeGreaterThan(0.5);
    expect(agingFrame(AGING_MS - 1)!.old).toBeLessThan(0.01);
    expect(agingFrame(AGING_MS)).toBeNull();
  });

  it("trims a line from its start", () => {
    const line: LonLat[] = [
      [0, 0],
      [0, 1],
      [0, 3],
    ];
    expect(trimLine(line, 0)).toEqual(line);
    expect(trimLine(line, 1)).toBeNull();
    expect(trimLine(line, 0.5)).toEqual([
      [0, 1.5],
      [0, 3],
    ]);
    expect(trimLine(line, 0.25)).toEqual([
      [0, 0.75],
      [0, 1],
      [0, 3],
    ]);
    expect(trimLine([[0, 0]], 0.5)).toBeNull();
  });

  it("shows the old look of the owners, lighter stripes for co-owners", () => {
    const dto: AgedDto = { atMs: 1, lands: [aged(["ann"], 0), aged(["ann", "bob"], 2, 75, 50)] };
    const { lands, images } = agingLandsOf(dto, owners);
    expect(lands).toHaveLength(2);
    expect(lands[0]!.pastel).toBe(agedPastel(playerColor(0), 100));
    expect(lands[0]!.cover).toBe(lands[0]!.pastel);
    expect(lands[0]!.pattern).toBeUndefined();
    expect(lands[1]!.pastel).toBe(agedPastel(playerColor(0), 75));
    expect(lands[1]!.pattern).toBeDefined();
    expect([...images.keys()]).toEqual([lands[1]!.pattern]);
    expect(agingLandsOf({ atMs: 1 }, owners).lands).toEqual([]);
  });

  it("fades all land in view at once, its cover giving way from the start", () => {
    const { lands } = agingLandsOf({ atMs: 1, lands: [aged(["ann"], 0), aged(["ann"], 2), aged(["ann"], 9)] }, owners);
    const shown: AgingLand[] = agingInView(lands, [
      [0, 50],
      [3.5, 51],
    ]);
    expect(shown).toHaveLength(2);
    const start = agingFeatures(shown, 0)!.features;
    // Both lands and both covers
    expect(start).toHaveLength(4);
    expect(start.filter((f) => f.properties!.cover === undefined).map((f) => f.properties!.o)).toEqual([0.88, 0.88]);
    const half = agingFeatures(shown, AGING_MS / 2)!.features.find((f) => f.properties!.cover !== undefined)!;
    const coords = (half.geometry as LineString).coordinates as LonLat[];
    expect(coords[0]![1]).toBeGreaterThan(50.5);
    expect(coords.at(-1)).toEqual([1, 51]);
    expect(agingFeatures(shown, AGING_MS)).toBeNull();
  });
});
