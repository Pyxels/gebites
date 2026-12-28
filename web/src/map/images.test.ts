import { describe, expect, it } from "vitest";
import { playerColor } from "../palette";
import type { Owner } from "../owners";
import { landLabel } from "./images";

const owner = (name: string, isMe = false): Owner =>
  ({ id: name, name, colorIndex: 0, color: playerColor(0), isMe }) as Owner;
const group = (...members: Owner[]) => ({ key: "", members });

describe("landLabel", () => {
  it("is the name, You for me", () => {
    expect(landLabel(group(owner("Lena")))).toBe("Lena");
    expect(landLabel(group(owner("Kim", true)))).toBe("You");
  });

  it("cuts a long name", () => {
    expect(landLabel(group(owner("Maximilian der Große")))).toBe("Maximilian de…");
    expect(landLabel(group(owner("Fourteen chars")))).toBe("Fourteen chars");
  });

  it("is short for shared land", () => {
    expect(landLabel(group(owner("Kim", true), owner("Tom")))).toBe("You + T");
    expect(landLabel(group(owner("Kim", true), ...["A", "B", "C", "D", "E", "F"].map((n) => owner(n))))).toMatch(
      /^You \+ \d$/,
    );
  });
});
