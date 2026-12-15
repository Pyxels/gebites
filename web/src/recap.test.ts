import { describe, expect, it } from "vitest";
import { formatDayTime, ordinal } from "./format";
import {
  agingLine,
  agingShowable,
  biggestLabel,
  didNotScore,
  existed,
  foldedMine,
  isAfterSeen,
  isNewcomerStart,
  monthStartDue,
  monthStartFinal,
  monthStartText,
  podiumColumns,
  provisionalNote,
  provisionalPill,
  recapDue,
  recapHeadline,
  recapInvite,
  recapParts,
  runsLabel,
  shownMonthStart,
  winnerLine,
} from "./recap";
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
    expect(monthStartText("January", true)).toContain("Your land stays yours");
    expect(monthStartText("January", false)).not.toContain("Your land");
    expect(monthStartText("January", false)).toContain("scores for January right away");
    expect(monthStartText("January", true)).toMatch(/^A new season: everyone starts at 0 points again\./);
  });

  it("says when last month is final, my place so far and what can still change it", () => {
    // Fri, Jan 1, 2027, 15:00 in Berlin; December is final on Sun, Jan 3, 00:00
    const now = Date.UTC(2027, 0, 1, 14);
    const final = monthStartFinal("December", Date.UTC(2027, 0, 2, 23), now, { rank: 1, tenths: 225_620 });
    expect(final.lead).toBe("December is final in 33 hours (Sat night, midnight).");
    expect(final.mine).toBe("You are 1st with 22,562 points so far.");
    expect(final.rest).toBe("Until then, deleting a run or changing who ran together can still change the result.");
    expect(monthStartFinal("December", Date.UTC(2027, 0, 2, 23), now, null).mine).toBeNull();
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
      "Provisional until Sat night, midnight (33 h left): deleting a run or changing who ran together can still change it.",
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
    expect(early.body).toBe(
      "Everyone started again at 0 points, and old land earns less the longer nobody runs it again. One closed loop puts you on the board.",
    );
    expect(recapInvite(Date.UTC(2027, 0, 7, 22)).body).toMatch(/^Everyone started again/);
    // Jan 8: day 8
    expect(recapInvite(Date.UTC(2027, 0, 8, 9)).body).toBe(
      "23 days of January left. One closed loop puts you on the board, and the land keeps scoring in February.",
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
    expect(cols.map((c) => c?.step)).toEqual([88, 128, 60]);
  });

  it("stands ties equally high", () => {
    const cols = podiumColumns([row("Ann", 1, 30), row("Bob", 1, 30), row("Cat", 3, 10)]);
    expect(cols.map((c) => c?.step)).toEqual([128, 128, 60]);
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
    expect(biggestLabel("You", true, "Dec 10")).toBe("biggest loop · yours, Dec 10");
    expect(biggestLabel("Ann", false, "Dec 10")).toBe("biggest loop · Ann's, Dec 10");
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
    expect(foldedMine(row("me", 3, 40_840))).toBe("You: 3rd · 4,084 pts");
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
      lead: "115 ha of your land earn only 75 % from Jan 7.",
      rest: "Run a loop around them again to keep full points.",
    });
    expect(agingLine({ ...step, percent: 50, atMs: Date.UTC(2027, 1, 6, 10) }, Date.UTC(2027, 0, 20), BERLIN)).toEqual({
      lead: "115 ha of your land drop to 50 % on Feb 6.",
      rest: "Run a loop around them again to get back to full points.",
    });
    expect(winnerLine("Ann", false, "2026-12", 225_620)).toBe("Ann won December with 22,562 points");
    expect(winnerLine("You", true, "2026-12", 10)).toBe("You won December with 1 point");
  });

  it("reads the lock time and ranks as the card says them", () => {
    expect(formatDayTime(Date.UTC(2027, 0, 2, 23), BERLIN)).toBe("Sun, Jan 3, 00:00");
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
