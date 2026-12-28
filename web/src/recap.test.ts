import { describe, expect, it } from "vitest";
import { ordinal } from "./format";
import {
  agingLine,
  agingShowable,
  awardAmountText,
  awardWinners,
  didNotScore,
  existed,
  foldedMine,
  isAfterSeen,
  isNewcomerStart,
  monthStartDue,
  agingChip,
  monthStartChips,
  monthStartText,
  myAwardDetail,
  myBestAward,
  podiumColumns,
  provisionalNote,
  provisionalPill,
  recapDue,
  recapHeadline,
  recapInvite,
  recapParts,
  runsLabel,
  shownMonthStart,
  winnerNames,
} from "./recap";
import { Owners } from "./owners";
import type { MonthStartDto, RecapDto, StandingDto } from "./types";

const BERLIN = "Europe/Berlin";
/** Dec 1, 2026, 00:00 in Berlin */
const DEC = Date.UTC(2026, 10, 30, 23);
const HOUR = 3_600_000;

const breakdown = {
  land: 21_976.4,
  agingCost: 0,
  groupBonus: 0,
  stealBonus: 111.2,
  landmarks: 476.9,
  landTenths: 219_760,
  agingCostTenths: 0,
  groupBonusTenths: 0,
  stealBonusTenths: 1_110,
  landmarksTenths: 4_760,
};

describe("whether I was in last month", () => {
  it("reads a server's answer without the key as yes", () => {
    // As the server sent it while the key was left out at its default
    const start = JSON.parse('{"season":"2026-11","finalAtMs":1796252400000}') as MonthStartDto;
    expect(existed(start)).toBe(true);
    expect(shownMonthStart(start, "2026-11")).toBe(start);
    const recap = JSON.parse('{"season":"2026-11","podium":[]}') as RecapDto;
    expect(existed(recap)).toBe(true);
    expect(existed({ ...recap, existed: true })).toBe(true);
  });

  it("shows no card to a player who joined after it ended, or for another month", () => {
    const start = JSON.parse('{"season":"2026-11","finalAtMs":1796252400000,"existed":false}') as MonthStartDto;
    expect(existed(start)).toBe(false);
    expect(shownMonthStart(start, "2026-11")).toBeNull();
    expect(shownMonthStart({ ...start, existed: true }, "2026-10")).toBeNull();
    expect(shownMonthStart({ ...start, existed: true }, null)).toBeNull();
    expect(shownMonthStart(null, "2026-11")).toBeNull();
  });
});

describe("the new month's card", () => {
  it("tells that my land stays mine only when I hold some", () => {
    expect(monthStartText(true)).toBe("Points are back to 0. Your land stays and keeps scoring.");
    expect(monthStartText(false)).toBe("Points are back to 0. Land stays and keeps scoring.");
  });

  it("shows my place so far as a chip, not when last month is final (the pill says that)", () => {
    const chips = monthStartChips({ rank: 1, tenths: 225_620 });
    expect(chips.mine).toBe("You 1st · 22,562");
    expect(chips.mineSpoken).toBe("You are 1st with 22,562 points so far");
    expect(monthStartChips(null).mine).toBeNull();
  });

  it("is one card on how to start for a player without land or points last month", () => {
    const start = { season: "2026-12", finalAtMs: 0 } as MonthStartDto;
    expect(isNewcomerStart(start, false)).toBe(true);
    expect(isNewcomerStart(start, true)).toBe(false);
    expect(isNewcomerStart({ ...start, mine: row("ann", 3, 40) }, false)).toBe(false);
  });

  it("names last month's state with the same words on the pill and in the standings", () => {
    const now = Date.UTC(2027, 0, 1, 14);
    expect(provisionalPill({ year: 2026, month: 12 }, now)).toBe("December final in 33 h");
    expect(provisionalNote({ year: 2026, month: 12 }, now)).toBe(
      "Provisional for 33 h: deleting a run or a dispute can still change it.",
    );
  });
});

/** A standings row of [id] on [rank] with [tenths]. */
function row(id: string, rank: number, tenths: number): StandingDto {
  return {
    rank,
    playerId: id,
    name: id,
    colorIndex: 0,
    points: Math.floor(tenths / 10),
    areaM2: 0,
    shownTenths: tenths,
  };
}

