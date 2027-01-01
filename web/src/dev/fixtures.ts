// A small made-up world for `npm run dev -- --mode mock`: the screens can be looked at without a server. Never part of
// the build.
import { FINAL_AFTER_MS, parseSeason, seasonEndMs, seasonOf, seasonStartMs, shownTenths } from "../format";
import type {
  BadgeDto,
  BreakdownDto,
  HistoryDto,
  HistoryFrameDto,
  JoinRequestDto,
  LandStoryDto,
  RecapDto,
  AwardDto,
  SketchDto,
  MyRunDto,
  MyUnclaimedRunDto,
  PlayerEntryDto,
  PlayerViewDto,
  PolygonCoords,
  RunDetailDto,
  RunTrackDto,
  SeasonGraphDto,
  StandingsGraphDto,
  NewsDto,
  TakenDto,
  FreshDto,
  TrackPoint,
  DeviceDto,
  LandDto,
  LandmarkDto,
  LonLat,
  MapViewDto,
  PlayerDto,
  StandingsDto,
  UploadResult,
  GpxPreviewDto,
  GarminActivityDto,
  PolarExerciseDto,
} from "../types";

const HOUR = 3_600_000;
const DAY = 24 * HOUR;

export const ME: PlayerDto = { id: "p-me", name: "Jonas", colorIndex: 0 };
export const PLAYERS: PlayerDto[] = [
  ME,
  { id: "p-lena", name: "Lena", colorIndex: 1 },
  { id: "p-tom", name: "Tom", colorIndex: 2 },
  { id: "p-mia", name: "Mia", colorIndex: 3 },
  { id: "p-ole", name: "Ole", colorIndex: 4 },
  { id: "p-ida", name: "Ida", colorIndex: 5 },
];

/** A rough circle of [r] metres around [c], as a closed ring. */
function blob(c: LonLat, r: number, wobble = 0.25, n = 24): LonLat[] {
  const ring: LonLat[] = [];
  for (let i = 0; i < n; i++) {
    const a = (2 * Math.PI * i) / n;
    const k = 1 + wobble * Math.sin(3 * a + c[0] * 100);
    const dLat = (r * k * Math.sin(a)) / 111_320;
    const dLon = (r * k * Math.cos(a)) / (111_320 * Math.cos((c[1] * Math.PI) / 180));
    ring.push([+(c[0] + dLon).toFixed(6), +(c[1] + dLat).toFixed(6)]);
  }
  ring.push(ring[0]!);
  return ring;
}

const area = (r: number) => Math.PI * r * r;

// Around the Alster in Hamburg
const C: LonLat = [10.0, 53.565];
const at = (dx: number, dy: number): LonLat => [C[0] + dx / 66_000, C[1] + dy / 111_320];

/** Who holds which landmark now, and since how long (rule 18: each holder scores it as 20 ha more). */
const LANDMARK_HOLDS = [
  { landmarkId: "lm-tower", owners: [ME.id], agoMs: 2 * DAY },
  { landmarkId: "lm-bridge", owners: [ME.id, "p-lena"].sort(), agoMs: 5 * HOUR },
];

/** Who held which landmark at [atMs]. */
export const holdersOf = (now: number, atMs: number) =>
  LANDMARK_HOLDS.filter((h) => now - h.agoMs <= atMs).map((h) => ({
    landmarkId: h.landmarkId,
    owners: h.owners,
    sinceMs: now - h.agoMs,
  }));

/** The photos the landmarks show when the mock starts: a picture's id, who added it, and what it shows (an SVG). */
export const LANDMARK_PHOTOS = [
  {
    landmarkId: "lm-tower",
    id: "pic-tower",
    by: ME.id,
    svg: scene("#f7b267", "#7a4b2a", "M700,1100V420L800,250L900,420V1100Z"),
  },
  {
    landmarkId: "lm-bridge",
    id: "pic-bridge",
    by: "p-lena",
    svg: scene(
      "#8ecae6",
      "#4a5568",
      "M0,760H1600V840H0ZM300,760V430H350V760ZM1250,760V430H1300V760ZM325,430Q800,860 1275,430V460Q800,890 325,460Z",
    ),
  },
];

/** Reactions to them, the oldest first. */
export const PHOTO_REACTIONS: { pictureId: string; playerId: string; emoji: string }[] = [
  { pictureId: "pic-tower", playerId: "p-lena", emoji: "heart" },
  { pictureId: "pic-tower", playerId: "p-tom", emoji: "wow" },
  { pictureId: "pic-tower", playerId: "p-mia", emoji: "heart" },
  { pictureId: "pic-bridge", playerId: "p-tom", emoji: "fire" },
  { pictureId: "pic-bridge", playerId: "p-mia", emoji: "heart" },
  { pictureId: "pic-bridge", playerId: "p-ida", emoji: "fire" },
];

/** A made-up picture: [shape] in [ink] before a [sky], water below. */
function scene(sky: string, ink: string, shape: string): string {
  return (
    `<svg xmlns="http://www.w3.org/2000/svg" width="1600" height="1200" viewBox="0 0 1600 1200">` +
    `<rect width="1600" height="1200" fill="${sky}"/><circle cx="1250" cy="260" r="90" fill="#fff4d6"/>` +
    `<path d="M0,820Q400,640 800,780T1600,700V1200H0Z" fill="#5a8f5a"/>` +
    `<path d="${shape}" fill="${ink}"/><rect y="980" width="1600" height="220" fill="#2f6690"/></svg>`
  );
}

/** The map as the server would draw it now: the land of the newest run at each spot, my runs' tracks. */
export function mapView(now: number, landmarks: LandmarkDto[], world: MockWorld = mockWorld()): MapViewDto {
  const lands = landsAt(world, Infinity, now);
  return {
    lastSeq: lastSeqOf(world),
    lands,
    badges: badgesOf(lands),
    holders: holdersOf(now, now),
    players: PLAYERS,
    landmarks,
    tracks: Object.fromEntries(
      RUNS.filter((r) => r.player === ME.id && !world.deleted.has(r.id)).map((r) => [
        r.id,
        [trackOf(r).map((p) => [p.lon, p.lat] as LonLat)],
      ]),
    ),
  };
}

export function initialLandmarks(now: number): LandmarkDto[] {
  const lm = (
    id: string,
    name: string,
    icon: string,
    p: LonLat,
    by: string,
    extra: Partial<LandmarkDto> = {},
  ): LandmarkDto => ({ id, name, icon, lon: p[0], lat: p[1], proposedBy: by, proposedAtMs: now - 3 * DAY, ...extra });
  return [
    lm("lm-tower", "Fernsehturm", "tower", at(50, 80), "p-lena", { state: "approved", approvedAtMs: now - 3 * DAY }),
    lm("lm-bridge", "Kennedybrücke", "bridge", at(350, 450), "p-tom", { state: "approved", approvedAtMs: now - DAY }),
    lm("lm-tree", "Alte Eiche", "tree", at(-2000, 1500), ME.id, { state: "approved", approvedAtMs: now - 6 * DAY }),
    lm("lm-cafe", "Café Lena", "cafe", at(-800, 350), "p-mia", {
      votes: [{ playerId: "p-tom", yes: true, atMs: now - DAY }],
      proposedAtMs: now - 2 * DAY,
    }),
    lm("lm-pool", "Freibad", "pool", at(1600, -900), "p-ole", {
      votes: [{ playerId: "p-tom", yes: false, atMs: now - DAY }],
      proposedAtMs: now - 6.5 * DAY,
    }),
    lm("lm-hill", "Rodelberg", "hill", at(2200, 2000), "p-tom", {
      votes: [{ playerId: ME.id, yes: true, atMs: now - DAY }],
    }),
    lm("lm-mine", "Bootshaus", "harbour", at(-1500, 2500), ME.id, { proposedAtMs: now - DAY }),
    lm("lm-old", "Kiosk", "market", at(2500, -2500), ME.id, { state: "expired", proposedAtMs: now - 20 * DAY }),
    lm("lm-no", "Wasserturm", "tower", at(-2600, -1800), ME.id, {
      state: "rejected",
      votes: [
        { playerId: "p-tom", yes: false, atMs: now - 3 * DAY },
        { playerId: "p-lena", yes: false, atMs: now - 2 * DAY },
      ],
      proposedAtMs: now - 4 * DAY,
      rejectedAtMs: now - 2 * DAY,
    }),
  ];
}

