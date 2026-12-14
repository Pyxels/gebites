// The wire types of the gebites API, as core/src/main/kotlin/de/gebites/core/api/ encodes them with GebitesJson:
// unknown keys are ignored, nulls and default values are left out (so every field with a default is optional here).

/** [lon, lat] */
export type LonLat = [number, number];

export interface PlayerDto {
  id: string;
  name: string;
  colorIndex: number;
}

export interface ColorUsageDto {
  counts: number[];
}

export interface RegisterRequest {
  name: string;
  colorIndex: number;
  inviteCode: string;
  registrationId?: string;
  /** The name of the joining device ("Firefox on Linux"), for the list of my devices. */
  deviceLabel?: string;
}

export interface RegisterResponse {
  player: PlayerDto;
  token: string;
}

/**
 * One of my devices (`GET /api/v1/me/devices`): [id] names it in the API, [current] is the device asking.
 * [lastSeenAtMs] is updated at most hourly; missing for a device not seen since devices were introduced.
 */
export interface DeviceDto {
  id: string;
  label: string;
  createdAtMs: number;
  lastSeenAtMs?: number;
  current?: boolean;
}

/** `POST /api/v1/me/pairing`: a one-time [code] for another device to join as me, valid until [untilMs]. */
export interface PairingCodeDto {
  code: string;
  untilMs: number;
}

/**
 * `POST /api/v1/pair` (public): join as the player of the pairing [code] as a new device named [label].
 * [pairingId] is kept across retries, so a lost answer does not burn the code. The answer is a [RegisterResponse].
 */
export interface PairRequest {
  code: string;
  label?: string;
  pairingId?: string;
}

export interface TrackPoint {
  lat: number;
  lon: number;
  tMs: number;
  acc?: number;
}

export interface RunUpload {
  id: string;
  startedAtMs: number;
  endedAtMs: number;
  points: TrackPoint[];
  imported?: boolean;
  segmentStarts?: number[];
}

export interface ClaimDto {
  seq: number;
  playerId: string;
  runId: string;
  acceptedAtMs: number;
}

export interface UploadResult {
  runId: string;
  loops: number;
  claim?: ClaimDto;
  claimM2?: number;
  gainedM2?: number;
  takenFrom?: Record<string, number>;
  jointWith?: number;
  sharedWith?: string[];
  sharedM2?: number;
  acceptedAtMs?: number;
  deleted?: boolean;
}

export interface StandingDto {
  rank: number;
  playerId: string;
  name: string;
  colorIndex: number;
  points: number;
  areaM2: number;
  /** The score as shown, in tenths; absent from an older server. */
  shownTenths?: number;
  /** The landmark bonus as land, 20 ha per landmark held. */
  bonusM2?: number;
}

export interface StandingsDto {
  season: string;
  final: boolean;
  rows: StandingDto[];
  /** An older server leaves it out: then it is [final]. */
  ended?: boolean;
}

export interface VersionDto {
  version: string;
  minAppVersion: string;
}

export interface ErrorDto {
  code: string;
  message: string;
}

export interface LandmarkVoteDto {
  playerId: string;
  yes: boolean;
  atMs: number;
}

export type LandmarkState = "pending" | "approved" | "expired";

export interface LandmarkDto {
  id: string;
  name: string;
  icon: string;
  lon: number;
  lat: number;
  proposedBy: string;
  proposedAtMs: number;
  votes?: LandmarkVoteDto[];
  /** Absent means pending. */
  state?: LandmarkState;
  approvedAtMs?: number;
}

export interface LandmarkProposal {
  id: string;
  name: string;
  icon: string;
  lon: number;
  lat: number;
}

/** A polygon: its rings, the outer one first, each closed. */
export type PolygonCoords = LonLat[][];

export interface LandDto {
  owners: string[];
  polygons: PolygonCoords[];
  areaM2: number;
  lastGainSeq: number;
}

export interface BadgeDto {
  owners: string[];
  lon: number;
  lat: number;
  areaM2: number;
}

export interface LandmarkHolderDto {
  landmarkId: string;
  owners: string[];
  sinceMs: number;
}

/** `GET /api/v1/view/map` */
export interface MapViewDto {
  lastSeq: number;
  lands: LandDto[];
  badges: BadgeDto[];
  holders: LandmarkHolderDto[];
  players: PlayerDto[];
  landmarks: LandmarkDto[];
  /** Run id to its segments, each a line of [lon, lat]. */
  tracks: Record<string, LonLat[][]>;
}

export interface MyRunDto {
  runId: string;
  seq: number;
  startedAtMs: number;
  endedAtMs: number;
  acceptedAtMs: number;
  imported: boolean;
  /** The run's own claim, without what closing its loop by hand added ([closedM2]). */
  claimM2: number;
  gainedM2: number;
  takenFrom: Record<string, number>;
  sharedWith: string[];
  sharedM2: number;
  /** The land a loop closed by hand added (0 when not closed); the run's land is [claimM2] plus this. */
  closedM2?: number;
}

/** `GET /api/v1/view/me` */
export interface MyViewDto {
  runs: MyRunDto[];
}

/** `POST /api/v1/import/gpx` */
export interface GpxPreviewDto {
  run?: RunUpload;
  refusal?: string;
  distanceM?: number;
  durationMs?: number;
  rideKmh?: number;
  overlapsRunId?: string;
  /** This file's run is on the server already: [run] is set, uploading it again changes nothing. */
  alreadyImported?: boolean;
  /** I deleted this file's run before ([run] is null): `?again=true` imports it as a new run. */
  deletedBefore?: boolean;
}

/** The ways the server refuses a GPX file (`GpxRefusals`). */
export const GpxRefusals = {
  UNREADABLE: "unreadable",
  NO_TRACK: "no_track",
  NO_TIMES: "no_times",
  TOO_OLD: "too_old",
  FROM_FUTURE: "from_future",
  TOO_FEW_POINTS: "too_few_points",
  TOO_MANY_POINTS: "too_many_points",
  TOO_MANY_SEGMENTS: "too_many_segments",
  OUT_OF_RANGE: "out_of_range",
  TOO_LONG: "too_long",
} as const;
