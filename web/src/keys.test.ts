import { describe, expect, it } from "vitest";
import { tabTo } from "./keys";

describe("Tab in what covers everything", () => {
  it("goes round its buttons", () => {
    expect([-1, 0, 1, 2].map((from) => tabTo(from, 3, false))).toEqual([0, 1, 2, 0]);
    expect([-1, 0, 1, 2].map((from) => tabTo(from, 3, true))).toEqual([2, 2, 0, 1]);
    expect(tabTo(0, 1, false)).toBe(0);
    expect(tabTo(0, 1, true)).toBe(0);
  });
});
