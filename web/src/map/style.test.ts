import { readFileSync } from "node:fs";
import type { StyleSpecification } from "maplibre-gl";
import { describe, expect, it } from "vitest";
import { AGING_EDGE, GLOW_OPACITY, GLOW_WIDTH, MAP_GROUND } from "../palette";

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
});