/** Where a row's points come from in a season, in exact points (land after aging, what aging cost, the bonuses). */
interface Parts {
  land: number;
  agingCost: number;
  groupBonus: number;
  stealBonus: number;
  landmarks: number;
}

/** The slices points are summed in: fine enough for made-up standings. */
const SLICE_MS = 30 * 60_000;

/** Landmark bonus as land, 20 ha per landmark held. */
const LANDMARK_HA = 20;

/** When each run's land was held: from its claim until a later run at its spot took it (open: still held). */
function holdingsOf(w: MockWorld) {
  return alive(w).map((r) => {
    const taker = takerOf(w, r);
    return { r, fromMs: timeOf(w, r), untilMs: taker ? timeOf(w, taker) : Infinity };
  });
}

/** The land of [r] at [t]: its loop, less the newer loops of its owners inside it once they were run. */
function heldM2At(w: MockWorld, r: MockRun, t: number): number {
  const inner = alive(w).filter((x) => x.within === r.spot && timeOf(w, x) <= t);
  return area(r.r) - inner.reduce((sum, x) => sum + area(x.r), 0);
}

/**
 * Everyone's points from [startMs] to [endMs], as the server counts them: 1 point per hectare per day, aged (rule 30)
 * with the group bonus on top (rule 31), the steal bonus of the claims in it (rule 32) and 20 ha per landmark held.
 */
function partsIn(w: MockWorld, startMs: number, endMs: number): Map<string, Parts> {
  const parts = new Map<string, Parts>(
    PLAYERS.map((p) => [p.id, { land: 0, agingCost: 0, groupBonus: 0, stealBonus: 0, landmarks: 0 }]),
  );
  const holdings = holdingsOf(w);
  for (let t = startMs; t < endMs; t += SLICE_MS) {
    const dt = Math.min(SLICE_MS, endMs - t);
    const mid = t + dt / 2;
    const days = dt / DAY;
    for (const h of holdings) {
      if (mid < h.fromMs || mid >= h.untilMs) continue;
      const fresh = (heldM2At(w, h.r, mid) / 10_000) * days;
      const share = agingOf(h.fromMs, mid).agingPercent / 100;
      const group = groupBonusOf(h.r.owners.length) / 100;
      for (const id of h.r.owners) {
        const p = parts.get(id)!;
        p.land += fresh * share;
        p.agingCost += fresh * (1 - share);
        p.groupBonus += fresh * share * group;
      }
    }
  }
  for (const r of alive(w)) {
    const t = timeOf(w, r);
    if (t < startMs || t >= endMs) continue;
    for (const id of r.owners) parts.get(id)!.stealBonus += stealOf(w, r);
  }
  for (const l of LANDMARK_HOLDS) {
    const days = Math.max(0, endMs - Math.max(startMs, w.start - l.agoMs)) / DAY;
    for (const id of l.owners) parts.get(id)!.landmarks += LANDMARK_HA * days;
  }
  return parts;
}

const totalOf = (p: Parts) => p.land + p.groupBonus + p.stealBonus + p.landmarks;

/** The parts as shown next to a score shown as [rowTenths], as core's `PointsBreakdown.shown` works them out. */
function breakdownOf(p: Parts, rowTenths: number): BreakdownDto {
  const unit = rowTenths < 100 ? 1 : 10;
  const parts = [p.land, p.groupBonus, p.stealBonus, p.landmarks].map((x) => (x * 10) / unit);
  const floors = parts.map((x) => Math.max(0, Math.floor(x + 1e-6)));
  const byRemainder = parts.map((_, i) => i).sort((x, y) => parts[y]! - floors[y]! - (parts[x]! - floors[x]!));
  for (let missing = rowTenths / unit - floors.reduce((x, y) => x + y, 0), i = 0; missing > 0; missing--, i++) {
    floors[byRemainder[i % 4]!]!++;
  }
  return {
    ...p,
    landTenths: floors[0]! * unit,
    agingCostTenths: Math.floor((p.agingCost * 10) / unit + 1e-6) * unit,
    groupBonusTenths: floors[1]! * unit,
    stealBonusTenths: floors[2]! * unit,
    landmarksTenths: floors[3]! * unit,
  };
}

/** A season's standings, worked out from the runs of [w] up to [now]. */
export function standings(season: string, now: number, w: MockWorld = mockWorld(now)): StandingsDto {
  const s = parseSeason(season) ?? seasonOf(now);
  const startMs = seasonStartMs(s);
  const endMs = Math.min(seasonEndMs(s), now);
  const parts = startMs < endMs ? partsIn(w, startMs, endMs) : new Map<string, Parts>();
  const current = endMs === now;
  // The land held at the season's last minute; landmarks only now
  const holdings = holdingsOf(w).filter((h) => h.fromMs <= endMs - 1 && h.untilMs > endMs - 1);
  const rows = PLAYERS.map((player) => {
    const p = parts.get(player.id) ?? { land: 0, agingCost: 0, groupBonus: 0, stealBonus: 0, landmarks: 0 };
    const exact = totalOf(p);
    const tenths = shownTenths(exact);
    const held = LANDMARK_HOLDS.filter((l) => current && l.owners.includes(player.id)).length;
    return {
      playerId: player.id,
      name: player.name,
      colorIndex: player.colorIndex,
      points: Math.floor(exact + 1e-6),
      exact,
      areaM2: holdings
        .filter((h) => h.r.owners.includes(player.id))
        .reduce((sum, h) => sum + heldM2At(w, h.r, endMs - 1), 0),
      bonusM2: held ? held * LANDMARK_HA * 10_000 : undefined,
      shownTenths: tenths,
      breakdown: breakdownOf(p, tenths),
    };
  })
    .sort((x, y) => y.exact - x.exact)
    .map(({ exact: _, ...r }, i) => ({ ...r, rank: i + 1 }));
  const ended = seasonEndMs(s) <= now;
  return { season, final: ended && now >= seasonEndMs(s) + FINAL_AFTER_MS, ended, rows };
}

