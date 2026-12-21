import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  MapMotion,
  motionAsk,
  padBox,
  worldBox,
  withinWait,
  type BoundingBox,
  type MotionBoard,
  type MotionDeps,
  type MotionMarks,
} from "./motion";
import { paths } from "./api";
import { Owners } from "./owners";
import type { AgedDto, FreshDto, MapViewDto, PlayerDto, PolygonCoords } from "./types";

const players: PlayerDto[] = [
  { id: "ann", name: "Ann", colorIndex: 0 },
  { id: "bob", name: "Bob", colorIndex: 1 },
];
const owners = new Owners(players, players[0]!);

const square: PolygonCoords = [
  [
    [0, 50],
    [1, 50],
    [1, 51],
    [0, 51],
    [0, 50],
  ],
];

const view = (lastSeq: number, atMs?: number): MapViewDto => ({
  lastSeq,
  lands: [],
  badges: [],
  holders: [],
  players,
  landmarks: [],
  tracks: {},
  atMs,
});

const fresh: FreshDto = {
  lastSeq: 5,
  lands: [{ seq: 5, owners: ["ann"], polygons: [square], agingPercent: 100, bounds: [0, 50, 1, 51] }],
};
const aged: AgedDto = {
  atMs: 2_000,
  lands: [{ owners: ["bob"], polygons: [square], edge: [], fromPercent: 100, toPercent: 75, bounds: [0, 50, 1, 51] }],
};

/** A [MapMotion] with marks [start], answers from [answers], a page shown while [page.shown], and what it did. */
function setUp(start: MotionMarks, answers: { fresh?: Promise<FreshDto>; aged?: Promise<AgedDto> } = {}) {
  let marks = start;
  const page = { shown: true, show: () => {}, active: true, box: null as BoundingBox | null };
  const asked: string[] = [];
  const played: string[] = [];
  const deps: MotionDeps = {
    fresh: (since) => {
      asked.push(`fresh ${since}`);
      return answers.fresh ?? Promise.resolve(fresh);
    },
    aged: (since, at, bbox) => {
      asked.push(`aged ${since} ${at}${bbox ? ` ${bbox.join(",")}` : ""}`);
      return answers.aged ?? Promise.resolve(aged);
    },
    loadMarks: () => marks,
    saveMarks: (m) => {
      marks = m;
    },
    now: () => 9_000,
    shown: () => page.shown,
    untilShown: () => new Promise<void>((resolve) => (page.show = resolve)),
    active: () => page.active,
    bounds: () => page.box,
    waitMs: 1_500,
  };
  const board: MotionBoard = {
    stamp: (lands) => played.push(`stamp ${lands.map((l) => l.seq).join()}`),
    stopStamp: () => played.push("stop stamp"),
    ageFade: (a) => played.push(`age ${a.lands?.length}`),
    stopAgeFade: () => played.push("stop age"),
  };
  const motion = new MapMotion(
    deps,
    () => board,
    () => owners,
  );
  return { motion, asked, played, page, marks: () => marks };
}

describe("withinWait", () => {
  beforeEach(() => void vi.useFakeTimers());
  afterEach(() => void vi.useRealTimers());

  it("gives the answer that comes in time", async () => {
    await expect(withinWait(Promise.resolve(3), 100)).resolves.toBe(3);
  });

  it("gives null for an answer that fails or does not come in time", async () => {
    await expect(withinWait(Promise.reject(new Error("offline")), 100)).resolves.toBeNull();
    const late = withinWait(new Promise(() => {}), 100);
    vi.advanceTimersByTime(100);
    await expect(late).resolves.toBeNull();
  });
});

