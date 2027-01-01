import { describe, expect, it } from "vitest";
import { Owners } from "./owners";
import {
  circleText,
  elsewhereText,
  MINE_MS,
  overshoot,
  placeMs,
  progress,
  REVEAL_MS,
  SECOND_MS,
  specialMine,
  storyMine,
  storyPages,
  storyPlaces,
  storyWinner,
  THIRD_MS,
} from "./story";
import { along, bounce, fit } from "./storyDraw";
import type { AwardDto, RecapDto, SeasonOpeningDto } from "./types";

const owners = new Owners(
  [
    { id: "bob", name: "Bob", colorIndex: 1 },
    { id: "cleo", name: "Cleo", colorIndex: 2 },
    { id: "dan", name: "Dan", colorIndex: 3 },
  ],
  { id: "me", name: "Ann", colorIndex: 0 },
);

const HA = 10_000;
const stand = (rank: number, ha: number, ...who: string[]) => ({ rank, who, value: ha * HA });
const award = (over: Partial<AwardDto>): AwardDto => ({
  kind: "bite",
  value: 20 * HA,
  winners: [["bob"]],
  reached: 4,
  top: [stand(1, 20, "bob"), stand(2, 12, "cleo"), stand(3, 9, "dan")],
  ...over,
});
const opening: SeasonOpeningDto = { runs: 3, players: 2, claimedM2: 0, sketch: { width: 1, height: 1, shapes: [] } };
const recap = (over: Partial<RecapDto>) => ({ podium: [], awards: [], ...over }) as unknown as RecapDto;

describe("the story's pages", () => {
  it("open with the month, tell each award and end with the podium", () => {
    const podium = [{ rank: 1 }] as unknown as RecapDto["podium"];
    const kinds = (r: RecapDto) => storyPages(r).map((p) => p.kind);
    expect(kinds(recap({ opening, podium, awards: [award({}), award({ kind: "thief" })] }))).toEqual([
      "opening",
      "award",
      "award",
      "podium",
    ]);
    const special = { title: "Mud king", text: "Rain.", winner: "bob" };
    expect(kinds(recap({ opening, podium, awards: [award({})], special }))).toEqual([
      "opening",
      "award",
      "special",
      "podium",
    ]);
    // Nothing to tell: the overview only
    expect(kinds(recap({ opening }))).toEqual([]);
  });
});

describe("the award given by hand", () => {
  it("says my place only to those in it", () => {
    const mine = (winner: string, ...runnersUp: string[]) =>
      specialMine({ title: "Mud king", text: "Rain.", winner, runnersUp }, owners)?.title ?? null;
    expect(mine("me", "bob")).toBe("You won it");
    expect(mine("bob", "cleo", "me")).toBe("You came 3rd");
    expect(mine("bob")).toBeNull();
  });
});

describe("an award's places", () => {
  it("are the first three and mine below them", () => {
    const mine = stand(4, 3, "me");
    const places = storyPlaces(award({ mine }), owners);
    expect(places.map((p) => [p.rank, p.isMine])).toEqual([
      [1, false],
      [2, false],
      [3, false],
      [4, true],
    ]);
    expect(places[1]!.share).toBeCloseTo(0.6);
    const among = award({ mine: stand(1, 20, "me"), top: [stand(1, 20, "me"), stand(2, 12, "cleo")] });
    expect(storyPlaces(among, owners)).toHaveLength(2);
  });

  it("are the winners' from a server that sends no more", () => {
    const old = award({ top: undefined, reached: undefined });
    expect(storyPlaces(old, owners).map((p) => p.rank)).toEqual([1]);
    expect(storyMine(old, owners)).toBeNull();
  });

  it("show third, second, first, and every winner of a tie at once", () => {
    expect([placeMs(2, 3), placeMs(1, 2), placeMs(0, 1), placeMs(3, 4)]).toEqual([
      THIRD_MS,
      SECOND_MS,
      REVEAL_MS,
      MINE_MS,
    ]);
    expect(placeMs(2, 1)).toBe(REVEAL_MS);
  });
});

