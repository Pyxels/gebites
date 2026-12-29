import { describe, expect, it } from "vitest";
import {
  cardAfterHistory,
  entryFacts,
  groupBonusText,
  holdsOf,
  landOf,
  playerFigures,
  runFigures,
  runOf,
} from "./cards";
import { Owners } from "./owners";
import type { LandStoryDto, PlayerEntryDto, PlayerViewDto, RunDetailDto } from "./types";

const players = ["Jonas", "Tom", "Lena", "Mia"].map((name, i) => ({
  id: name.toLowerCase(),
  name,
  colorIndex: i,
  createdAtMs: 0,
}));
const owners = new Owners(players, players[0]!);
const who = (id: string) => owners.resolve(id);
const DAY = 86_400_000;

describe("the card over the map when history closes", () => {
  it("goes when it was one of history's moment", () => {
    expect(cardAfterHistory({ kind: "land", at: [10, 53], seq: 0 })).toBeNull();
    expect(cardAfterHistory({ kind: "landmark", id: "l", past: true })).toBeNull();
    expect(cardAfterHistory(null)).toBeNull();
  });

  it("stays when a notification opened it in history's place", () => {
    const card = { kind: "landmark", id: "l", pictureId: "p" } as const;
    expect(cardAfterHistory(card)).toBe(card);
  });
});

describe("the run card", () => {
  const run = { runId: "r", runner: "tom", distanceM: 4_300, movingMs: 1_470_000 } as RunDetailDto;
  const said = (r: RunDetailDto) => runFigures(r).map((f) => `${f.value} ${f.label}`);

  it("says whose run it is", () => {
    expect(runOf(who("jonas"))).toBe("Your run");
    expect(runOf(who("tom"))).toBe("Tom's run");
  });

  it("shows only the numbers there are", () => {
    expect(said(run)).toEqual(["4.30 km", "24:30 moving"]);
    expect(said({ ...run, mine: true, pausedMs: 120_000, paceMsPerKm: 342_000, loops: 1 })).toEqual([
      "4.30 km",
      "24:30 moving",
      "2:00 paused",
      "5:42 per km",
      "1 loop",
    ]);
    expect(said({ ...run, mine: true })).toContain("0 loops");
  });

  it("names the group bonus by how many ran together", () => {
    expect([1, 2, 3, 4, 5, 6].map(groupBonusText)).toEqual([
      null,
      "+5 % group",
      "+10 % group",
      "+15 % group",
      "+20 % group",
      "+20 % group",
    ]);
  });
});

describe("the person card", () => {
  it("shows rank, points and land, or the land alone", () => {
    const view = { rank: 1, shownTenths: 23_950, heldM2: 1_410_000 } as PlayerViewDto;
    expect(playerFigures(view).map((f) => f.value)).toEqual(["1st", "2,395", "141"]);
    expect(playerFigures({ ...view, rank: undefined })).toHaveLength(1);
  });

  it("says from whom and with whom", () => {
    const run = { kind: "run", seq: 1, atMs: 0, runId: "r", m2: 1 } as PlayerEntryDto;
    expect(entryFacts(run, owners)).toBeNull();
    expect(entryFacts({ ...run, takenFrom: ["jonas"], sharedWith: ["lena", "mia"] }, owners)).toBe(
      "From You, with Lena and Mia",
    );
    expect(entryFacts({ ...run, sharedWith: ["lena"], closedByHand: true }, owners)).toBe("With Lena, closed by hand");
    expect(entryFacts({ ...run, closedByHand: true }, owners)).toBe("Closed by hand");
    expect(entryFacts({ ...run, kind: "loss", takers: ["jonas"] }, owners)).toBe("Taken by You");
  });
});

describe("the land card", () => {
  it("is named after who holds it", () => {
    expect(landOf([who("jonas")])).toBe("Your land");
    expect(landOf([who("tom")])).toBe("Tom's land");
    expect(landOf([who("jonas"), who("lena")])).toBe("You and Lena");
  });

  it("orders who held it, today last, each as long as they did", () => {
    const story = {
      owners: ["jonas", "lena"],
      sinceMs: 10 * DAY,
      previous: [
        { owners: ["tom"], fromMs: 4 * DAY, untilMs: 10 * DAY },
        { owners: ["mia"], fromMs: DAY, untilMs: 4 * DAY },
      ],
    } as unknown as LandStoryDto;
    const holds = holdsOf(story, owners, 12 * DAY);
    expect(holds.map((h) => h.text)).toEqual(["M", "T", "You + L"]);
    expect(holds.map((h) => h.ms / DAY)).toEqual([3, 6, 2]);
    expect(holdsOf({ ...story, previous: [] }, owners, 12 * DAY)).toEqual([]);
  });
});
