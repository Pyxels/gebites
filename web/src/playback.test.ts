import { describe, expect, it } from "vitest";
import {
  dotAt,
  grownLand,
  loopsDown,
  loopStartMs,
  PLAYBACK_MS,
  playbackFeatures,
  playbackMs,
  playbackPath,
  playbackStampFeatures,
  runnerLandsOf,
} from "./playback";
import { STAMP_DROP_MS, STAMP_MS, type StampLand } from "./stamp";
import type { PlaybackLoopDto, PolygonCoords, RunTrackDto } from "./types";

const p = (lon: number) => ({ lat: 50, lon, tMs: 0 });
const run = (lons: number[], segmentStarts: number[] = [], back: number[] = []): RunTrackDto => ({
  runId: "r",
  playerId: "ann",
  startedAtMs: 0,
  endedAtMs: 0,
  points: lons.map(p),
  segmentStarts,
  closingLine: back.map(p),
});
// Two parts of the same length with a pause far away between them (as app PlaybackTest)
const parts = playbackPath(run([8.0, 8.001, 8.002, 8.01, 8.011, 8.012], [3]));

const square = (x: number): PolygonCoords => [
  [
    [x, 50],
    [x + 1, 50],
    [x + 1, 51],
    [x, 50],
  ],
];

describe("run playback", () => {
  it("runs the dot at an even speed and jumps the pause", () => {
    expect(dotAt(parts, 0)![0]).toBeCloseTo(8.0, 9);
    expect(dotAt(parts, PLAYBACK_MS / 4)![0]).toBeCloseTo(8.001, 6);
    expect(dotAt(parts, PLAYBACK_MS / 2 + 10)![0]).toBeGreaterThan(8.01);
    expect(dotAt(parts, PLAYBACK_MS)![0]).toBeCloseTo(8.012, 9);
    expect(dotAt(parts, PLAYBACK_MS * 3)![0]).toBeCloseTo(8.012, 9);
    expect(dotAt(playbackPath(run([])), 0)).toBeNull();
  });

  it("stamps a loop in when the dot closes it, the line back's at the end", () => {
    expect(loopStartMs(parts, 0)).toBe(0);
    expect(loopStartMs(parts, 2)).toBe(PLAYBACK_MS / 2);
    expect(loopStartMs(parts, 3)).toBe(PLAYBACK_MS / 2);
    expect(loopStartMs(parts, 5)).toBe(PLAYBACK_MS);
    const closed = playbackPath(run([8.0, 8.001, 8.002], [], [8.002, 8.0]));
    expect(loopStartMs(closed, 2)).toBe(PLAYBACK_MS / 2);
    expect(loopStartMs(closed, 3)).toBe(PLAYBACK_MS);
    expect(dotAt(closed, (PLAYBACK_MS * 3) / 4)![0]).toBeCloseTo(8.001, 6);
  });

  it("ends with the last stamp, the land growing as each loop comes down", () => {
    expect(playbackMs([])).toBe(PLAYBACK_MS);
    expect(playbackMs([0, PLAYBACK_MS])).toBe(PLAYBACK_MS + STAMP_MS);
    expect(loopsDown([0, 1000], STAMP_DROP_MS - 1)).toBe(0);
    expect(loopsDown([0, 1000], STAMP_DROP_MS)).toBe(1);
    expect(loopsDown([0, 1000], 1000 + STAMP_DROP_MS)).toBe(2);
    const loops: PlaybackLoopDto[] = [
      { index: 1, lands: [{ seq: 1, owners: ["ann"], polygons: [square(0)], agingPercent: 100, bounds: [] }] },
      {
        index: 2,
        lands: [{ seq: 1, owners: ["bob"], polygons: [square(1), square(2)], agingPercent: 100, bounds: [] }],
      },
    ];
    expect(grownLand(loops, 0)).toEqual([]);
    expect(grownLand(loops, 1)).toEqual([square(0)]);
    expect(grownLand(loops, 2)).toHaveLength(3);
    // A loop's land as one shape, when the server sends it, instead of its holders' pieces
    const joined = [loops[0]!, { ...loops[1]!, land: [square(4)] }];
    expect(grownLand(joined, 2)).toEqual([square(0), square(4)]);
  });

  it("stamps each loop's land in the runner's look, whoever holds it now", () => {
    const loops: PlaybackLoopDto[] = [
      { index: 1, lands: [{ seq: 1, owners: ["bob"], polygons: [square(0)], agingPercent: 50, bounds: [] }] },
      { index: 2, land: [square(4)], lands: [] },
      { index: 3, lands: [] },
    ];
    const lands = runnerLandsOf(loops, { pastel: "#aabbcc", base: "#112233" });
    expect(lands.map((l) => l.length)).toEqual([1, 1, 0]);
    expect(lands[0]![0]).toMatchObject({ polygons: [square(0)], pastel: "#aabbcc", base: "#112233" });
    expect(lands[0]![0]!.pattern).toBeUndefined();
    expect(lands[1]![0]!.polygons).toEqual([square(4)]);
    const [[west, south], [east, north]] = lands[1]![0]!.bounds;
    expect(west).toBeLessThan(east);
    expect(south).toBeLessThan(north);
  });

  it("shows the start marker and the dot", () => {
    const f = playbackFeatures(parts, PLAYBACK_MS, "#123456").features;
    expect(f.map((x) => x.properties?.kind)).toEqual(["start", "dot"]);
    expect(f.every((x) => x.properties?.base === "#123456")).toBe(true);
    expect(f.map((x) => (x.geometry as { coordinates: number[] }).coordinates[0])).toEqual([8.0, 8.012]);
    expect(playbackFeatures(playbackPath(run([])), 0, "#000").features).toEqual([]);
  });

  it("stamps each loop's land in together", () => {
    const land: StampLand = {
      seq: 1,
      polygons: [square(0)],
      bounds: [
        [0, 50],
        [1, 51],
      ],
      pastel: "#a",
      base: "#b",
    };
    const lands = [[land, land], [land]];
    const starts = [0, 100];
    expect(playbackStampFeatures(lands, starts, 10).features).toHaveLength(2);
    expect(playbackStampFeatures(lands, starts, 110).features).toHaveLength(3);
    expect(playbackStampFeatures(lands, starts, STAMP_MS).features).toHaveLength(1);
    expect(playbackStampFeatures(lands, starts, 100 + STAMP_MS).features).toHaveLength(0);
  });
});