/** The recap of a final [season], its awards made up (Jonas won some); null while it is not final. */
export function recap(season: string, now: number, w: MockWorld = mockWorld(now)): RecapDto | null {
  const { rows, final } = standings(season, now, w);
  if (!final) return null;
  const scored = rows.filter((r) => (r.shownTenths ?? 0) > 0);
  const startMs = seasonStartMs(parseSeason(season)!);
  return {
    season,
    podium: scored.slice(0, 3),
    mine: scored.find((r) => r.playerId === ME.id),
    runsClaimed: 4,
    scorers: scored.length,
    awards: [
      award(
        "bite",
        [
          [["p-tom"], 12_080_000],
          [["p-lena"], 7_400_000],
          [["p-mia"], 5_100_000],
          [[ME.id], 3_300_000],
        ],
        {
          atMs: startMs + 9 * DAY,
          sketch: sketchOf([{ playerId: "p-tom", ring: blob(C, 1_900, 0.35, 60) }]),
        },
      ),
      award(
        "thief",
        [
          [[ME.id], 3_400_000],
          [["p-lena"], 2_900_000],
          [["p-tom"], 400_000],
        ],
        { from: "p-lena" },
      ),
      award("explorer", [
        [["p-tom"], 8_900_000],
        [["p-ole"], 8_100_000],
        [[ME.id], 6_050_000],
      ]),
      award("gardener", [
        [["p-lena"], 412_000],
        [["p-mia"], 412_000],
      ]),
      award("landmarks", [
        [["p-ole"], 41],
        [[ME.id], 38],
        [["p-tom"], 12],
      ]),
      award(
        "circle",
        [
          [["p-mia"], 62.4],
          [[ME.id], 41.8],
          [["p-ole"], 38.5],
          [["p-tom"], 21.7],
        ],
        {
          sketch: {
            ...sketchOf([{ playerId: "p-mia", ring: blob(C, 1_900, 0.45, 60) }]),
            circle: { x: 500, y: 500, r: 490 },
          },
          circles: { claimedM2: 21_860_000, circleM2: 61_030_000 },
        },
      ),
      award("team", [
        [["p-lena", ME.id], 2_200_000],
        [["p-mia", "p-tom"], 1_600_000],
      ]),
    ],
    special: {
      title: "Mud king",
      text: "Ran the forest loop in the worst rain of the year, twice.",
      winner: "p-lena",
      runnersUp: ["p-tom", ME.id],
    },
    opening: {
      runs: 27,
      players: 6,
      claimedM2: 48_300_000,
      elsewhere: 2,
      sketch: sketchOf(
        Array.from({ length: 25 }, (_, i) => ({
          playerId: PLAYERS[(i * 5 + (i % 3)) % PLAYERS.length]!.id,
          ring: blob(
            at(((i * 1_709) % 5_200) - 2_600, ((i * 2_311) % 6_400) - 3_200),
            350 + ((i * 157) % 600),
            0.3,
            40,
          ),
        })),
      ),
    },
  };
}

/** An award with its [places] (who and what with, best first), ranked and told for me as the server does. */
function award(kind: string, places: [string[], number][], extra: Partial<AwardDto> = {}): AwardDto {
  const all = places.map(([who, value]) => ({ rank: places.filter((p) => p[1] > value).length + 1, who, value }));
  const mine = all.find((s) => s.who.includes(ME.id));
  const rival = mine && (mine.rank === 1 ? all.find((s) => s.rank > 1) : all.findLast((s) => s.rank < mine.rank));
  return {
    kind,
    value: all[0]!.value,
    winners: all.filter((s) => s.rank === 1).map((s) => s.who),
    reached: all.length,
    top: all.slice(0, 3),
    mine,
    rival,
    gap: mine && rival && Math.abs(mine.value - rival.value),
    ...extra,
  };
}

/** [lands] drawn without a map, as the server sends them. */
function sketchOf(lands: { playerId: string; ring: LonLat[] }[]): SketchDto {
  const k = Math.cos((C[1] * Math.PI) / 180);
  const xs = lands.flatMap((l) => l.ring.map((p) => p[0] * k));
  const ys = lands.flatMap((l) => l.ring.map((p) => -p[1]));
  const [x0, y0] = [Math.min(...xs), Math.min(...ys)];
  const [w, h] = [Math.max(...xs) - x0, Math.max(...ys) - y0];
  const scale = 900 / Math.max(w, h);
  return {
    width: Math.round(w * scale + 100),
    height: Math.round(h * scale + 100),
    shapes: lands.map((l) => ({
      playerId: l.playerId,
      rings: [l.ring.flatMap((p) => [Math.round((p[0] * k - x0) * scale + 50), Math.round((-p[1] - y0) * scale + 50)])],
    })),
  };
}