describe("motionAsk", () => {
  it("only sets the marks without any (a join)", () => {
    expect(motionAsk({ stamp: null, aging: null }, 7, 1_000)).toEqual({
      fresh: null,
      aged: null,
      marks: { stamp: 7, aging: 1_000 },
    });
  });

  it("asks for the claims after the mark and the land aged after it, up to the view's time", () => {
    expect(motionAsk({ stamp: 4, aging: 500 }, 7, 1_000)).toEqual({
      fresh: 4,
      aged: 500,
      marks: { stamp: 7, aging: 1_000 },
    });
  });

  it("asks nothing for a view already shown, and never moves the aging mark back", () => {
    expect(motionAsk({ stamp: 7, aging: 1_500 }, 7, 1_000)).toEqual({
      fresh: null,
      aged: null,
      marks: { stamp: 7, aging: 1_500 },
    });
    // A log that went back only sets the mark
    expect(motionAsk({ stamp: 9, aging: 1_000 }, 7, 1_000)).toEqual({
      fresh: null,
      aged: null,
      marks: { stamp: 7, aging: 1_000 },
    });
  });

  it("never moves the stamp mark back for a view older than the one shown last", () => {
    // A hidden tab's view at claim 95 after another tab showed claim 100 at a later time
    expect(motionAsk({ stamp: 100, aging: 2_000 }, 95, 1_000)).toEqual({
      fresh: null,
      aged: null,
      marks: { stamp: 100, aging: 2_000 },
    });
  });
});