describe("how I did", () => {
  const mine = (over: Partial<AwardDto>) => storyMine(award(over), owners);

  it("says my place, of how many and what was missing", () => {
    expect(mine({ mine: stand(3, 9, "me"), rival: stand(2, 12, "cleo"), gap: 3 * HA, reached: 3 })).toEqual({
      title: "You came 3rd of 3",
      sub: "3.00 ha behind Cleo on 2nd",
    });
    expect(mine({ mine: stand(2, 12, "me"), rival: stand(1, 20, "bob"), gap: 8 * HA })?.sub).toBe("8.00 ha behind Bob");
  });

  it("says how far ahead I won, or with whom", () => {
    const won = { mine: stand(1, 20, "me"), winners: [["me"]] };
    expect(mine({ ...won, rival: stand(2, 12, "cleo"), gap: 8 * HA })).toEqual({
      title: "You won it",
      sub: "8.00 ha ahead of Cleo",
    });
    expect(mine({ ...won, winners: [["me"], ["bob"]] })?.sub).toBe("Shared with Bob");
    expect(mine({ ...won, reached: 1 })?.sub).toBe("Nobody else got in.");
    // Another pair of mine got in: ahead of nobody, but not alone either
    const pairs = { kind: "team" as const, mine: stand(1, 20, "me", "bob"), winners: [["me", "bob"]], reached: 2 };
    expect(mine(pairs)?.sub).toBe("");
  });

  it("says what it takes when I did not get in", () => {
    expect(mine({})).toEqual({ title: "You did not get in", sub: "It takes 1 ha." });
    expect(mine({ kind: "landmarks" })?.sub).toBe("It takes 1 landmark day.");
    expect(mine({ kind: "team" })?.sub).toBe("It takes 1 ha run together.");
    expect(mine({ kind: "circle" })?.sub).toBe("It takes 10 km and a closed loop.");
  });

  it("shows for Full circle what circles would have got me, also when I did not get in", () => {
    const circle = { kind: "circle", mine: stand(2, 37.3, "me"), rival: stand(1, 39.1, "bob"), gap: 1.8 };
    expect(mine(circle)?.sub).toBe("1.8 % behind Bob");
    expect(circleText(award({ kind: "circle", circles: { claimedM2: 2_186 * HA, circleM2: 6_103 * HA } }))).toBe(
      "Your runs: 2,186 ha · as circles: 6,103 ha",
    );
    expect(circleText(award({}))).toBeNull();
  });

  it("speaks of the team in a dream team", () => {
    const team = {
      kind: "team" as const,
      mine: stand(2, 12, "me", "bob"),
      rival: stand(1, 20, "cleo", "dan"),
      gap: HA,
    };
    expect(mine(team)?.title).toBe("Your team came 2nd of 4");
  });
});

it("names who won", () => {
  const of = (...ids: string[]) => owners.group(ids).members;
  expect(storyWinner([of("bob")])).toBe("Bob wins");
  expect(storyWinner([of("me")])).toBe("You win");
  expect(storyWinner([of("bob"), of("cleo")])).toBe("Bob and Cleo share");
});

it("counts the runs the picture leaves out", () => {
  expect(elsewhereText(opening)).toBeNull();
  expect(elsewhereText({ ...opening, elsewhere: 1 })).toBe("1 more run elsewhere");
  expect(elsewhereText({ ...opening, elsewhere: 2 })).toBe("2 more runs elsewhere");
});

describe("the motion", () => {
  it("starts and ends in place", () => {
    expect([progress(0, 100, 50), progress(125, 100, 50), progress(900, 100, 50)]).toEqual([0, 0.5, 1]);
    for (const f of [overshoot, bounce]) {
      expect(f(0)).toBeCloseTo(0);
      expect(f(1)).toBeCloseTo(1);
    }
    expect(overshoot(0.7)).toBeGreaterThan(1);
  });

  it("runs along a line by its length", () => {
    const line: [number, number][] = [
      [0, 0],
      [10, 0],
      [10, 30],
    ];
    expect(along(line, 0)).toEqual([[0, 0]]);
    expect(along(line, 0.5).at(-1)).toEqual([10, 10]);
    expect(along(line, 1).at(-1)).toEqual([10, 30]);
  });

  it("fits the picture into its place, centred", () => {
    const sketch = { width: 1000, height: 500, shapes: [] };
    expect(fit(sketch, 220, 220, 10)).toEqual({ scale: 0.2, x: 10, y: 60 });
  });
});