export function currentSeasonKey(now: number): string {
  const d = new Date(now);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}`;
}

/**
 * The preview of a made-up GPX file; words in the file pick the case: "ride", "overlap", "already" (on the server
 * already), "same" (imported another way already), "deleted" (deleted before, until imported [again]), "notrack",
 * "noloop" (a run that closed no loop, to close by hand), "together" (a group's first run, shared with Lena and Mia).
 */
export function gpxPreview(now: number, body: string, again = false): GpxPreviewDto {
  if (!body.includes("<gpx")) return { refusal: "unreadable" };
  if (body.includes("notrack")) return { refusal: "no_track" };
  if (body.includes("deleted") && !again) return { deletedBefore: true };
  const points = blob(at(-200, 900), 300, 0.2, 80).map(([lon, lat], i) => ({ lon, lat, tMs: now - HOUR + i * 20_000 }));
  return {
    run: {
      id: body.includes("noloop")
        ? NO_LOOP_RUN
        : body.includes("together")
          ? GROUP_RUN
          : again
            ? "run-gpx-2"
            : "run-gpx-1",
      startedAtMs: now - HOUR,
      endedAtMs: now - HOUR + 80 * 20_000,
      points,
      imported: true,
    },
    distanceM: 2_140,
    durationMs: 80 * 20_000,
    rideKmh: body.includes("ride") ? 27 : undefined,
    overlapsRunId: body.includes("overlap") ? "run-1" : undefined,
    alreadyImported: body.includes("already") || undefined,
    sameRunId: body.includes("same") ? "run-1" : undefined,
  };
}

/** The import that closed no loop ("noloop" in the file), and the group's first run ("together"). */
export const NO_LOOP_RUN = "run-gpx-noloop";
export const GROUP_RUN = "run-gpx-group";

/** The disputes of the group's first run, one per partner: the claim seq of each partner's run. */
const GROUP_PARTNERS: Record<string, number> = { "p-lena": 1_001, "p-mia": 1_002 };
export const groupDisputeSeqs = Object.values(GROUP_PARTNERS);

/** What saving run [runId] answers: no loop, a group's first run, or land taken from Tom and Lena. */
export function uploadResult(runId = "run-gpx-1"): UploadResult {
  if (runId === NO_LOOP_RUN) return { runId, loops: 0, acceptedAtMs: Date.now() };
  if (runId === GROUP_RUN) {
    return {
      runId,
      loops: 1,
      claimM2: 96_000,
      gainedM2: 96_000,
      sharedWith: Object.keys(GROUP_PARTNERS),
      sharedM2: 81_000,
      acceptedAtMs: Date.now(),
    };
  }
  return {
    runId: "run-gpx-1",
    loops: 1,
    claimM2: 282_000,
    gainedM2: 241_000,
    takenFrom: { "p-tom": 86_000, "p-lena": 12_000 },
    acceptedAtMs: Date.now(),
  };
}

/** An import claims while it ended less than this ago (rule 8), as core's `Imports.MAX_AGE_MS`. */
const IMPORT_AGE = 7 * DAY;

/**
 * What a Garmin check on the server found in the last 8 days: an imported run (run-1, 3 hours ago), a ride and a
 * walk my run-1 covers (Import anyway), a run I deleted (Import again), one without GPS and a skip grown too old.
 */
export function garminActivities(now: number): GarminActivityDto[] {
  const until = (endMs: number) => (now - endMs < IMPORT_AGE ? endMs + IMPORT_AGE : undefined);
  const a = (
    id: number,
    agoMs: number,
    minutes: number,
    typeKey: string,
    outcome: string,
    more: Partial<GarminActivityDto> = {},
  ): GarminActivityDto => {
    const startMs = now - agoMs;
    const endMs = startMs + minutes * 60_000;
    const canImport = outcome === "skipped_fast" || outcome === "skipped_duplicate" || outcome === "deleted";
    return { id, startMs, endMs, typeKey, outcome, importUntilMs: canImport ? until(endMs) : undefined, ...more };
  };
  return [
    a(1005, HOUR, 48, "running", "skipped_fast", { kmh: 24, distanceM: 19_200 }),
    a(1004, 3 * HOUR, 42, "running", "imported", { runId: "run-1", distanceM: 6_400 }),
    a(1003, 3 * HOUR + 5 * 60_000, 30, "walking", "skipped_duplicate", { overlapRunId: "run-1", distanceM: 2_300 }),
    a(1002, 9 * HOUR, 55, "trail_running", "deleted", { distanceM: 8_100 }),
    a(1001, 20 * HOUR, 35, "treadmill_running", "no_gps"),
    a(1000, 7 * DAY + 6 * HOUR, 90, "hiking", "stale", { distanceM: 11_300 }),
  ].sort((x, y) => y.startMs - x.startMs);
}

/**
 * What a Polar check on the server found in the last 8 days: an imported run (opens a run just imported), a ride
 * (Import anyway), a walk I deleted (Import again), a treadmill run without GPS and a hike grown too old.
 */
export function polarExercises(now: number): PolarExerciseDto[] {
  const until = (endMs: number) => (now - endMs < IMPORT_AGE ? endMs + IMPORT_AGE : undefined);
  const e = (
    id: string,
    agoMs: number,
    minutes: number,
    sport: string,
    outcome: string,
    more: Partial<PolarExerciseDto> = {},
  ): PolarExerciseDto => {
    const startMs = now - agoMs;
    const endMs = startMs + minutes * 60_000;
    const canImport = outcome === "skipped_fast" || outcome === "skipped_duplicate" || outcome === "deleted";
    return { id, startMs, endMs, sport, outcome, importUntilMs: canImport ? until(endMs) : undefined, ...more };
  };
  return [
    e("aQlC83", 2 * HOUR, 38, "TRAIL_RUNNING", "imported", { runId: "run-polar-aQlC83", distanceM: 7_200 }),
    e("bX9kP2", 5 * HOUR, 52, "RUNNING", "skipped_fast", { kmh: 27, distanceM: 23_400 }),
    e("c7Hq1Z", 11 * HOUR, 40, "NORDIC_WALKING", "deleted", { distanceM: 3_900 }),
    e("dM4tR8", 18 * HOUR, 30, "TREADMILL_RUNNING", "no_gps"),
    e("eP0wL5", 7 * DAY + 10 * HOUR, 140, "HIKING", "stale", { distanceM: 12_600 }),
  ].sort((x, y) => y.startMs - x.startMs);
}

/** My devices: this browser (named from its user agent), a phone used lately and a tablet never seen since. */
export function initialDevices(now: number, thisLabel: string): DeviceDto[] {
  return [
    { id: "d-pixel", label: "Pixel 8", createdAtMs: now - 40 * DAY, lastSeenAtMs: now - 2 * HOUR },
    { id: "d-this", label: thisLabel, createdAtMs: now - 3 * DAY, lastSeenAtMs: now - 5 * 60_000, current: true },
    { id: "d-ipad", label: "iPad", createdAtMs: now - 9 * DAY },
  ];
}

/** A pairing code from the handover alphabet (base32 without 0, 1, l, o). */
export function pairingCode(): string {
  const alphabet = "abcdefghjkmnpqrstuvwxyz23456789";
  let code = "";
  for (let i = 0; i < 8; i++) code += alphabet[Math.floor(Math.random() * alphabet.length)];
  return code;
}

// The stories (W2): every claim is a run at one of a few spots; a later run at a spot takes the land of the one
// before. Ages are fixed relative to the mock server's start, so the history slider has a few months.

interface MockRun {
  id: string;
  player: string;
  seq: number;
  spot: string;
  c: LonLat;
  r: number;
  /** The owners of its land (a run run together: the group). */
  owners: string[];
  agoMs: number;
  imported?: boolean;
  /** Where the server fetched it from (run-1: Garmin). */
  source?: string;
  /** The spot of older land of the same owners it lies in: that land has a hole there (Look > Land). */
  within?: string;
}

const RUNS: MockRun[] = (
  [
    { id: "run-e0", player: "p-ole", spot: "I", c: at(2100, -1200), r: 230, owners: ["p-ole"], agoMs: 135 * DAY },
    { id: "run-t0", player: "p-tom", spot: "H", c: at(-2200, 900), r: 330, owners: ["p-tom"], agoMs: 100 * DAY },
    { id: "run-o1", player: "p-tom", spot: "A", c: at(0, 0), r: 300, owners: ["p-tom"], agoMs: 75 * DAY },
    { id: "run-l0", player: "p-lena", spot: "J", c: at(1100, 1900), r: 240, owners: ["p-lena"], agoMs: 70 * DAY },
    { id: "run-o2", player: ME.id, spot: "B", c: at(-900, 400), r: 300, owners: [ME.id], agoMs: 62 * DAY },
    { id: "run-2", player: ME.id, spot: "D", c: at(1500, 900), r: 300, owners: [ME.id], agoMs: 50 * DAY },
    { id: "run-m1", player: "p-mia", spot: "C", c: at(-300, -1100), r: 300, owners: ["p-mia"], agoMs: 40 * DAY },
    // A group run over Ole's land, aged a step: its land story shows aging, the group bonus and the steal bonus
    { id: "run-e1", player: "p-ole", spot: "F", c: at(-1300, -600), r: 260, owners: ["p-ole"], agoMs: 90 * DAY },
    {
      id: "run-g1",
      player: "p-tom",
      spot: "F",
      c: at(-1300, -600),
      r: 260,
      owners: ["p-lena", "p-mia", "p-tom"],
      agoMs: 34 * DAY,
    },
    { id: "run-t1", player: "p-tom", spot: "B", c: at(-900, 400), r: 500, owners: ["p-tom"], agoMs: 12 * DAY },
    { id: "run-o3", player: "p-ole", spot: "E", c: at(700, -300), r: 200, owners: ["p-ole"], agoMs: 6 * DAY },
    { id: "run-3", player: ME.id, spot: "D2", within: "D", c: at(1560, 860), r: 140, owners: [ME.id], agoMs: 4 * DAY },
    // Ida joined lately: one small loop
    { id: "run-i1", player: "p-ida", spot: "K", c: at(-250, 1350), r: 45, owners: ["p-ida"], agoMs: 3 * DAY },
    { id: "run-l1", player: "p-lena", spot: "E", c: at(700, -300), r: 380, owners: ["p-lena"], agoMs: 2 * DAY },
    {
      id: "run-1",
      player: ME.id,
      spot: "A",
      c: at(0, 0),
      r: 420,
      owners: [ME.id],
      agoMs: 3 * HOUR,
      imported: true,
      source: "garmin",
    },
    {
      id: "run-s1",
      player: "p-lena",
      spot: "G",
      c: at(350, 450),
      r: 220,
      owners: [ME.id, "p-lena"].sort(),
      agoMs: 2 * HOUR,
    },
  ] as Omit<MockRun, "seq">[]
)
  .sort((a, b) => b.agoMs - a.agoMs)
  .map((r, i) => ({ ...r, seq: i + 1 }));

/** The claim seq of run [id]: claims are numbered in the order of the runs. */
export const seqOf = (id: string) => RUNS.find((r) => r.id === id)!.seq;

/** The claim of run-1's loop closed by hand. */
export const CLOSING_SEQ = RUNS.length + 1;

/**
 * Ida and Tom run together over my small loop at D2 while the page is open (see vite-mock.ts): the map says "Ida and
 * Tom took 6.16 ha from you".
 */
const RAID: MockRun = {
  id: "run-raid",
  player: "p-tom",
  seq: CLOSING_SEQ + 10,
  spot: "D2",
  within: "D",
  c: at(1560, 860),
  r: 150,
  owners: ["p-ida", "p-tom"],
  agoMs: 0,
};

/** The newest claim of the log: deleted runs keep their seq, as on the server. */
function lastSeqOf(w: MockWorld): number {
  if (w.raidedAtMs !== undefined) return RAID.seq;
  return w.closed ? CLOSING_SEQ : RUNS.length;
}

/** What changed in the mock world: deleted runs, run-1's loop closed by hand, the join requests, the raid. */
export interface MockWorld {
  start: number;
  /** When Ida and Tom took my land at D2 ([RAID]); undefined until then. */
  raidedAtMs?: number;
  /** The imports saved since the start (run ids), and those of them closed by hand. */
  imports: Set<string>;
  closedImports: Set<string>;
  /** The group run's disputed links (claim seqs of the partners' runs). */
  voided: Set<number>;
  deleted: Set<string>;
  closed: boolean;
  disputed: boolean;
  requests: JoinRequestDto[];
}

export function mockWorld(start = Date.now()): MockWorld {
  return {
    start,
    imports: new Set(),
    closedImports: new Set(),
    voided: new Set(),
    deleted: new Set(),
    closed: false,
    disputed: false,
    requests: [
      {
        id: "jr-1",
        fromPlayerId: "p-mia",
        fromClaimSeq: seqOf("run-m1"),
        toPlayerId: ME.id,
        toClaimSeq: seqOf("run-1"),
        createdAtMs: start - HOUR,
        expiresAtMs: start + 23 * HOUR,
        status: "open",
      },
    ],
  };
}

const runById = (id: string) => [...RUNS, RAID].find((r) => r.id === id);
const timeOf = (w: MockWorld, r: MockRun) => (r === RAID ? (w.raidedAtMs ?? w.start) : w.start - r.agoMs);
const alive = (w: MockWorld) =>
  [...RUNS, ...(w.raidedAtMs !== undefined ? [RAID] : [])].filter((r) => !w.deleted.has(r.id));

/** The run holding each spot after claim [seq]. */
function holdersAt(w: MockWorld, seq: number): MockRun[] {
  const bySpot = new Map<string, MockRun>();
  for (const r of alive(w)) if (r.seq <= seq) bySpot.set(r.spot, r);
  return [...bySpot.values()];
}

const AGING_STEP_MS = 30 * DAY;
const AGING_PERCENTS = [100, 75, 50, 25];
const AGING_FLOOR = 10;

/** Land claimed at [fromMs] as of [atMs] (rule 30): its percent since when, and the next step. */
function agingOf(fromMs: number, atMs: number) {
  const step = Math.max(0, Math.min(AGING_PERCENTS.length, Math.floor((atMs - fromMs) / AGING_STEP_MS)));
  const next = step < AGING_PERCENTS.length ? step + 1 : null;
  return {
    agingPercent: AGING_PERCENTS[step] ?? AGING_FLOOR,
    agingSinceMs: fromMs + step * AGING_STEP_MS,
    nextAgingPercent: next == null ? undefined : (AGING_PERCENTS[next] ?? AGING_FLOOR),
    nextAgingAtMs: next == null ? undefined : fromMs + next * AGING_STEP_MS,
  };
}

/** Rule 31: +5 % with 2 co-owners up to +20 % with 5 or more. */
const groupBonusOf = (owners: number) => Math.min(20, 5 * Math.max(0, owners - 1));

/** The land [r] took from players outside its owners (rule 32), and who held it; none for fresh land. */
function stolenBy(w: MockWorld, r: MockRun): { m2: number; from: string[] } {
  const before = takenBy(w, r);
  const from = before ? before.owners.filter((o) => !r.owners.includes(o)) : [];
  return { m2: from.length ? area(before!.r) : 0, from };
}

/** The steal bonus [r] paid: 0.5 points per hectare taken. */
const stealOf = (w: MockWorld, r: MockRun) => (0.5 * stolenBy(w, r).m2) / 10_000;

function landOf(w: MockWorld, r: MockRun, held: MockRun[], atMs: number): LandDto {
  const inner = held.filter((x) => x.within === r.spot);
  const holes = inner.map((x) => blob(x.c, x.r).reverse());
  return {
    owners: r.owners,
    polygons: [[blob(r.c, r.r), ...holes]],
    areaM2: area(r.r) - inner.reduce((sum, x) => sum + area(x.r), 0),
    lastGainSeq: r.seq,
    agingPercent: agingOf(timeOf(w, r), atMs).agingPercent,
  };
}

function landsAt(w: MockWorld, seq: number, atMs: number): LandDto[] {
  const held = holdersAt(w, seq);
  return held.map((r) => landOf(w, r, held, atMs));
}

function badgesOf(lands: LandDto[]): BadgeDto[] {
  return lands.map((l) => {
    const ring = l.polygons[0]![0]!;
    const lon = ring.reduce((s, p) => s + p[0], 0) / ring.length;
    const lat = ring.reduce((s, p) => s + p[1], 0) / ring.length;
    return { owners: l.owners, lon, lat, areaM2: l.areaM2 };
  });
}

/** A run's track: around its land, run-1 ending short of its start (its loop can be closed by hand). */
function trackOf(r: MockRun): TrackPoint[] {
  const ring = blob(r.c, r.r + 10, 0.3, 60).slice(0, r.id === "run-1" ? 54 : 61);
  const t0 = Date.now() - r.agoMs;
  return ring.map(([lon, lat], i) => ({ lon, lat, tMs: t0 + i * 30_000 }));
}

export function runTrack(w: MockWorld, id: string): RunTrackDto | null {
  if (id === NO_LOOP_RUN && !w.deleted.has(id)) {
    const points = noLoopTrack(w.start);
    const closingLine = w.closedImports.has(id) ? [points.at(-1)!, points[0]!] : [];
    return {
      runId: id,
      playerId: ME.id,
      startedAtMs: points[0]!.tMs,
      endedAtMs: points.at(-1)!.tMs,
      points,
      closingLine,
    };
  }
  const r = runById(id);
  if (!r || w.deleted.has(id)) return null;
  const points = trackOf(r);
  const closingLine = r.id === "run-1" && w.closed ? [points[points.length - 1]!, points[0]!] : [];
  return {
    runId: id,
    playerId: r.player,
    startedAtMs: points[0]!.tMs,
    endedAtMs: points.at(-1)!.tMs,
    points,
    closingLine,
  };
}

function inside(p: LonLat, ring: LonLat[]): boolean {
  let hit = false;
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
    const [xi, yi] = ring[i]!;
    const [xj, yj] = ring[j]!;
    if (yi > p[1] !== yj > p[1] && p[0] < ((xj - xi) * (p[1] - yi)) / (yj - yi) + xi) hit = !hit;
  }
  return hit;
}

export function landStory(w: MockWorld, p: LonLat, seq = Infinity): LandStoryDto | null {
  const held = holdersAt(w, seq)
    .filter((r) => inside(p, blob(r.c, r.r)))
    .sort((a, b) => a.r - b.r)[0];
  if (!held) return null;
  const earlier = alive(w)
    .filter((r) => r.spot === held.spot && r.seq < held.seq)
    .sort((a, b) => b.seq - a.seq);
  let until = timeOf(w, held);
  const previous = earlier.map((r) => {
    const h = { owners: r.owners, fromMs: timeOf(w, r), untilMs: until };
    until = timeOf(w, r);
    return h;
  });
  return {
    owners: held.owners,
    sinceMs: timeOf(w, held),
    claimer: held.player,
    runId: held.id,
    claimSeq: held.seq,
    claimM2: area(held.r),
    closedByHand: false,
    previous,
    outline: [[blob(held.c, held.r)]],
    // In history as of the minute the frame's claim shows from
    ...agingOf(
      timeOf(w, held),
      Number.isFinite(seq) ? timeOf(w, alive(w).find((r) => r.seq === seq) ?? held) : Date.now(),
    ),
    groupBonusPercent: groupBonusOf(held.owners.length) || undefined,
    runners: held.owners.length > 1 ? held.owners.length : undefined,
    stealPoints: stealOf(w, held) || undefined,
    stealFrom: stolenBy(w, held).from,
  };
}

/** The run that took the land of [r] at its spot, if any. */
const takerOf = (w: MockWorld, r: MockRun) =>
  alive(w)
    .filter((x) => x.spot === r.spot && x.seq > r.seq)
    .sort((a, b) => a.seq - b.seq)[0];
const takenBy = (w: MockWorld, r: MockRun) =>
  alive(w)
    .filter((x) => x.spot === r.spot && x.seq < r.seq)
    .sort((a, b) => b.seq - a.seq)[0];

export function playerView(w: MockWorld, id: string, selected: number | null, now: number): PlayerViewDto | null {
  const player = PLAYERS.find((p) => p.id === id);
  if (!player) return null;
  const lands = landsAt(w, Infinity, now).filter((l) => l.owners.includes(id));
  const entries: PlayerEntryDto[] = [];
  for (const r of alive(w)) {
    if (r.owners.includes(id) && (r.player === id || r.owners.length > 1)) {
      const before = takenBy(w, r);
      entries.push({
        kind: "run",
        seq: r.seq,
        atMs: timeOf(w, r),
        runId: r.id,
        m2: area(r.r),
        takenFrom: before ? before.owners.filter((o) => !r.owners.includes(o)) : [],
        sharedWith: r.owners.filter((o) => o !== id),
      });
      if (r.id === "run-1" && w.closed && id === ME.id) {
        entries.push({
          kind: "run",
          seq: CLOSING_SEQ,
          atMs: now - 10 * 60_000,
          runId: r.id,
          m2: 12_000,
          closedByHand: true,
        });
      }
    }
    const taker = takerOf(w, r);
    if (r.owners.includes(id) && taker && !taker.owners.includes(id)) {
      entries.push({
        kind: "loss",
        seq: taker.seq,
        atMs: timeOf(w, taker),
        runId: taker.id,
        m2: area(r.r),
        takers: taker.owners,
        claimSeqs: [taker.seq],
      });
    }
  }
  entries.sort((a, b) => b.atMs - a.atMs);
  const row = standings(currentSeasonKey(now), now, w).rows.find((x) => x.playerId === id);
  const sel = entries.find((e) => e.seq === selected);
  const selRun = sel ? runById(sel.runId) : undefined;
  const loser = sel?.kind === "loss" ? alive(w).find((r) => takerOf(w, r)?.id === sel.runId) : undefined;
  const framed = selRun ? [selRun] : alive(w).filter((r) => lands.some((l) => l.lastGainSeq === r.seq));
  const pts = framed.flatMap((r) => blob(r.c, r.r));
  const box = pts.length
    ? [
        Math.min(...pts.map((p) => p[0])),
        Math.min(...pts.map((p) => p[1])),
        Math.max(...pts.map((p) => p[0])),
        Math.max(...pts.map((p) => p[1])),
      ]
    : undefined;
  return {
    playerId: id,
    name: player.name,
    colorIndex: player.colorIndex,
    rank: row?.rank,
    points: row?.points ?? 0,
    shownTenths: row?.shownTenths ?? 0,
    heldM2: lands.reduce((s, l) => s + l.areaM2, 0),
    land: [...new Set(lands.map((l) => l.owners.join("+")))].map((k) => k.split("+")),
    entries,
    selectedSeq: sel?.seq,
    focus: sel?.kind === "run" && selRun ? [[blob(selRun.c, selRun.r)]] : [],
    selection: loser ? [[blob(loser.c, loser.r)]] : [],
    frame: box as [number, number, number, number] | undefined,
    track: selRun
      ? { runId: selRun.id, playerId: selRun.player, closed: selRun.id === "run-1" && w.closed }
      : undefined,
  };
}

/** `GET /view/taken`: the land others took from me after claim [since], per taker, as the server counts it. */
export function taken(w: MockWorld, since: number): TakenDto {
  const takers = new Map<string, number>();
  const polygons: PolygonCoords[] = [];
  for (const r of alive(w)) {
    const taker = takerOf(w, r);
    if (!r.owners.includes(ME.id) || !taker || taker.owners.includes(ME.id) || taker.seq <= since) continue;
    const key = [...taker.owners].sort().join("+");
    takers.set(key, (takers.get(key) ?? 0) + area(r.r));
    polygons.push([blob(r.c, r.r)]);
  }
  const pts = polygons.flatMap((p) => p[0]!);
  return {
    lastSeq: lastSeqOf(w),
    takers: [...takers].sort((a, b) => b[1] - a[1]).map(([key, m2]) => ({ owners: key.split("+"), m2 })),
    polygons,
    bounds: pts.length
      ? [
          Math.min(...pts.map((p) => p[0])),
          Math.min(...pts.map((p) => p[1])),
          Math.max(...pts.map((p) => p[0])),
          Math.max(...pts.map((p) => p[1])),
        ]
      : null,
  };
}

/**
 * `GET /view/news`: since the claim [since] of a last look (null: no look to compare with) a rank won, points and what
 * others claimed; my two smallest lands age in one and two days.
 */
export function news(w: MockWorld, since: number | null, atMs: number): NewsDto {
  const box = (polygons: PolygonCoords[]) => {
    const pts = polygons.flatMap((p) => p[0]!);
    const [lons, lats] = [pts.map((p) => p[0]), pts.map((p) => p[1])];
    return pts.length ? [Math.min(...lons), Math.min(...lats), Math.max(...lons), Math.max(...lats)] : null;
  };
  const mine = alive(w)
    .filter((r) => r.player === ME.id && !takerOf(w, r))
    .sort((a, b) => a.r - b.r)
    .slice(0, 2);
  const agingSoon = mine.map((r, i) => {
    const polygons = [[blob(r.c, r.r)]];
    const next = atMs - (atMs % 86_400_000) + (i + 1) * 86_400_000;
    const percent = i ? 75 : 50;
    const fromMs = next - (i ? 30 : 60) * 86_400_000;
    return { m2: area(r.r), percent, atMs: next, polygons, bounds: box(polygons), fromMs };
  });
  const others = since === null ? [] : alive(w).filter((r) => r.seq > since && !r.owners.includes(ME.id));
  const lands = others.map((r) => ({ playerId: r.player, polygons: [[blob(r.c, r.r)]] }));
  return {
    lastSeq: lastSeqOf(w),
    aging: agingSoon[0],
    agingSoon,
    visit:
      since === null
        ? undefined
        : {
            pointsTenths: 380,
            rankFrom: 5,
            rankTo: 4,
            claimed: others.length
              ? {
                  top: others[others.length - 1]!.owners,
                  others: 2,
                  m2: others.reduce((sum, r) => sum + area(r.r), 0),
                  lands,
                  bounds: box(lands.flatMap((l) => l.polygons)),
                }
              : undefined,
          },
  };
}

/** `GET /view/fresh`: the land of the claims after [since] as it is held now, oldest first, as the server sends it. */
export function fresh(w: MockWorld, since: number, atMs: number): FreshDto {
  const lastSeq = lastSeqOf(w);
  const lands = landsAt(w, Infinity, atMs)
    .filter((l) => l.lastGainSeq > since)
    .sort((a, b) => a.lastGainSeq - b.lastGainSeq)
    .map((l) => {
      const pts = l.polygons.flatMap((p) => p[0]!);
      return {
        seq: l.lastGainSeq,
        owners: l.owners,
        polygons: l.polygons,
        agingPercent: l.agingPercent ?? 100,
        bounds: [
          Math.min(...pts.map((p) => p[0])),
          Math.min(...pts.map((p) => p[1])),
          Math.max(...pts.map((p) => p[0])),
          Math.max(...pts.map((p) => p[1])),
        ],
      };
    });
  return { lastSeq, lands };
}

/** The line back of the import without a loop, and the land it adds. */
const NO_LOOP_LINE_M = 91;
const NO_LOOP_ADDED_M2 = 6_200;

/**
 * The detail of a run just imported (uploadResult): it took land from Tom and Lena and paid a steal bonus; or it
 * closed no loop (until closed by hand); or it is a group's first run with a dispute per partner.
 */
function importedDetail(w: MockWorld, id: string, now: number): RunDetailDto {
  const u = uploadResult(id);
  const taken = Object.entries(u.takenFrom ?? {}).map(([playerId, m2]) => ({ playerId, m2 }));
  if (id === NO_LOOP_RUN) return noLoopDetail(w, now);
  if (id === GROUP_RUN) {
    const partners = Object.entries(GROUP_PARTNERS).filter(([, seq]) => !w.voided.has(seq));
    return {
      ...importedDetail(w, "run-gpx-1", now),
      runId: id,
      claimM2: u.claimM2,
      gainedM2: u.gainedM2,
      takenFrom: [],
      stealPoints: undefined,
      heldNowM2: u.claimM2,
      sharedWith: partners.map(([p]) => p),
      sharedM2: partners.length ? u.sharedM2 : 0,
      disputedKeeper: w.voided.size ? ME.id : undefined,
      disputes: Object.entries(GROUP_PARTNERS).map(([p, seq]) => ({
        seq,
        partners: [p],
        keeper: ME.id,
        disputable: !w.voided.has(seq),
        untilMs: now + 20 * HOUR,
      })),
    };
  }
  return {
    runId: id,
    runner: ME.id,
    mine: true,
    startedAtMs: now - HOUR,
    endedAtMs: now - HOUR + 80 * 20_000,
    uploadedAtMs: now - 60_000,
    acceptedAtMs: now - 60_000,
    imported: true,
    source: id.startsWith("run-polar-") ? "polar" : id.startsWith("run-garmin-") ? "garmin" : undefined,
    distanceM: 2_140,
    movingMs: 80 * 20_000,
    paceMsPerKm: 342_000,
    loops: 1,
    claimSeq: CLOSING_SEQ + 1,
    claimM2: u.claimM2,
    gainedM2: u.gainedM2,
    takenFrom: taken,
    land: [[blob(at(-200, 900), 300)]],
    heldNowM2: u.claimM2,
    deleteUntilMs: now + 7 * DAY,
    stealPoints: (0.5 * taken.reduce((sum, t) => sum + t.m2, 0)) / 10_000,
  };
}

/** The import that closed no loop: "Close the loop" offered until closed, then the land the line back added. */
function noLoopDetail(w: MockWorld, now: number): RunDetailDto {
  const points = noLoopTrack(w.start);
  const line: LonLat[] = [
    [points.at(-1)!.lon, points.at(-1)!.lat],
    [points[0]!.lon, points[0]!.lat],
  ];
  const closed = w.closedImports.has(NO_LOOP_RUN);
  return {
    runId: NO_LOOP_RUN,
    runner: ME.id,
    mine: true,
    startedAtMs: points[0]!.tMs,
    endedAtMs: points.at(-1)!.tMs,
    uploadedAtMs: now - 60_000,
    acceptedAtMs: closed ? now - 30_000 : undefined,
    imported: true,
    distanceM: 1_900,
    movingMs: points.at(-1)!.tMs - points[0]!.tMs,
    paceMsPerKm: 342_000,
    loops: closed ? 1 : 0,
    claimSeq: closed ? CLOSING_SEQ + 2 : undefined,
    claimM2: closed ? NO_LOOP_ADDED_M2 : 0,
    gainedM2: closed ? NO_LOOP_ADDED_M2 : 0,
    closed: closed
      ? { seq: CLOSING_SEQ + 2, addedM2: NO_LOOP_ADDED_M2, lineM: NO_LOOP_LINE_M, line, loops: 1 }
      : undefined,
    land: closed ? [[[...line, ...points.map((p): LonLat => [p.lon, p.lat])]]] : [],
    heldNowM2: closed ? NO_LOOP_ADDED_M2 : 0,
    deleteUntilMs: now + 7 * DAY,
    close: closed
      ? undefined
      : {
          possible: true,
          lineM: NO_LOOP_LINE_M,
          addedM2: NO_LOOP_ADDED_M2,
          line,
          toRunStart: true,
          untilMs: now + 7 * DAY,
        },
  };
}

/** The import without a loop: most of a circle, its end short of its start. */
function noLoopTrack(now: number): TrackPoint[] {
  return blob(at(-200, 900), 300, 0, 80)
    .slice(0, 68)
    .map(([lon, lat], i) => ({ lon, lat, tMs: now - HOUR + i * 20_000 }));
}

/** The imports since the start that claimed no land, newest first (none but the one without a loop). */
export function myUnclaimedRuns(w: MockWorld, now: number): MyUnclaimedRunDto[] {
  if (!w.imports.has(NO_LOOP_RUN) || w.closedImports.has(NO_LOOP_RUN) || w.deleted.has(NO_LOOP_RUN)) return [];
  const points = noLoopTrack(w.start);
  return [
    {
      runId: NO_LOOP_RUN,
      startedAtMs: points[0]!.tMs,
      endedAtMs: points.at(-1)!.tMs,
      uploadedAtMs: now - 60_000,
      imported: true,
    },
  ];
}

export function runDetail(w: MockWorld, id: string, now: number): RunDetailDto | null {
  if (id.startsWith("run-gpx-") || id.startsWith("run-garmin-") || id.startsWith("run-polar-")) {
    return w.deleted.has(id) ? null : importedDetail(w, id, now);
  }
  const r = runById(id);
  if (!r || w.deleted.has(id)) return null;
  const mine = r.player === ME.id;
  const track = trackOf(r);
  const before = takenBy(w, r);
  const sharedWith = r.owners.filter((o) => o !== r.player);
  const meShared = id === "run-1" && !w.disputed;
  const t = timeOf(w, r);
  const recent = now - t < 7 * DAY;
  const line: LonLat[] = [
    [track.at(-1)!.lon, track.at(-1)!.lat],
    [track[0]!.lon, track[0]!.lat],
  ];
  return {
    runId: id,
    runner: r.player,
    mine,
    startedAtMs: track[0]!.tMs,
    endedAtMs: track.at(-1)!.tMs,
    uploadedAtMs: t,
    acceptedAtMs: t,
    imported: r.imported,
    source: r.source,
    distanceM: 2 * Math.PI * r.r * 1.1,
    movingMs: track.at(-1)!.tMs - track[0]!.tMs - (r.id === "run-1" ? 120_000 : 0),
    pausedMs: r.id === "run-1" ? 120_000 : 0,
    paceMsPerKm: 342_000,
    loops: 1,
    claimSeq: r.seq,
    claimM2: area(r.r) + (id === "run-1" && w.closed ? 12_000 : 0),
    gainedM2: area(r.r) - (before ? area(before.r) * 0.3 : 0),
    takenFrom: before
      ? before.owners.filter((o) => !r.owners.includes(o)).map((o) => ({ playerId: o, m2: area(before.r) }))
      : [],
    sharedWith: meShared ? ["p-lena"] : sharedWith,
    sharedM2: meShared ? area(220) : sharedWith.length ? area(r.r) : 0,
    disputedKeeper: id === "run-1" && w.disputed ? "p-lena" : undefined,
    closed: id === "run-1" && w.closed ? { seq: CLOSING_SEQ, addedM2: 12_000, lineM: 160, line, loops: 1 } : undefined,
    land: [[blob(r.c, r.r)]],
    heldNowM2: takerOf(w, r) ? 0 : area(r.r) * 0.9,
    deleteUntilMs: mine && recent ? t + 7 * DAY : undefined,
    close:
      mine && !(id === "run-1" && w.closed)
        ? id === "run-1"
          ? { possible: true, lineM: 160, addedM2: 12_000, line, toRunStart: true, untilMs: t + 7 * DAY }
          : { possible: false, refusal: recent ? "nothing_to_close" : "close_closed" }
        : undefined,
    disputes: meShared
      ? [{ seq: seqOf("run-s1"), partners: ["p-lena"], keeper: "p-lena", disputable: true, untilMs: now + 20 * HOUR }]
      : [],
    askJoin:
      mine && recent && !meShared
        ? {
            claimSeq: r.seq,
            candidates: [
              { seq: seqOf("run-l1"), playerId: "p-lena", atMs: now - 2 * DAY, overlapM2: 8_400 },
              { seq: seqOf("run-m1"), playerId: "p-mia", atMs: now - 40 * DAY, overlapM2: 2_100 },
            ],
          }
        : mine && id === "run-1"
          ? {
              claimSeq: seqOf("run-1"),
              candidates: [{ seq: seqOf("run-m1"), playerId: "p-mia", atMs: now - DAY, overlapM2: 5_300 }],
            }
          : undefined,
    joinRequests: w.requests.filter(
      (q) => q.fromPlayerId === ME.id && q.fromClaimSeq === r.seq && q.status !== "accepted",
    ),
    stealPoints: stealOf(w, r) || undefined,
  };
}

export function myRuns(w: MockWorld): MyRunDto[] {
  return alive(w)
    .filter((r) => r.owners.includes(ME.id) && r.player === ME.id)
    .map((r): MyRunDto => ({
      runId: r.id,
      seq: r.seq,
      startedAtMs: timeOf(w, r),
      endedAtMs: timeOf(w, r) + 40 * 60_000,
      acceptedAtMs: timeOf(w, r),
      imported: r.imported ?? false,
      source: r.source,
      claimM2: area(r.r),
      gainedM2: area(r.r),
      takenFrom: {},
      sharedWith: r.id === "run-1" && !w.disputed ? ["p-lena"] : [],
      sharedM2: 0,
      closedM2: r.id === "run-1" && w.closed ? 12_000 : 0,
      stealPoints: stealOf(w, r) || undefined,
    }))
    .concat(
      w.closedImports.has(NO_LOOP_RUN) && !w.deleted.has(NO_LOOP_RUN)
        ? [
            {
              runId: NO_LOOP_RUN,
              seq: CLOSING_SEQ + 2,
              startedAtMs: noLoopTrack(w.start)[0]!.tMs,
              endedAtMs: noLoopTrack(w.start).at(-1)!.tMs,
              acceptedAtMs: Date.now(),
              imported: true,
              claimM2: 0,
              gainedM2: 0,
              takenFrom: {},
              sharedWith: [],
              sharedM2: 0,
              closedM2: NO_LOOP_ADDED_M2,
            },
          ]
        : [],
    )
    .sort((a, b) => b.startedAtMs - a.startedAtMs);
}

export function history(w: MockWorld, now: number): HistoryDto {
  const runs = alive(w).sort((a, b) => a.seq - b.seq);
  const startMs = seasonStartMs(seasonOf(timeOf(w, runs[0]!)));
  const seasons = [];
  for (
    let s = seasonOf(startMs);
    seasonStartMs(s) <= now;
    s = s.month === 12 ? { year: s.year + 1, month: 1 } : { ...s, month: s.month + 1 }
  ) {
    seasons.push({ season: `${s.year}-${String(s.month).padStart(2, "0")}`, startMs: seasonStartMs(s) });
  }
  const marks = runs.map((r) => ({
    seq: r.seq,
    ms: Math.floor(timeOf(w, r) / 60_000) * 60_000,
    playerId: r.player,
    takesFromMe: (takenBy(w, r)?.owners.includes(ME.id) ?? false) && !r.owners.includes(ME.id),
  }));
  const recent = runs
    .map((r, i) => {
      const before = takenBy(w, r);
      return {
        seq: r.seq,
        ms: marks[i]!.ms,
        runners: [r.player, ...r.owners.filter((o) => o !== r.player)],
        claimM2: area(r.r),
        takenFrom: before ? before.owners.filter((o) => !r.owners.includes(o)) : [],
        takesFromMe: marks[i]!.takesFromMe,
      };
    })
    .reverse();
  return { startMs, lastMs: marks.at(-1)!.ms, seasons, marks, runs: recent };
}

export function historyFrame(w: MockWorld, seq: number, atMs: number): HistoryFrameDto | null {
  if (seq !== 0 && !alive(w).some((r) => r.seq === seq)) return null;
  const lands = landsAt(w, seq, atMs);
  const holders = new Set(lands.flatMap((l) => l.owners));
  // The standings as of that minute
  const all = standings(currentSeasonKey(atMs), atMs, w).rows;
  const rows = all
    .filter((r) => holders.has(r.playerId) || r.playerId === ME.id)
    .map(({ breakdown: _, ...r }) => ({
      ...r,
      areaM2: lands.filter((l) => l.owners.includes(r.playerId)).reduce((s, l) => s + l.areaM2, 0),
    }))
    .map((r, i) => ({ ...r, rank: i + 1 }));
  return { seq, atMs, lands, badges: badgesOf(lands), holders: holdersOf(w.start, atMs), standings: rows };
}

/** This month's graph: everyone's points growing, their land in steps. */
export function standingsGraph(now: number, w: MockWorld = mockWorld(now)): StandingsGraphDto {
  const season = seasonOf(now);
  const start = seasonStartMs(season);
  const key = currentSeasonKey(now);
  const rows = standings(key, now, w).rows;
  const timesMs: number[] = [];
  for (let t = start; t < now; t += 6 * HOUR) timesMs.push(t);
  timesMs.push(Math.floor(now / 60_000) * 60_000);
  const dayStartsMs: number[] = [];
  for (let t = start; t < now; t += DAY) dayStartsMs.push(t);
  // Everyone's points so far at each time, summed slice by slice
  const sums = new Map(rows.map((r) => [r.playerId, [] as number[]]));
  const total = new Map(rows.map((r) => [r.playerId, 0]));
  let from = start;
  for (const t of timesMs) {
    if (t > from) {
      for (const [id, p] of partsIn(w, from, t)) total.set(id, (total.get(id) ?? 0) + totalOf(p));
      from = t;
    }
    for (const r of rows) sums.get(r.playerId)!.push(total.get(r.playerId)!);
  }
  const points: SeasonGraphDto = {
    timesMs,
    lines: rows.map((r) => ({ playerId: r.playerId, values: sums.get(r.playerId)! })),
    dayStartsMs,
    yTicks: ticks(Math.max(...rows.map((r) => r.points))),
  };
  // Land in hectares at each time, each landmark held counted as 20 ha
  const holdings = holdingsOf(w);
  const haAt = (id: string, t: number) =>
    (holdings
      .filter((h) => h.r.owners.includes(id) && h.fromMs <= t && t < h.untilMs)
      .reduce((sum, h) => sum + heldM2At(w, h.r, t), 0) +
      LANDMARK_HOLDS.filter((l) => l.owners.includes(id) && w.start - l.agoMs <= t).length * LANDMARK_HA * 10_000) /
    10_000;
  const lines = rows.map((r) => ({ playerId: r.playerId, values: timesMs.map((t) => haAt(r.playerId, t)) }));
  const land: SeasonGraphDto = {
    timesMs,
    lines,
    dayStartsMs,
    yTicks: ticks(Math.max(...lines.flatMap((l) => l.values))),
  };
  return { season: key, points, land };
}

function ticks(max: number): number[] {
  const raw = Math.max(1, max) / 4;
  const mag = 10 ** Math.floor(Math.log10(raw));
  const step = [1, 2, 5, 10].map((k) => k * mag).find((s) => s >= raw)!;
  const out = [0];
  while (out[out.length - 1]! < max) out.push(out[out.length - 1]! + step);
  return out;
}

export function claimOf(w: MockWorld, seq: number) {
  const r = alive(w).find((x) => x.seq === seq);
  if (!r) return [];
  return [{ seq, playerId: r.player, runId: r.id, acceptedAtMs: timeOf(w, r), coordinates: [[blob(r.c, r.r)]] }];
}
