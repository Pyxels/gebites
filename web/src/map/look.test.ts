import { readFileSync } from "node:fs";
import type { StyleSpecification } from "maplibre-gl";
import { describe, expect, it } from "vitest";
import { withDueEdge, withLook } from "./look";

const board = JSON.parse(
  readFileSync(new URL("../../../app/src/main/assets/board-style.json", import.meta.url), "utf8"),
) as StyleSpecification;

const paint = (style: StyleSpecification, id: string) =>
  style.layers.find((l) => l.id === id)?.paint as Record<string, unknown> | undefined;

describe("withLook", () => {
  it("changes only the paint, so layers, order and layout stay the app's", () => {
    const strip = (s: StyleSpecification) => s.layers.map((l) => ({ ...l, paint: undefined }));
    expect(strip(withLook(board))).toEqual(strip(board));
  });

  it("finds every layer it paints in the shared style", () => {
    const changed = withLook(board).layers.filter((l, i) => l !== board.layers[i]);
    expect(changed.map((l) => l.id).sort()).toEqual([
      "background",
      "landcover-green",
      "landuse-green",
      "park",
      "road-major",
      "road-minor",
      "road-path",
      "stamp-casing",
      "territory-line",
      "water",
      "waterway",
    ]);
  });

  it("draws the land's border as a glow in the owner's colour and keeps what it does not name", () => {
    const styled = withLook(board);
    expect(paint(styled, "territory-line")?.["line-color"]).toEqual(["get", "base"]);
    expect(paint(styled, "road-major")?.["line-color"]).toBe(paint(board, "road-major")?.["line-color"]);
    expect(paint(board, "territory-line")?.["line-color"]).toBe("#FFFFFF");
  });
});

describe("withDueEdge", () => {
  it("adds the edge under the tracks and badges, over the land", () => {
    const ids = withDueEdge(board).layers.map((l) => l.id);
    expect(ids.indexOf("due-line")).toBe(ids.indexOf("due-casing") + 1);
    expect(ids.indexOf("due-casing")).toBeGreaterThan(ids.indexOf("territory-edge"));
    expect(ids.indexOf("due-line")).toBeLessThan(ids.indexOf("player-track-casing"));
    expect(ids.indexOf("due-line")).toBeLessThan(ids.indexOf("badges"));
    expect(ids).toHaveLength(board.layers.length + 2);
  });
});