const nameOf = (r: StandingDto) => (r.playerId === "me" ? "You" : r.name);

describe("my result in the recap", () => {
  it("says I won, by how much, or with whom tied", () => {
    const me = row("me", 1, 225_620);
    const podium = [me, row("Ann", 2, 116_510), row("Bob", 3, 40_840)];
    expect(recapHeadline(me, podium, 6, "December", nameOf)).toEqual({
      title: "You won December",
      sub: "10,911 points ahead of Ann",
    });
    expect(recapHeadline(me, [me], 1, "December", nameOf)).toEqual({ title: "You won December", sub: null });
    const tied = [row("Ann", 1, 225_620), me, row("Bob", 1, 225_620)];
    expect(recapHeadline(me, tied, 3, "December", nameOf).sub).toBe("Tied with Ann and Bob");
  });

  it("says my place on the podium with the gap to the first", () => {
    const me = row("me", 2, 116_510);
    const podium = [row("Ann", 1, 225_620), me, row("Bob", 3, 40_840)];
    expect(recapHeadline(me, podium, 3, "December", nameOf)).toEqual({
      title: "You finished 2nd",
      sub: "10,911 points behind Ann",
    });
    const close = row("me", 3, 225_610);
    expect(
      recapHeadline(close, [row("Ann", 1, 225_620), row("Bob", 1, 225_620), close], 3, "December", nameOf).sub,
    ).toBe("1 point behind Ann");
  });

  it("says my place below the podium of how many, with the gap to third", () => {
    const me = row("me", 4, 12_400);
    const podium = [row("Ann", 1, 225_620), row("Bob", 2, 116_510), row("Cat", 3, 40_840)];
    expect(recapHeadline(me, podium, 6, "December", nameOf)).toEqual({
      title: "You finished 4th of 6",
      sub: "2,844 points behind Cat on 3rd",
    });
    expect(recapHeadline(me, podium, 0, "December", nameOf).title).toBe("You finished 4th");
  });
});

describe("the recap of a player who did not score", () => {
  it("says the month now is wide open, and from its eighth day how much is left", () => {
    // Sun, Jan 3, 2027, 10:00 in Berlin
    const early = recapInvite(Date.UTC(2027, 0, 3, 9));
    expect(early.title).toBe("January is wide open");
    expect(early.body).toBe("One closed loop puts you on the board.");
    expect(recapInvite(Date.UTC(2027, 0, 7, 22)).body).toBe("One closed loop puts you on the board.");
    // Jan 8: day 8
    expect(recapInvite(Date.UTC(2027, 0, 8, 9)).body).toBe(
      "23 days of January left. One loop puts you on the board; its land keeps scoring in February.",
    );
    expect(recapInvite(Date.UTC(2027, 0, 30, 9)).body).toMatch(/^1 day of January left\./);
    expect(recapInvite(Date.UTC(2027, 0, 31, 9)).body).toMatch(/^January ends today\./);
    // Across the change to summer time: March 30 has one day left
    expect(recapInvite(Date.UTC(2027, 2, 30, 9)).body).toMatch(/^1 day of March left\. .* in April\.$/);
  });
});

describe("the podium", () => {
  it("puts second left, first in the middle and third right, steps by rank", () => {
    const cols = podiumColumns([row("Ann", 1, 30), row("Bob", 2, 20), row("Cat", 3, 10)]);
    expect(cols.map((c) => c?.row.playerId)).toEqual(["Bob", "Ann", "Cat"]);
    expect(cols.map((c) => c?.step)).toEqual([74, 112, 46]);
  });

  it("stands ties equally high", () => {
    const cols = podiumColumns([row("Ann", 1, 30), row("Bob", 1, 30), row("Cat", 3, 10)]);
    expect(cols.map((c) => c?.step)).toEqual([112, 112, 46]);
  });

  it("keeps first in the middle with fewer scorers", () => {
    expect(podiumColumns([row("Ann", 1, 30), row("Bob", 2, 20)]).map((c) => c?.row.playerId ?? null)).toEqual([
      "Bob",
      "Ann",
      null,
    ]);
    expect(podiumColumns([row("Ann", 1, 30)]).map((c) => c?.row.playerId ?? null)).toEqual([null, "Ann", null]);
  });
});

