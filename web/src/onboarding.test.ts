import { describe, expect, it } from "vitest";
import { showsWelcome, WELCOME_TEXT, WELCOME_TITLE } from "./onboarding";
import type { MyRunDto } from "./types";

const run = (claimM2: number, closedM2?: number): MyRunDto => ({
  runId: "r1",
  seq: 1,
  startedAtMs: 0,
  endedAtMs: 0,
  acceptedAtMs: 0,
  imported: true,
  claimM2,
  gainedM2: claimM2,
  takenFrom: {},
  sharedWith: [],
  sharedM2: 0,
  closedM2,
});

describe("the first card", () => {
  it("shows for a player who never claimed land and holds none", () => {
    expect(showsWelcome([], 0)).toBe(true);
    // A run without a loop claims nothing
    expect(showsWelcome([run(0)], 0)).toBe(true);
  });

  it("waits for my runs and leaves once there is land", () => {
    expect(showsWelcome(null, 0)).toBe(false);
    expect(showsWelcome(undefined, 0)).toBe(false);
    expect(showsWelcome([], 5_000)).toBe(false);
    // A player whose land was all taken knows the game
    expect(showsWelcome([run(20_000)], 0)).toBe(false);
    expect(showsWelcome([run(0, 6_200)], 0)).toBe(false);
  });

  it("keeps to the map card's budget", () => {
    expect(WELCOME_TITLE.length).toBeLessThanOrEqual(30);
    expect(WELCOME_TEXT.length).toBeLessThanOrEqual(80);
  });
});
