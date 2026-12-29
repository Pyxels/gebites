import { readFileSync } from "node:fs";
import type { GeoJSONSourceSpecification, StyleSpecification } from "maplibre-gl";
import { describe, expect, it } from "vitest";
import { AGING_EDGE, GLOW_OPACITY, GLOW_WIDTH, MAP_GROUND } from "../palette";
import { GLOW_SOURCES, MAX_ZOOM } from "./sources";

const board = JSON.parse(
  readFileSync(new URL("../../../app/src/main/assets/board-style.json", import.meta.url), "utf8"),
) as StyleSpecification;

const paint = (id: string) => board.layers.find((l) => l.id === id)?.paint as Record<string, unknown> | undefined;

describe("the board style shared with the app", () => {
  it("has the ground, the glow and the aging edge the page draws with", () => {
    expect(paint("background")?.["background-color"]).toBe(MAP_GROUND);
    expect(paint("territory-line")).toMatchObject({ "line-width": GLOW_WIDTH, "line-opacity": GLOW_OPACITY });
    expect(paint("due-line")?.["line-color"]).toBe(AGING_EDGE);
  });

  it("draws the glow along a border simplified at every zoom, the border itself exact", () => {
    const source = (id: string) => board.sources[id] as GeoJSONSourceSpecification;
    for (const [land, glow] of Object.entries(GLOW_SOURCES)) {
      expect(source(glow).tolerance).toBeGreaterThan(1);
      // MapLibre leaves a source's tiles at its own maxzoom (18 when not set) as they are
      expect(source(glow).maxzoom).toBeGreaterThan(MAX_ZOOM);
      expect(source(land).tolerance).toBeUndefined();
    }
    const from = (id: string) => board.layers.filter((l) => "source" in l && l.source === id).map((l) => l.id);
    expect(from("territory-glow")).toEqual(["territory-line"]);
    expect(from("stamp-glow")).toEqual(["stamp-casing"]);
  });
});