describe("the recap's parts", () => {
  it("names the tiles", () => {
    expect(runsLabel(1)).toBe("run that claimed land");
    expect(runsLabel(4)).toBe("runs that claimed land");
  });

  const owners = new Owners(
    [
      { id: "b", name: "Bob", colorIndex: 1 },
      { id: "c", name: "Cleo", colorIndex: 2 },
    ],
    { id: "me", name: "Ann", colorIndex: 0 },
  );

  it("says what won an award", () => {
    expect(awardAmountText("bite", 12_080_000)).toBe("1,208 ha");
    expect(awardAmountText("landmarks", 41)).toBe("41 days");
    expect(awardAmountText("landmarks", 1)).toBe("1 day");
    expect(awardAmountText("circle", 39)).toBe("39.0 %");
  });

  it("says under my award whom I won it with, else what it counts", () => {
    const detail = (kind: string, winners: string[][], more = {}, from: string | null = null) =>
      myAwardDetail(
        { kind, value: 1, winners, ...more },
        awardWinners(winners, owners),
        from ? owners.resolve(from) : null,
        DEC,
        BERLIN,
      );
    expect(detail("bite", [["me"]], { atMs: DEC - 48 * HOUR })).toBe("Nov 29");
    expect(detail("bite", [["b"], ["me"]])).toBe("shared with Bob");
    expect(detail("thief", [["me"]], {}, "c")).toBe("most from Cleo");
    expect(detail("thief", [["me"], ["c"], ["b"]])).toBe("shared with Bob and Cleo");
    expect(detail("explorer", [["me"]])).toBe("new land");
    expect(detail("gardener", [["me"]])).toBe("kept fresh");
    expect(detail("landmarks", [["me"]])).toBe("holding landmarks");
    expect(detail("circle", [["me"]])).toBe("of a perfect circle");
    expect(detail("team", [["b", "me"]])).toBe("with Bob");
    expect(
      detail("team", [
        ["b", "c"],
        ["c", "me"],
      ]),
    ).toBe("with Cleo · shared with Bob & Cleo");
    // Both tied pairs are mine
    expect(
      detail("team", [
        ["b", "me"],
        ["c", "me"],
      ]),
    ).toBe("with Bob and Cleo");
  });

  it("names the winners with me first", () => {
    expect(winnerNames(awardWinners([["c"], ["b"], ["me"]], owners))).toBe("You, Bob and Cleo");
    expect(winnerNames(awardWinners([["b", "me"]], owners))).toBe("You & Bob");
  });

  it("tells my best place, not in an award it does not know", () => {
    const place = { kind: "thief", rank: 2, gap: 400_000, winners: [["b"]] };
    const awards = [
      { kind: "thief", value: 3_404_000, winners: [["b"]] },
      { kind: "landmarks", value: 4, winners: [["b"]] },
    ];
    // 340.4 ha shows as 340, so mine is 300, not 300.4
    expect(myBestAward(place, awards, owners)).toMatchObject({
      title: "2nd Land thief",
      behind: "40.0 ha behind Bob",
      best: "340 ha",
      mine: "300 ha",
      share: 300 / 340,
    });
    expect(myBestAward({ ...place, kind: "landmarks", gap: 1 }, awards, owners)).toMatchObject({
      behind: "1 day behind Bob",
      best: "4 days",
      mine: "3 days",
    });
    // The winner's value reads as in the list, also where rounding reaches the next format
    const near = [{ kind: "thief", value: 999_600, winners: [["b"]] }];
    expect(myBestAward({ ...place, gap: 100_000 }, near, owners)).toMatchObject({ best: "100.0 ha", mine: "90.0 ha" });
    expect(myBestAward({ ...place, winners: [] }, awards, owners)).toBeNull();
    expect(myBestAward({ ...place, kind: "swimmer" }, awards, owners)).toBeNull();
    expect(myBestAward({ ...place, kind: "explorer" }, awards, owners)).toBeNull();
  });

  it("shows the land that ages only when the server sends its shape", () => {
    expect(agingShowable({ m2: 1, percent: 75, atMs: 0 })).toBe(false);
    expect(agingShowable({ m2: 1, percent: 75, atMs: 0, polygons: [[[[0, 0]]]], bounds: [0, 0, 1, 1] })).toBe(true);
  });
});