describe("MapMotion", () => {
  it("draws a view with nothing new at once, setting the marks", () => {
    const { motion, asked, marks } = setUp({ stamp: null, aging: null });
    expect(motion.hold(view(5, 1_000))).toBeNull();
    expect(asked).toEqual([]);
    expect(marks()).toEqual({ stamp: 5, aging: 1_000 });
  });

  it("holds a new view until the server said what moves, then plays it once, as of the view's time", async () => {
    const { motion, asked, played, marks } = setUp({ stamp: 4, aging: 500 });
    const v = view(5, 2_000);
    const held = motion.hold(v);
    expect(held).not.toBeNull();
    // Another render of the same view waits for the same answer
    expect(motion.hold(v)).toBe(held);
    expect(asked).toEqual(["fresh 4", "aged 500 2000"]);
    const play = await held!;
    // Nothing moves and the marks stay until it plays: a render meanwhile plays it instead
    expect(played).toEqual([]);
    expect(marks()).toEqual({ stamp: 4, aging: 500 });
    play();
    play();
    expect(played).toEqual(["stamp 5", "age 1"]);
    expect(marks()).toEqual({ stamp: 5, aging: 2_000 });
    // Played: drawn again at once
    expect(motion.hold(v)).toBeNull();
  });

  it("shows the land without motion when the answer does not come in time", async () => {
    vi.useFakeTimers();
    try {
      const { motion, played, marks } = setUp({ stamp: 4, aging: 9_000 }, { fresh: new Promise(() => {}) });
      const held = motion.hold(view(5, 9_000))!;
      vi.advanceTimersByTime(1_500);
      (await held)();
      expect(played).toEqual([]);
      expect(marks()).toEqual({ stamp: 5, aging: 9_000 });
    } finally {
      vi.useRealTimers();
    }
  });

  it("asks as of now for a view of an older server", () => {
    const { motion, asked } = setUp({ stamp: 5, aging: 500 });
    void motion.hold(view(5));
    expect(asked).toEqual(["aged 500 undefined"]);
  });

  it("in a hidden page waits until it shows", async () => {
    const { motion, asked, page } = setUp({ stamp: 4, aging: 500 });
    page.shown = false;
    const held = motion.hold(view(5, 2_000))!;
    await Promise.resolve();
    expect(asked).toEqual([]);
    page.shown = true;
    page.show();
    await held;
    expect(asked).toEqual(["fresh 4", "aged 500 2000"]);
  });

  it("catches up on a view drawn under a card, not while a view waits, and not twice", async () => {
    const { motion, asked, played } = setUp({ stamp: 4, aging: 2_000 });
    motion.catchUp();
    expect(asked).toEqual([]);
    motion.drawn(view(5, 2_000));
    motion.catchUp();
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(played).toEqual(["stamp 5"]);
    motion.catchUp();
    expect(asked).toEqual(["fresh 4"]);
    // A view waiting for its answer plays itself
    const waiting = setUp({ stamp: 4, aging: 2_000 }, { fresh: new Promise(() => {}) });
    waiting.motion.drawn(view(5, 2_000));
    void waiting.motion.hold(view(6, 2_000));
    waiting.motion.catchUp();
    expect(waiting.asked).toEqual(["fresh 4"]);
    // A view drawn without its motion (off meanwhile) plays it once on again
    const drawn = setUp({ stamp: 4, aging: 2_000 });
    const v = view(5, 2_000);
    void drawn.motion.hold(v);
    drawn.motion.drawn(v);
    drawn.motion.catchUp();
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(drawn.played).toEqual(["stamp 5"]);
    expect(drawn.asked).toEqual(["fresh 4"]);
  });

  it("keeps a motion held while the map went off for when it is on again", async () => {
    const { motion, played, marks, page } = setUp({ stamp: 4, aging: 2_000 });
    const v = view(5, 2_000);
    const held = motion.hold(v)!;
    // A card opens while the answer comes: drawn without its motion, the marks stay
    page.active = false;
    (await held)();
    motion.drawn(v);
    expect(played).toEqual([]);
    expect(marks()).toEqual({ stamp: 4, aging: 2_000 });
    page.active = true;
    motion.catchUp();
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(played).toEqual(["stamp 5"]);
    expect(marks()).toEqual({ stamp: 5, aging: 2_000 });
  });

  it("plays the shown view when a newer one replaced the held one while the map was off", async () => {
    const { motion, played, marks, page, asked } = setUp({ stamp: 4, aging: 2_000 });
    const older = motion.hold(view(5, 2_000))!;
    page.active = false;
    (await older)();
    // A poll brings a newer view under the card: drawn as it is, the held one never plays
    const newer = view(7, 2_000);
    motion.drawn(newer);
    page.active = true;
    motion.catchUp();
    await new Promise((resolve) => setTimeout(resolve, 0));
    // Asked again from the marks that never moved: the land of both views stamps in (the answer here holds seq 5)
    expect(asked).toEqual(["fresh 4", "fresh 4"]);
    expect(played).toEqual(["stamp 5"]);
    expect(marks()).toEqual({ stamp: 7, aging: 2_000 });
  });

  it("asks nothing for a view a newer one replaced while the page was hidden", async () => {
    const { motion, asked, page } = setUp({ stamp: 4, aging: 2_000 });
    page.shown = false;
    const older = motion.hold(view(5, 2_000))!;
    const showOlder = page.show;
    const newer = motion.hold(view(6, 2_000))!;
    page.shown = true;
    showOlder();
    page.show();
    (await older)();
    await newer;
    expect(asked).toEqual(["fresh 4"]);
  });

  it("asks for the aged land around the camera only", () => {
    const { motion, asked, page } = setUp({ stamp: 5, aging: 500 });
    page.box = [10, 50, 12, 52];
    void motion.hold(view(5, 2_000));
    expect(asked).toEqual(["aged 500 2000 9.5,49.5,12.5,52.5"]);
  });
});

describe("worldBox", () => {
  it("wraps a copy of the world back and gives up across the antimeridian", () => {
    expect(worldBox([10, 50, 12, 52])).toEqual([10, 50, 12, 52]);
    expect(worldBox([370, 50, 372, 52])).toEqual([10, 50, 12, 52]);
    expect(worldBox([-350, 50, -348, 52])).toEqual([10, 50, 12, 52]);
    expect(worldBox([170, 50, 190, 52])).toBeNull();
    expect(worldBox([-200, 50, 200, 52])).toBeNull();
  });
});

describe("padBox", () => {
  it("grows the box a quarter on each side, within the world", () => {
    expect(padBox([10, 50, 12, 52])).toEqual([9.5, 49.5, 12.5, 52.5]);
    expect(padBox([-180, -90, 180, 90])).toEqual([-180, -90, 180, 90]);
  });
});

describe("paths.aged", () => {
  it("passes the camera's box as west,south,east,north", () => {
    expect(paths.aged(500, 2_000, [9.5, 49.5, 12.123456789, 52.5])).toBe(
      "/view/aged?since=500&at=2000&bbox=9.5,49.5,12.12346,52.5",
    );
    expect(paths.aged(500)).toBe("/view/aged?since=500");
  });
});
