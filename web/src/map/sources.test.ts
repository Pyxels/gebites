import type { Position } from "geojson";
import type { Map as MlMap } from "maplibre-gl";
import { describe, expect, it } from "vitest";
import { EMPTY, type Collection } from "./features";
import { fillSource, glowFeatures } from "./sources";

/** [ring] of metres east and north of a point on the equator, as lon/lat. */
const at = (ring: number[][]): Position[] => ring.map(([x, y]) => [x! / 111_320, y! / 111_320]);

const land = (...polygons: Position[][][]): Collection => ({
  type: "FeatureCollection",
  features: [
    {
      type: "Feature",
      properties: { key: "me", base: "#1E40AF" },
      geometry: { type: "MultiPolygon", coordinates: polygons },
    },
  ],
});

// Its longest edge is the last, from (0, 300) back to the start
const FIELD = at([
  [0, 0],
  [100, 0],
  [100, 90],
  [0, 300],
  [0, 0],
]);

/** A map that keeps what each of its sources [ids] holds. */
function fakeMap(...ids: string[]) {
  const held = new Map<string, Collection | null>(ids.map((id) => [id, null]));
  const getSource = (id: string) => (held.has(id) ? { setData: (d: Collection) => held.set(id, d) } : undefined);
  return { held, map: { getSource } as unknown as Pick<MlMap, "getSource"> };
}

describe("fillSource", () => {
  it.each(["territory", "stamp"])("fills and empties %s together with its glow", (id) => {
    const { held, map } = fakeMap("territory", "territory-glow", "stamp", "stamp-glow");
    const data = land([FIELD]);
    fillSource(map, id, data);
    expect([...held].filter(([, d]) => d).map(([name]) => name)).toEqual([id, `${id}-glow`]);
    expect(held.get(id)).toBe(data);
    expect(held.get(`${id}-glow`)).toEqual(glowFeatures(data));
    fillSource(map, id, EMPTY);
    expect(held.get(id)).toEqual(EMPTY);
    expect(held.get(`${id}-glow`)).toEqual(EMPTY);
  });

  it("fills only the source of land without a glow, and none the style lacks", () => {
    const { held, map } = fakeMap("fade", "territory-glow");
    fillSource(map, "fade", land([FIELD]));
    expect(held.get("fade")?.features).toHaveLength(1);
    expect(held.get("territory-glow")).toBeNull();
    expect(() => fillSource(map, "badges", EMPTY)).not.toThrow();
  });
});

describe("glowFeatures", () => {
  it("runs around each ring from the middle of its longest edge, in the look of its land", () => {
    const [a, b, c, d] = FIELD as [Position, Position, Position, Position];
    const seam = [0, (d[1]! + a[1]!) / 2];
    const [glow] = glowFeatures(land([FIELD])).features;
    expect(glow!.properties).toEqual({ key: "me", base: "#1E40AF" });
    expect(glow!.geometry).toEqual({ type: "MultiLineString", coordinates: [[seam, a, b, c, d, seam]] });
  });

  it("keeps holes and narrow strips, and leaves out slivers", () => {
    const strip = (width: number) =>
      at([
        [0, 0],
        [500, 0],
        [500, width],
        [0, width],
        [0, 0],
      ]);
    const lines = (l: Collection) =>
      glowFeatures(l).features.flatMap((f) => (f.geometry.type === "MultiLineString" ? f.geometry.coordinates : []));
    expect(lines(land([FIELD, strip(5)], [strip(4)]))).toHaveLength(3);
    expect(lines(land([FIELD, strip(1)]))).toHaveLength(1);
    expect(glowFeatures(land([strip(1)]))).toEqual(EMPTY);
  });
});
