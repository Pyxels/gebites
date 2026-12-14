// A small made-up world for `npm run dev -- --mode mock`: the screens can be looked at without a server. Never part of
// the build.
import { seasonOf, seasonStartMs } from "../format";
import type {
  BadgeDto,
  HistoryDto,
  HistoryFrameDto,
  JoinRequestDto,
  LandStoryDto,
  MyRunDto,
  PlayerEntryDto,
  PlayerViewDto,
  RunDetailDto,
  RunTrackDto,
  SeasonGraphDto,
  StandingsGraphDto,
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

/** The map as the server would draw it now: the land of the newest run at each spot, my runs' tracks. */
export function mapView(now: number, landmarks: LandmarkDto[], world: MockWorld = mockWorld()): MapViewDto {
  const lands = landsAt(world, Infinity);
  return {
    lastSeq: world.version + 10,
    lands,
    badges: badgesOf(lands),
    holders: [
      { landmarkId: "lm-tower", owners: [ME.id], sinceMs: now - 2 * DAY },
      { landmarkId: "lm-bridge", owners: [ME.id, "p-lena"].sort(), sinceMs: now - 5 * HOUR },
    ],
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
    lm("lm-pool", "Freibad", "pool", at(1600, -900), "p-ole", { proposedAtMs: now - 6.5 * DAY }),
    lm("lm-hill", "Rodelberg", "hill", at(2200, 2000), "p-tom", {
      votes: [{ playerId: ME.id, yes: true, atMs: now - DAY }],
    }),
    lm("lm-mine", "Bootshaus", "harbour", at(-1500, 2500), ME.id, { proposedAtMs: now - DAY }),
    lm("lm-old", "Kiosk", "market", at(2500, -2500), ME.id, { state: "expired", proposedAtMs: now - 20 * DAY }),
  ];
}

export function standings(season: string, now: number): StandingsDto {
  const current = season === currentSeasonKey(now);
  const factor = current ? 1 : 3;
  const rows = [
    { playerId: "p-tom", name: "Tom", colorIndex: 2, points: 612 * factor, areaM2: area(500), bonusM2: 200_000 },
    { playerId: "p-lena", name: "Lena", colorIndex: 1, points: 498 * factor, areaM2: area(380) + area(220) },
    { playerId: "p-mia", name: "Mia", colorIndex: 3, points: 251 * factor, areaM2: area(300) },
    { playerId: ME.id, name: ME.name, colorIndex: 0, points: 7 * factor, areaM2: area(420) + area(200) },
    { playerId: "p-ole", name: "Ole", colorIndex: 4, points: 0, areaM2: area(260) },
  ].map((r, i) => ({ ...r, rank: i + 1 }));
  const [y, m] = season.split("-").map(Number) as [number, number];
  // Two past months with claims, then nothing
  const monthsBack = (Number(currentSeasonKey(now).slice(0, 4)) - y) * 12 + Number(currentSeasonKey(now).slice(5)) - m;
  if (monthsBack > 2)
    return { season, final: true, ended: true, rows: rows.map((r) => ({ ...r, points: 0, areaM2: 0 })) };
  return { season, final: monthsBack > 1, ended: monthsBack > 0, rows };
}

export function currentSeasonKey(now: number): string {
  const d = new Date(now);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}`;
}

/**
 * The preview of a made-up GPX file; words in the file pick the case: "ride", "overlap", "already" (on the server
 * already), "deleted" (deleted before, until imported [again]), "notrack".
 */
export function gpxPreview(now: number, body: string, again = false): GpxPreviewDto {
  if (!body.includes("<gpx")) return { refusal: "unreadable" };
  if (body.includes("notrack")) return { refusal: "no_track" };
  if (body.includes("deleted") && !again) return { deletedBefore: true };
  const points = blob(at(-200, 900), 300, 0.2, 80).map(([lon, lat], i) => ({ lon, lat, tMs: now - HOUR + i * 20_000 }));
  return {
    run: {
      id: again ? "run-gpx-2" : "run-gpx-1",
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
  };
}

export function uploadResult(): UploadResult {
  return {
    runId: "run-gpx-1",
    loops: 1,
    claimM2: 31_000,
    gainedM2: 24_200,
    takenFrom: { "p-tom": 9_800, "p-lena": 1_200 },
    acceptedAtMs: Date.now(),
  };
}

/**
 * What a Garmin check on the server found in the last two days: an imported run (run-1, 3 hours ago), a ride and a
 * walk my run-1 covers (Import anyway), a run I deleted (Import again), one without GPS and a skip grown too old.
 */
export function garminActivities(now: number): GarminActivityDto[] {
  const until = (endMs: number) => (now - endMs < DAY ? endMs + DAY : undefined);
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
    a(1000, 30 * HOUR, 90, "hiking", "stale", { distanceM: 11_300 }),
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
}

const RUNS: MockRun[] = [
  { id: "run-o1", player: "p-tom", seq: 1, spot: "A", c: at(0, 0), r: 300, owners: ["p-tom"], agoMs: 75 * DAY },
  { id: "run-o2", player: ME.id, seq: 2, spot: "B", c: at(-900, 400), r: 300, owners: [ME.id], agoMs: 62 * DAY },
  { id: "run-m1", player: "p-mia", seq: 3, spot: "C", c: at(-300, -1100), r: 300, owners: ["p-mia"], agoMs: 40 * DAY },
  { id: "run-2", player: ME.id, seq: 4, spot: "D", c: at(1500, 900), r: 200, owners: [ME.id], agoMs: 20 * DAY },
  { id: "run-t1", player: "p-tom", seq: 5, spot: "B", c: at(-900, 400), r: 500, owners: ["p-tom"], agoMs: 12 * DAY },
  { id: "run-o3", player: "p-ole", seq: 6, spot: "E", c: at(700, -300), r: 200, owners: ["p-ole"], agoMs: 6 * DAY },
  { id: "run-l1", player: "p-lena", seq: 7, spot: "E", c: at(700, -300), r: 380, owners: ["p-lena"], agoMs: 2 * DAY },
  {
    id: "run-g1",
    player: "p-tom",
    seq: 8,
    spot: "F",
    c: at(-1300, -600),
    r: 260,
    owners: ["p-lena", "p-mia", "p-ole", "p-tom"],
    agoMs: DAY,
  },
  {
    id: "run-1",
    player: ME.id,
    seq: 9,
    spot: "A",
    c: at(0, 0),
    r: 420,
    owners: [ME.id],
    agoMs: 3 * HOUR,
    imported: true,
  },
  {
    id: "run-s1",
    player: "p-lena",
    seq: 10,
    spot: "G",
    c: at(350, 450),
    r: 220,
    owners: [ME.id, "p-lena"].sort(),
    agoMs: 2 * HOUR,
  },
];

/** What changed in the mock world: deleted runs, run-1's loop closed by hand, the join requests. */
export interface MockWorld {
  start: number;
  deleted: Set<string>;
  closed: boolean;
  disputed: boolean;
  requests: JoinRequestDto[];
  version: number;
}

export function mockWorld(start = Date.now()): MockWorld {
  return {
    start,
    deleted: new Set(),
    closed: false,
    disputed: false,
    version: 0,
    requests: [
      {
        id: "jr-1",
        fromPlayerId: "p-mia",
        fromClaimSeq: 3,
        toPlayerId: ME.id,
        toClaimSeq: 9,
        createdAtMs: start - HOUR,
        expiresAtMs: start + 23 * HOUR,
        status: "open",
      },
    ],
  };
}

const runById = (id: string) => RUNS.find((r) => r.id === id);
const timeOf = (w: MockWorld, r: MockRun) => w.start - r.agoMs;
const alive = (w: MockWorld) => RUNS.filter((r) => !w.deleted.has(r.id));

/** The run holding each spot after claim [seq]. */
function holdersAt(w: MockWorld, seq: number): MockRun[] {
  const bySpot = new Map<string, MockRun>();
  for (const r of alive(w)) if (r.seq <= seq) bySpot.set(r.spot, r);
  return [...bySpot.values()];
}

function landOf(r: MockRun): LandDto {
  return { owners: r.owners, polygons: [[blob(r.c, r.r)]], areaM2: area(r.r), lastGainSeq: r.seq };
}

function landsAt(w: MockWorld, seq: number): LandDto[] {
  return holdersAt(w, seq).map(landOf);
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
  const lands = landsAt(w, Infinity).filter((l) => l.owners.includes(id));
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
        entries.push({ kind: "run", seq: 11, atMs: now - 10 * 60_000, runId: r.id, m2: 12_000, closedByHand: true });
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
  const row = standings(currentSeasonKey(now), now).rows.find((x) => x.playerId === id);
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
    shownTenths: row ? (row.points < 10 ? row.points * 10 + 3 : row.points * 10) : 0,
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

export function runDetail(w: MockWorld, id: string, now: number): RunDetailDto | null {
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
    closed: id === "run-1" && w.closed ? { seq: 11, addedM2: 12_000, lineM: 160, line, loops: 1 } : undefined,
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
      ? [{ seq: 10, partners: ["p-lena"], keeper: "p-lena", disputable: true, untilMs: now + 20 * HOUR }]
      : [],
    askJoin:
      mine && recent && !meShared
        ? {
            claimSeq: r.seq,
            candidates: [
              { seq: 7, playerId: "p-lena", atMs: now - 2 * DAY, overlapM2: 8_400 },
              { seq: 3, playerId: "p-mia", atMs: now - 40 * DAY, overlapM2: 2_100 },
            ],
          }
        : mine && id === "run-1"
          ? { claimSeq: 9, candidates: [{ seq: 3, playerId: "p-mia", atMs: now - DAY, overlapM2: 5_300 }] }
          : undefined,
    joinRequests: w.requests.filter(
      (q) => q.fromPlayerId === ME.id && q.fromClaimSeq === r.seq && q.status !== "accepted",
    ),
  };
}

export function myRuns(w: MockWorld): MyRunDto[] {
  return alive(w)
    .filter((r) => r.owners.includes(ME.id) && r.player === ME.id)
    .map((r) => ({
      runId: r.id,
      seq: r.seq,
      startedAtMs: timeOf(w, r),
      endedAtMs: timeOf(w, r) + 40 * 60_000,
      acceptedAtMs: timeOf(w, r),
      imported: r.imported ?? false,
      claimM2: area(r.r),
      gainedM2: area(r.r),
      takenFrom: {},
      sharedWith: r.id === "run-1" && !w.disputed ? ["p-lena"] : [],
      sharedM2: 0,
      closedM2: r.id === "run-1" && w.closed ? 12_000 : 0,
    }))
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
  return { startMs, lastMs: marks.at(-1)!.ms, seasons, marks };
}

export function historyFrame(w: MockWorld, seq: number, atMs: number): HistoryFrameDto | null {
  if (seq !== 0 && !alive(w).some((r) => r.seq === seq)) return null;
  const lands = landsAt(w, seq);
  const holders = new Set(lands.flatMap((l) => l.owners));
  const all = standings(currentSeasonKey(atMs), atMs).rows;
  // Points grow over the month
  const season = seasonOf(atMs);
  const f = Math.min(1, (atMs - seasonStartMs(season)) / (30 * DAY));
  const rows = all
    .filter((r) => holders.has(r.playerId) || r.playerId === ME.id)
    .map((r) => ({
      ...r,
      points: Math.floor(r.points * f),
      areaM2: lands.filter((l) => l.owners.includes(r.playerId)).reduce((s, l) => s + l.areaM2, 0),
    }))
    .sort((a, b) => b.points - a.points)
    .map((r, i) => ({ ...r, rank: i + 1 }));
  return { seq, atMs, lands, badges: badgesOf(lands), holders: [], standings: rows };
}

/** This month's graph: everyone's points growing, their land in steps. */
export function standingsGraph(now: number): StandingsGraphDto {
  const season = seasonOf(now);
  const start = seasonStartMs(season);
  const key = currentSeasonKey(now);
  const rows = standings(key, now).rows;
  const timesMs: number[] = [];
  for (let t = start; t < now; t += 6 * HOUR) timesMs.push(t);
  timesMs.push(Math.floor(now / 60_000) * 60_000);
  const dayStartsMs: number[] = [];
  for (let t = start; t < now; t += DAY) dayStartsMs.push(t);
  const span = Math.max(1, now - start);
  const points: SeasonGraphDto = {
    timesMs,
    lines: rows.map((r, i) => ({
      playerId: r.playerId,
      values: timesMs.map((t) => r.points * ((t - start) / span) ** (1 + i * 0.25)),
    })),
    dayStartsMs,
    yTicks: ticks(Math.max(...rows.map((r) => r.points))),
  };
  const ha = (r: (typeof rows)[number]) => (r.areaM2 + (r.bonusM2 ?? 0)) / 10_000;
  const land: SeasonGraphDto = {
    timesMs,
    lines: rows.map((r, i) => ({
      playerId: r.playerId,
      values: timesMs.map((t) => (t - start < span * (0.2 + i * 0.12) ? ha(r) * 0.6 : ha(r))),
    })),
    dayStartsMs,
    yTicks: ticks(Math.max(...rows.map(ha))),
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
