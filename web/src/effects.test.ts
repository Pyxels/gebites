import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { DANGER, PLAYER_COLORS } from "./palette";

const css = readFileSync(new URL("./style.css", import.meta.url), "utf8");

/** The value of the CSS variable [name] in style.css's :root. */
function cssVar(name: string): string {
  const match = new RegExp(`--${name}:\\s*(#[0-9a-fA-F]{6})`).exec(css);
  if (!match) throw new Error(`--${name} is not in style.css`);
  return match[1]!;
}

/** The linear sRGB channels of a "#rrggbb" colour. */
function linear(hex: string): number[] {
  return [1, 3, 5].map((i) => {
    const c = parseInt(hex.slice(i, i + 2), 16) / 255;
    return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  });
}

/** WCAG relative luminance of a "#rrggbb" colour. */
function luminance(hex: string): number {
  const [r, g, b] = linear(hex);
  return 0.2126 * r! + 0.7152 * g! + 0.0722 * b!;
}

/** WCAG contrast ratio of two colours, 1 to 21. */
function contrast(a: string, b: string): number {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (hi! + 0.05) / (lo! + 0.05);
}

/** The CIELAB coordinates of a "#rrggbb" colour (D65). */
function lab(hex: string): number[] {
  const [r, g, b] = linear(hex);
  const f = (t: number) => (t > 0.008856 ? Math.cbrt(t) : 7.787 * t + 16 / 116);
  const x = f((0.4124 * r! + 0.3576 * g! + 0.1805 * b!) / 0.95047);
  const y = f(0.2126 * r! + 0.7152 * g! + 0.0722 * b!);
  const z = f((0.0193 * r! + 0.1192 * g! + 0.9505 * b!) / 1.08883);
  return [116 * y - 16, 500 * (x - y), 200 * (y - z)];
}

/** How far apart two colours look (CIE76 ΔE): about 2 is just noticeable, 20 and more clearly another colour. */
function deltaE(a: string, b: string): number {
  const [x, y] = [lab(a), lab(b)];
  return Math.hypot(...x.map((v, i) => v - y[i]!));
}

const PAIRS = [
  ["bonus", cssVar("bonus-ink"), cssVar("bonus-tint")],
  ["aging", cssVar("aging-ink"), cssVar("aging-tint")],
] as const;

describe("effect chip colours", () => {
  it.each(PAIRS)("%s text passes 4.5:1 on its tint", (_, ink, tint) => {
    expect(contrast(ink, tint)).toBeGreaterThanOrEqual(4.5);
  });

  it.each(PAIRS)("%s text passes 4.5:1 on a card and the ground (the standings breakdown)", (_, ink) => {
    expect(contrast(ink, cssVar("surface"))).toBeGreaterThanOrEqual(4.5);
    expect(contrast(ink, cssVar("ground"))).toBeGreaterThanOrEqual(4.5);
  });

  it.each(PAIRS)("%s stays apart from the player colours and Delete's red", (_, ink, tint) => {
    for (const c of PLAYER_COLORS) {
      expect(deltaE(ink, c.base)).toBeGreaterThan(20);
      expect(deltaE(tint, c.pastel)).toBeGreaterThan(15);
    }
    expect(deltaE(ink, DANGER)).toBeGreaterThan(20);
  });

  it("tells a bonus from aging", () => {
    expect(deltaE(cssVar("bonus-tint"), cssVar("aging-tint"))).toBeGreaterThan(15);
    expect(deltaE(cssVar("bonus-ink"), cssVar("aging-ink"))).toBeGreaterThan(20);
  });

  it("computes WCAG contrast", () => {
    expect(contrast("#000000", "#FFFFFF")).toBeCloseTo(21, 5);
    expect(contrast("#777777", "#FFFFFF")).toBeCloseTo(4.48, 2);
  });
});