describe("past months in the standings", () => {
  const dec = { year: 2026, month: 12 };
  const end = Date.UTC(2026, 11, 31, 23);

  it("names who was in it without scoring, me first", () => {
    const players = [
      { id: "a", name: "Ann", isMe: false, createdAtMs: end - 1 },
      { id: "b", name: "Bob", isMe: false },
      { id: "c", name: "Cat", isMe: false, createdAtMs: end + 1 },
      { id: "m", name: "Me", isMe: true, createdAtMs: 0 },
    ];
    expect(didNotScore(players, new Set(["a"]), dec)).toBe("You and Bob did not score in December.");
    expect(didNotScore(players.slice(0, 2), new Set(), dec)).toBe("Ann and Bob did not score in December.");
    expect(didNotScore(players.slice(0, 1), new Set(["a"]), dec)).toBeNull();
  });

  it("adds my place under the winner when folded", () => {
    expect(foldedMine(row("me", 3, 40_840))).toBe("You: 3rd, 4,084");
    expect(foldedMine(row("me", 1, 40_840))).toBeNull();
    expect(foldedMine(undefined)).toBeNull();
  });
});

describe("the recap", () => {
  it("opens by itself once last month is final, once", () => {
    // November is final on Dec 3, 00:00 in Berlin
    expect(recapDue(DEC + 48 * HOUR - 1, null)).toBeNull();
    expect(recapDue(DEC + 48 * HOUR, null)).toBe("2026-11");
    expect(recapDue(DEC + 20 * 24 * HOUR, "2026-10")).toBe("2026-11");
    expect(recapDue(DEC + 20 * 24 * HOUR, "2026-11")).toBeNull();
    expect(recapDue(DEC + 20 * 24 * HOUR, "2026-12")).toBeNull();
    expect(isAfterSeen("2026-11", "garbage")).toBe(true);
  });

  it("shows the new month's card while last month is provisional", () => {
    expect(monthStartDue(DEC - 1, null)).toBeNull();
    expect(monthStartDue(DEC, null)).toBe("2026-11");
    expect(monthStartDue(DEC + 47 * HOUR, "2026-10")).toBe("2026-11");
    expect(monthStartDue(DEC + 47 * HOUR, "2026-11")).toBeNull();
    expect(monthStartDue(DEC + 48 * HOUR, null)).toBeNull();
  });

  it("says where my points came from", () => {
    const { parts, aging } = recapParts(breakdown, 225_630);
    expect(parts.map((p) => p.text)).toEqual(["Land 21,976", "+476 landmarks", "+111 steal"]);
    expect(parts.map((p) => p.tenths)).toEqual([219_760, 4_760, 1_110]);
    expect(aging).toBeNull();
    const aged = recapParts({ ...breakdown, agingCostTenths: 340 }, 225_630);
    expect(aged.aging).toBe("−34 aged");
    // Below 10 points with one decimal
    const small = recapParts({ ...breakdown, landTenths: 42, landmarksTenths: 0, stealBonusTenths: 5 }, 47);
    expect(small.parts.map((p) => p.text)).toEqual(["Land 4.2", "+0.5 steal"]);
  });

  it("tells what ages next and who won", () => {
    const step = { m2: 1_150_000, percent: 75, atMs: Date.UTC(2027, 0, 7, 10) };
    expect(agingLine(step, DEC, BERLIN)).toEqual({
      lead: "115 ha of your land drop to 75 % on Jan 7.",
      rest: "Run a loop around them again to keep full points.",
    });
    expect(agingLine({ ...step, percent: 50, atMs: Date.UTC(2027, 1, 6, 10) }, Date.UTC(2027, 0, 20), BERLIN)).toEqual({
      lead: "115 ha of your land drop to 50 % on Feb 6.",
      rest: "Run a loop around them again to get back to full points.",
    });
    expect(agingChip(step, DEC, BERLIN)).toBe("115 ha → 75 % on Jan 7");
  });

  it("reads the ranks as the card says them", () => {
    expect([1, 2, 3, 4, 11, 12, 13, 21, 22, 101].map(ordinal)).toEqual([
      "1st",
      "2nd",
      "3rd",
      "4th",
      "11th",
      "12th",
      "13th",
      "21st",
      "22nd",
      "101st",
    ]);
  });
});
