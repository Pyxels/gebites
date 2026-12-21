import { describe, expect, it } from "vitest";
import { rankSlide } from "./components";
import { countedAt, countedRow, rowMoves, rowTenths } from "./count";
import { formatRowPoints } from "./format";

describe("countedAt", () => {
  it("counts from the old value to the new one, easing out, in whole tenths", () => {
    expect(countedAt(6_640, 6_650, 0)).toBe(6_640);
    expect(countedAt(6_640, 6_650, 1)).toBe(6_650);
    expect(countedAt(6_640, 6_650, 2)).toBe(6_650);
    expect(countedAt(0, 1_000, 0.5)).toBe(875);
    expect(Number.isInteger(countedAt(3, 17, 0.37))).toBe(true);
  });

  it("counts down as well", () => {
    expect(countedAt(1_000, 0, 0.5)).toBe(125);
    expect(countedAt(1_000, 0, 1)).toBe(0);
  });
});

describe("rowTenths and countedRow", () => {
  it("count a row in the tenths it shows", () => {
    expect(rowTenths({ points: 664.7 })).toBe(6_640);
    expect(rowTenths({ points: 9.93, shownTenths: 99 })).toBe(99);
    expect(formatRowPoints(countedRow({ points: 664, shownTenths: 6_640 }, 6_505))).toBe("650");
    expect(formatRowPoints(countedRow({ points: 7 }, 35))).toBe("3");
    expect(formatRowPoints(countedRow({ points: 9.9, shownTenths: 99 }, 35))).toBe("3.5");
  });
});

describe("rankSlide", () => {
  it("slides a better rank up and a worse one down, a rank that comes or goes not at all", () => {
    expect(rankSlide(3, 2)).toBe("rank-up");
    expect(rankSlide("2", "10")).toBe("rank-down");
    expect(rankSlide(2, 2)).toBeNull();
    expect(rankSlide("–", 4)).toBeNull();
    expect(rankSlide(4, "–")).toBeNull();
  });
});

describe("rowMoves", () => {
  it("counts my points and slides ranks only in the current season", () => {
    expect(rowMoves(true, true)).toEqual({ counts: true, slides: true });
    expect(rowMoves(false, true)).toEqual({ counts: false, slides: true });
    expect(rowMoves(true, false)).toEqual({ counts: false, slides: false });
  });
});
