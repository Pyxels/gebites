// A small made-up world for `npm run dev -- --mode mock`: the screens can be looked at without a server. Never part of
// the build.
import type {
  DeviceDto,
  LandDto,
  LandmarkDto,
  LonLat,
  MapViewDto,
  PlayerDto,
  StandingsDto,
  UploadResult,
  GpxPreviewDto,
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

function land(owners: string[], c: LonLat, r: number, seq: number): LandDto {
  return { owners, polygons: [[blob(c, r)]], areaM2: area(r), lastGainSeq: seq };
}

// Around the Alster in Hamburg
const C: LonLat = [10.0, 53.565];
const at = (dx: number, dy: number): LonLat => [C[0] + dx / 66_000, C[1] + dy / 111_320];

export function mapView(now: number, landmarks: LandmarkDto[]): MapViewDto {
  const lands = [
    land([ME.id], at(0, 0), 420, 9),
    land([ME.id], at(1500, 900), 200, 4),
    land(["p-lena"], at(700, -300), 380, 7),
    land(["p-tom"], at(-900, 400), 500, 5),
    land([ME.id, "p-lena"].sort(), at(350, 450), 220, 10),
    land(["p-mia"], at(-300, -1100), 300, 3),
    land(["p-lena", "p-mia", "p-ole", "p-tom"].sort(), at(-1300, -600), 260, 8),
  ];
  const badges = lands.map((l) => {
    const ring = l.polygons[0]![0]!;
    const lon = ring.reduce((s, p) => s + p[0], 0) / ring.length;
    const lat = ring.reduce((s, p) => s + p[1], 0) / ring.length;
    return { owners: l.owners, lon, lat, areaM2: l.areaM2 };
  });
  const track = blob(at(0, 0), 430, 0.3, 60);
  return {
    lastSeq: 10,
    lands,
    badges,
    holders: [
      { landmarkId: "lm-tower", owners: [ME.id], sinceMs: now - 2 * DAY },
      { landmarkId: "lm-bridge", owners: [ME.id, "p-lena"].sort(), sinceMs: now - 5 * HOUR },
    ],
    players: PLAYERS,
    landmarks,
    tracks: { "run-1": [track] },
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
