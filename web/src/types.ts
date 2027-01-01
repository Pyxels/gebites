// The wire types of the gebites API, as core/src/main/kotlin/de/gebites/core/api/ encodes them with GebitesJson:
// unknown keys are ignored, nulls and default values are left out (so every field with a default is optional here).

/** [lon, lat] */
export type LonLat = [number, number];

export interface PlayerDto {
  id: string;
  name: string;
  colorIndex: number;
  /** When they joined the game; absent from an older server (then counted in every past month). */
  createdAtMs?: number;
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
  /** Where the points come from (the folded open row); absent from an older server. */
  breakdown?: BreakdownDto;
}

/**
 * Where a row's points come from, in exact points: [land] after aging (rule 30), what aging cost it ([agingCost], not
 * part of the sum), the [groupBonus] (rule 31), the [stealBonus] (rule 32) and the [landmarks]. The `…Tenths` are the
 * same as shown, in the unit of the row's [StandingDto.shownTenths] (tenths below 10 points, whole points above), and
 * land and the bonuses add up to it.
 */
export interface BreakdownDto {
  land: number;
  agingCost: number;
  groupBonus: number;
  stealBonus: number;
  landmarks: number;
  landTenths: number;
  agingCostTenths: number;
  groupBonusTenths: number;
  stealBonusTenths: number;
  landmarksTenths: number;
}

export interface StandingsDto {
  season: string;
  final: boolean;
  rows: StandingDto[];
  /** An older server leaves it out: then it is [final]. */
  ended?: boolean;
}

/**
 * Land that steps down soon (rule 30): [m2] of it earns [percent] from [atMs] on. [polygons] are that land now (as in
 * [LandDto]) and [bounds] their box (west, south, east, north); an older server sends neither.
 * [fromMs] is what that land ages from: only a new claim changes it (absent from an older server).
 */
export interface AgingStepDto {
  m2: number;
  percent: number;
  atMs: number;
  polygons?: PolygonCoords[];
  bounds?: number[] | null;
  fromMs?: number;
}

/**
 * `GET /api/v1/view/taken?since=<seq>`: the land others took from me after claim `since`, as the notification counts
 * it: per taker (a joint run's owners together, most first), the land of the newest claims and its box (west, south,
 * east, north). [lastSeq] is the newest claim it covers.
 */
export interface TakenDto {
  lastSeq: number;
  takers?: TakerDto[];
  polygons?: PolygonCoords[];
  bounds?: number[] | null;
}

/**
 * `GET /api/v1/view/news[?at=<ms>&claim=<seq>]`: the next aging step of my land when it comes within three days,
 * all such steps ([agingSoon], the soonest first; an older server sends only [aging]), and what changed since I looked at the map at `at`, knowing the claims up to `claim`. The land taken from me is not in
 * it ([TakenDto]).
 */
export interface NewsDto {
  lastSeq: number;
  aging?: AgingStepDto;
  agingSoon?: AgingStepDto[];
  visit?: {
    pointsTenths?: number;
    /** Absent: none then. */
    rankFrom?: number;
    /** Absent: it did not change. */
    rankTo?: number;
    claimed?: {
      top: string[];
      others: number;
      m2: number;
      lands?: { playerId: string; polygons: PolygonCoords[] }[];
      bounds?: number[] | null;
    };
  };
}

export interface TakerDto {
  owners: string[];
  m2: number;
}

/** One award of a season (rule 42); [kind] is one of `AWARDS` in recap.ts, or one of a newer server. */
export interface AwardDto {
  kind: string;
  /** m², whole days for `landmarks`, or percent with one decimal for `circle`. */
  value: number;
  /** Player ids: one each, two for `team`; several on a tie. */
  winners: string[][];
  /** When the biggest bite was claimed. */
  atMs?: number;
  /** Whom the thief took most from. */
  from?: string;
  /** For the recap's story, from here on absent from an older server: how many players (pairs for `team`) got in. */
  reached?: number;
  /** The first three places, best first. */
  top?: AwardStandDto[];
  /** My best place; absent when I did not get in. */
  mine?: AwardStandDto;
  /** Whom I am [gap] behind (the place next above mine), or ahead of when I won alone. */
  rival?: AwardStandDto;
  gap?: number;
  /** The land of the biggest bite; for `circle` the winner's run that counts most, in its circle. */
  sketch?: SketchDto;
  /** For `circle`: what my runs of the month claimed, and circles of their distances would have; absent without a run. */
  circles?: { claimedM2: number; circleM2: number };
}

/** A place in an award: [who] is one player id, two for `team`; ties share a rank. */
export interface AwardStandDto {
  rank: number;
  who: string[];
  value: number;
}

/** Land drawn without a map: [shapes] to draw in order in a box of [width] x [height] units (y down). */
export interface SketchDto {
  width: number;
  height: number;
  /** Closed rings of x, y, x, y, …, filled even-odd; some reach out of the box. */
  shapes: { playerId: string; rings: number[][] }[];
  /** The circle as long as the run whose land this is (Full circle). */
  circle?: { x: number; y: number; r: number };
}

/** How the recap's story opens: the month in numbers, and its claims where most of them are. */
export interface SeasonOpeningDto {
  runs: number;
  players: number;
  claimedM2: number;
  sketch: SketchDto;
  /** Runs outside the sketch; absent at 0. */
  elsewhere?: number;
}

/** My best place (2 or lower) in an award, [gap] behind its [winners], in the unit of `AwardDto.value`. */
export interface AwardPlaceDto {
  kind: string;
  rank: number;
  gap: number;
  winners: string[][];
}

/** The award the server's operator gave by hand for a season (concept rule 48): player ids, runners-up from second place on. */
export interface SpecialAwardDto {
  title: string;
  text: string;
  winner: string;
  /** Absent without any. */
  runnersUp?: string[];
}

/** `GET /api/v1/view/recap?season=`: a final season looked back on (404 `not_final` otherwise). */
export interface RecapDto {
  season: string;
  /** The first three that scored, in standings order. */
  podium: StandingDto[];
  /** My row; absent when I did not score. */
  mine?: StandingDto;
  /** An older server leaves it out at 0. */
  runsClaimed?: number;
  /** Its awards in the order they show; absent without any. */
  awards?: AwardDto[];
  /** My best place when I won none of them. */
  myBestAward?: AwardPlaceDto;
  /** The next aging step of my land now, absent without one within about 30 days. */
  nextAging?: AgingStepDto;
  /** I joined before the season ended: it opens by itself once. Read with `existed()`: absent means true. */
  existed?: boolean;
  /** How many players scored in it; 0 or absent from an older server (not known). */
  scorers?: number;
  /** How its story opens; absent without a claim or from an older server. */
  opening?: SeasonOpeningDto;
  /** The award given by hand; absent without one. */
  special?: SpecialAwardDto;
}

/** `GET /api/v1/view/month-start`: the new month's card while last month is provisional (404 otherwise). */
export interface MonthStartDto {
  season: string;
  finalAtMs: number;
  /** My row in last month's standings so far; absent when I did not score. */
  mine?: StandingDto;
  nextAging?: AgingStepDto;
  /** I joined before last month ended: the card shows. Read with `existed()`: absent means true. */
  existed?: boolean;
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

export type LandmarkState = "pending" | "approved" | "expired" | "rejected";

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
  /** Set once two no votes rejected it; the server sends a rejected one to its proposer only. */
  rejectedAtMs?: number;
  /** The photo changes of every holding (rules 38 to 41), oldest first; the server works out which shows. */
  photos?: LandmarkPhotoDto[];
}

/**
 * A change of a landmark's photo: [playerId] set the picture [pictureId] at [atMs], or removed their holding's photo
 * (no [pictureId]). The picture is `GET /api/v1/landmark-photos/{pictureId}`, a JPEG.
 */
export interface LandmarkPhotoDto {
  id: string;
  playerId: string;
  atMs: number;
  pictureId?: string;
}

/** `POST /api/v1/landmarks/{id}/photo`: a new picture ([jpeg], base64), one of mine again ([reuse]), or neither: remove. */
export interface LandmarkPhotoChange {
  id: string;
  jpeg?: string;
  reuse?: string;
  /** For a removal: the picture shown when asked; removed only while it still shows. */
  removes?: string;
}

/** `GET /api/v1/landmark-photos/reactions`: one entry per picture with reactions (rule 47), the oldest first. */
export interface PhotoReactionsDto {
  pictureId: string;
  reactions: PhotoReactionDto[];
}

/** A player's reaction to a picture; without [emoji] taken back, which only the player who added the photo hears of. */
export interface PhotoReactionDto {
  id: number;
  playerId: string;
  /** `Reaction` key: "heart", "laugh", "fire", "wow", "clap" or "muscle"; others from a newer server do not show. */
  emoji?: string;
}

/** The limits of landmark photos (rule 41). */
export const LandmarkPhotoLimits = {
  /** The long side of the JPEG a device makes, in pixels. */
  DEVICE_LONG_SIDE_PX: 1600,
  /** The quality of the JPEG a device makes, 0 to 1. */
  DEVICE_QUALITY: 0.8,
  /** The most bytes of a picture the server takes. */
  MAX_BYTES: 1024 * 1024,
} as const;

/** Why the server refused a landmark photo change. */
export const PhotoRefusals = {
  NOT_HOLDER: "not_holder",
  BAD_PHOTO: "bad_photo",
  NO_PHOTO: "no_photo",
  TOO_MANY_PHOTOS: "too_many_photos",
  NO_LANDMARK: "no_landmark",
} as const;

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
  /** What its claims earn, in percent: 100, 75, 50, 25 or 10 (rule 30); aged land draws slightly lighter. */
  agingPercent?: number;
}

/** `GET /api/v1/view/fresh?since=<seq>`: the land of the claims after `since` as it survives, for the stamp. */
export interface FreshDto {
  lastSeq: number;
  lands?: FreshLandDto[];
}

/**
 * The land of claim [seq] that [owners] hold, earning [agingPercent]; [bounds] west, south, east, north. Land taken
 * from others changes hands: [from] its owners as the map last showed it, earning [fromAgingPercent], with their
 * badges [fromBadges] inside it ([lon, lat, m²]: where, and the area of their land there). No [from]: it stamps in
 * (also from an older server).
 */
export interface FreshLandDto {
  seq: number;
  owners: string[];
  polygons: PolygonCoords[];
  agingPercent: number;
  bounds: number[];
  from?: string[];
  fromAgingPercent?: number;
  fromBadges?: number[][];
}

/** `GET /view/aged?since=<ms>[&at=<ms>]`: the land that reached another aging step between `since` and [atMs]. */
export interface AgedDto {
  atMs: number;
  lands?: AgedLandDto[];
}

/**
 * Land of [owners] that went from earning [fromPercent] to [toPercent], the border to fresher land of the same owners
 * [edge] (lines) that draws in, and its [bounds]: west, south, east, north.
 */
export interface AgedLandDto {
  owners: string[];
  polygons: PolygonCoords[];
  edge?: LonLat[][];
  fromPercent: number;
  toPercent: number;
  bounds: number[];
}

/** `GET /view/runs/{id}/playback`: what a run's playback stamps in, loop by loop. */
export interface RunPlaybackDto {
  loops?: PlaybackLoopDto[];
}

/**
 * One loop of a playback: [index] the track point at which the dot closes it (the number of points for the line back
 * of a run closed by hand), [lands] its land split by who holds it now, [land] all of it as one shape, what stamps in
 * in the runner's look (older servers: none, then [lands] joined).
 */
export interface PlaybackLoopDto {
  index: number;
  lands?: FreshLandDto[];
  land?: PolygonCoords[];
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
  /** The picture the holding shows (rule 39), as of the frame's time in history; absent for none. */
  photo?: string;
  /** Who set [photo]. */
  photoBy?: string;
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
  /** When the land's aging (rule 30) was worked out: [lands] show it as of then. Absent from older servers. */
  atMs?: number;
}

export interface MyRunDto {
  runId: string;
  seq: number;
  startedAtMs: number;
  endedAtMs: number;
  acceptedAtMs: number;
  imported: boolean;
  /** Where the server fetched an imported run from (`polar`, `garmin`); absent for others and older servers. */
  source?: string;
  /** The run's own claim, without what closing its loop by hand added ([closedM2]). */
  claimM2: number;
  gainedM2: number;
  takenFrom: Record<string, number>;
  sharedWith: string[];
  sharedM2: number;
  /** The land a loop closed by hand added (0 when not closed); the run's land is [claimM2] plus this. */
  closedM2?: number;
  /** The steal bonus the run paid (rule 32), its closing by hand included. */
  stealPoints?: number;
}

/** One of my runs on the server that claimed no land (no loop, not closed by hand). */
export interface MyUnclaimedRunDto {
  runId: string;
  startedAtMs: number;
  endedAtMs: number;
  uploadedAtMs: number;
  imported: boolean;
  source?: string;
}

/** `GET /api/v1/view/me`: my runs with land, and the others the server holds ([unclaimed]; absent from an older server). */
export interface MyViewDto {
  runs: MyRunDto[];
  unclaimed?: MyUnclaimedRunDto[];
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
  /** My run of the same activity, imported another way (from Garmin, say): opened instead of uploading [run]. */
  sameRunId?: string;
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

// The stories (core/src/main/kotlin/de/gebites/core/api/StoryDto.kt): land story, player view, run detail, history
// and the leaderboard's graph, worked out by the server as the phone tells them from its replay.

/** An earlier holder of tapped land: [owners] (sorted) from [fromMs] until [untilMs]. */
export interface StoryHolderDto {
  owners: string[];
  fromMs: number;
  untilMs: number;
}

/** `GET /api/v1/view/land-story?lon=&lat=[&seq=]`; `204` (null here) when nobody holds the point. */
export interface LandStoryDto {
  owners: string[];
  sinceMs: number;
  claimer: string;
  runId?: string;
  claimSeq?: number;
  /** Absent when the claim's effect is not known (the amount is then not shown). */
  claimM2?: number;
  closedByHand?: boolean;
  previous: StoryHolderDto[];
  moreEarlier?: number;
  /** The part of that run's land the holders still hold. */
  outline: PolygonCoords[];
  /**
   * What the land earns (absent from an older server): [agingPercent] since [agingSinceMs], [nextAgingPercent] from
   * [nextAgingAtMs] (absent at the floor of 10 %).
   */
  agingPercent?: number;
  agingSinceMs?: number;
  nextAgingPercent?: number;
  nextAgingAtMs?: number;
  /** The group bonus with [runners] co-owners (rule 31); absent (0 and 1) for solo land. */
  groupBonusPercent?: number;
  runners?: number;
  /** The steal bonus the claim that took it paid (rule 32), for land taken from [stealFrom] (ids, most first). */
  stealPoints?: number;
  stealFrom?: string[];
}

export type PlayerEntryKind = "run" | "loss";

/** A row of the player view: a run of the player that claimed land, or a run of others that took land from them. */
export interface PlayerEntryDto {
  kind: PlayerEntryKind | string;
  seq: number;
  atMs: number;
  runId: string;
  m2: number;
  takenFrom?: string[];
  sharedWith?: string[];
  closedByHand?: boolean;
  takers?: string[];
  claimSeqs?: number[];
}

/** The run whose track shows for the selected row; `GET /api/v1/runs/{runId}/track`. */
export interface StoryTrackDto {
  runId: string;
  playerId: string;
  closed: boolean;
}

/** `GET /api/v1/view/player/{id}[?selected=seq]` */
export interface PlayerViewDto {
  playerId: string;
  name: string;
  colorIndex: number;
  rank?: number;
  points?: number;
  shownTenths?: number;
  heldM2: number;
  bonusM2?: number;
  /** The owner sets of their land now: it stays bright while other land dims. */
  land: string[][];
  entries: PlayerEntryDto[];
  selectedSeq?: number;
  /** For a loss: the land it took from the player, outlined. */
  selection?: PolygonCoords[];
  /** For a run: all the land it claimed, drawn in pastel while all other land dims. */
  focus?: PolygonCoords[];
  /** [west, south, east, north] */
  frame?: [number, number, number, number];
  track?: StoryTrackDto;
}

export interface PlayerAreaDto {
  playerId: string;
  m2: number;
}

/** "We didn't run together": `POST /api/v1/links/void` with [seq]. */
export interface DisputeDto {
  seq: number;
  partners: string[];
  keeper?: string;
  disputable: boolean;
  untilMs?: number;
}

/** A run's loop closed by hand: the line back [line] ([lon, lat] twice), [lineM] long, added [addedM2]. */
export interface ClosedByHandDto {
  seq: number;
  addedM2: number;
  lineM?: number;
  line?: LonLat[];
  loops?: number;
}

/** The ways the server refuses closing a run's loop (`CloseRefusals`). */
export const CloseRefusals = {
  NO_RUN: "no_run",
  RUN_DELETED: "run_deleted",
  CLOSE_CLOSED: "close_closed",
  NOTHING_TO_CLOSE: "nothing_to_close",
  BAD_RUN: "bad_run",
} as const;

/** "Close the loop" on my run: [possible] when `POST /api/v1/runs/{id}/close` would add land now. */
export interface CloseOfferDto {
  possible?: boolean;
  refusal?: string;
  lineM?: number;
  addedM2?: number;
  line?: LonLat[];
  /** Absent means true; false: the line goes to where the run's last part began. */
  toRunStart?: boolean;
  untilMs?: number;
}

export interface JoinCandidateDto {
  seq: number;
  playerId: string;
  atMs: number;
  overlapM2: number;
}

/** "Ran with someone?" for my claim [claimSeq]. */
export interface AskJoinDto {
  claimSeq: number;
  candidates: JoinCandidateDto[];
}

export type JoinStatus = "open" | "accepted" | "declined" | "expired";

/** A request to make two claims joint by consent (`GET /api/v1/join-requests`). */
export interface JoinRequestDto {
  id: string;
  fromPlayerId: string;
  fromClaimSeq: number;
  toPlayerId: string;
  toClaimSeq: number;
  createdAtMs: number;
  expiresAtMs: number;
  status: JoinStatus | string;
}

/** `POST /api/v1/join-requests` */
export interface JoinProposal {
  fromClaimSeq: number;
  toClaimSeq: number;
}

/** `GET /api/v1/view/runs/{id}`: a run's detail, mine or another player's. */
export interface RunDetailDto {
  runId: string;
  runner: string;
  mine?: boolean;
  startedAtMs: number;
  endedAtMs: number;
  uploadedAtMs: number;
  acceptedAtMs?: number;
  imported?: boolean;
  /** Where the server fetched an imported run from (`polar`, `garmin`); absent for others and older servers. */
  source?: string;
  distanceM?: number;
  movingMs?: number;
  pausedMs?: number;
  paceMsPerKm?: number;
  loops?: number;
  claimSeq?: number;
  claimM2?: number;
  gainedM2?: number;
  takenFrom?: PlayerAreaDto[];
  sharedWith?: string[];
  sharedM2?: number;
  disputedKeeper?: string;
  closed?: ClosedByHandDto;
  land?: PolygonCoords[];
  heldNowM2?: number;
  /** The landmarks its land holds for its runner now (rule 38), oldest approved first; absent from older servers. */
  landmarks?: string[];
  deleteUntilMs?: number;
  close?: CloseOfferDto;
  disputes?: DisputeDto[];
  askJoin?: AskJoinDto;
  /** The requests I sent about my run that are not accepted (open, declined, expired); those to me are only in
   * `GET /api/v1/join-requests`. */
  joinRequests?: JoinRequestDto[];
  /** The steal bonus the run paid (rule 32), its closing by hand included. */
  stealPoints?: number;
}

/** `POST /api/v1/runs/{id}/delete` */
export interface DeleteRunResult {
  runId: string;
  deletedAtMs: number;
  claimSeq?: number;
  closingSeq?: number;
}

/** `POST /api/v1/runs/{id}/close` */
export interface CloseRunResult {
  runId: string;
  claim: ClaimDto;
  loops: number;
  lineM: number;
  claimM2: number;
  gainedM2: number;
  takenFrom?: Record<string, number>;
  acceptedAtMs: number;
}

/** `GET /api/v1/runs/{id}/track`: the track as uploaded; [closingLine] the line back of a run closed by hand. */
export interface RunTrackDto {
  runId: string;
  playerId: string;
  startedAtMs: number;
  endedAtMs: number;
  points: TrackPoint[];
  segmentStarts?: number[];
  closingLine?: TrackPoint[];
}

/** One event of the link log (the answer of `POST /api/v1/links/void` and of accepting a join request). */
export interface LinkEventDto {
  seq: number;
  kind: string;
  claimSeq: number;
  withSeq?: number;
  playerId: string;
  atMs: number;
}

/** A claim of the log with its land (`GET /api/v1/claims/{seq}`), as GeoJSON MultiPolygon coordinates. */
export interface LoggedClaimDto extends ClaimDto {
  coordinates: PolygonCoords[];
  retracted?: boolean;
  closing?: boolean;
}

export interface HistoryMarkDto {
  seq: number;
  ms: number;
  playerId: string;
  takesFromMe?: boolean;
}

/** A row of history's Recent runs: [runners] its claimer first, [takenFrom] most first. */
export interface RecentRunDto {
  seq: number;
  ms: number;
  runners: string[];
  claimM2: number;
  takenFrom?: string[];
  takesFromMe?: boolean;
  closedByHand?: boolean;
}

export interface SeasonMarkDto {
  season: string;
  startMs: number;
}

/** `GET /api/v1/view/history`: empty [marks] (and zero times) when there is no history yet. */
export interface HistoryDto {
  startMs: number;
  lastMs: number;
  seasons: SeasonMarkDto[];
  marks: HistoryMarkDto[];
  /** Recent runs, newest first. */
  runs?: RecentRunDto[];
}

/** `GET /api/v1/view/history/at?seq=[&at=]`: the world right after claim [seq] (0: before the first). */
export interface HistoryFrameDto {
  seq: number;
  atMs: number;
  lands: LandDto[];
  badges: BadgeDto[];
  holders: LandmarkHolderDto[];
  standings: StandingDto[];
}

export interface GraphLineDto {
  playerId: string;
  values: number[];
}

/** A season over time: points lines straight between [timesMs], land lines (hectares) in steps. */
export interface SeasonGraphDto {
  timesMs: number[];
  lines: GraphLineDto[];
  dayStartsMs: number[];
  yTicks: number[];
}

/** `GET /api/v1/view/standings/graph[?season=]`: each graph absent while it is hidden. */
export interface StandingsGraphDto {
  season: string;
  points?: SeasonGraphDto;
  land?: SeasonGraphDto;
}

/*
 * Garmin on the server (concept rules 26 to 29, `GarminDto`): the server fetches the runs of a player who hands it
 * their Garmin Personal API key, if the host switched it on. The key is in one place only: on a phone or the server.
 */

/** Where my Garmin key is (`GarminPlace`). */
export const GarminPlace = {
  NONE: "none",
  PHONE: "phone",
  SERVER: "server",
} as const;

/** How often the server checks Garmin, in minutes (`GarminIntervals`). */
export const GarminIntervals = {
  ALLOWED: [30, 60, 180] as readonly number[],
  DEFAULT: 60,
  /** Check now is taken at most this often (ms); more often is 429 `too_soon`. */
  CHECK_NOW_MIN_GAP_MS: 5 * 60_000,
} as const;

/** How the last server check went (`GarminCheckStatus`). */
export const GarminCheckStatus = {
  NOT_CHECKED: "not_checked",
  OK: "ok",
  /** Garmin refused the key: no checks until a new key is added. */
  KEY_REJECTED: "key_rejected",
  RATE_LIMITED: "rate_limited",
  /** Garmin could not be reached or answered with an error. */
  FAILING: "failing",
} as const;

/** What became of an activity (`GarminOutcomes`). */
export const GarminOutcomes = {
  IMPORTED: "imported",
  /** Faster than running: listed with Import anyway. */
  SKIPPED_FAST: "skipped_fast",
  /** One of my runs covers at least half of it: listed with Import anyway. */
  SKIPPED_DUPLICATE: "skipped_duplicate",
  NO_GPS: "no_gps",
  STALE: "stale",
  UNREADABLE: "unreadable",
  NOT_IMPORTABLE: "not_importable",
  /** I deleted its run: only imported again by hand (Import again). */
  DELETED: "deleted",
} as const;

/** An activity of the last 8 days the server looked at: [runId] once imported; [kmh] and [overlapRunId] when skipped. */
export interface GarminActivityDto {
  id: number;
  startMs: number;
  endMs: number;
  typeKey: string;
  outcome: string;
  runId?: string;
  distanceM?: number;
  kmh?: number;
  overlapRunId?: string;
  /** Until when Import anyway (skipped) or Import again (deleted) can still claim. */
  importUntilMs?: number;
}

/** `GET /api/v1/me/garmin`: whether the host offers it, where my key is, and with the key on the server its state. */
export interface GarminStateDto {
  offered: boolean;
  place?: string;
  intervalMinutes?: number;
  status?: string;
  lastCheckedMs?: number;
  nextCheckMs?: number;
  activities?: GarminActivityDto[];
  /** A check was asked for or is under way: ask again shortly for its outcome. */
  checking?: boolean;
}

/** `POST /api/v1/me/garmin/key`: [acceptedTerms] after the notices of rule 27 were shown and accepted. */
export interface GarminKeyRequest {
  key: string;
  acceptedTerms: boolean;
  intervalMinutes: number;
}

/** The error codes of the Garmin routes (`GarminErrors`); 503 `unavailable` while the server stops. */
export const GarminErrors = {
  OFF: "garmin_off",
  ON_PHONE: "garmin_on_phone",
  ON_SERVER: "garmin_on_server",
  TERMS: "terms_not_accepted",
  BAD_KEY: "bad_key",
  KEY_REJECTED: "key_rejected",
  BAD_INTERVAL: "bad_interval",
  TOO_SOON: "too_soon",
  NO_KEY: "no_key",
  NO_ACTIVITY: "no_activity",
  TOO_OLD: "too_old",
  NOT_IMPORTABLE: "not_importable",
  FAILED: "garmin_failed",
  BUSY: "garmin_busy",
} as const;

/** Where the server fetched an imported run from (`Imports.SOURCE_*`). */
export const RunSources = {
  POLAR: "polar",
  GARMIN: "garmin",
} as const;

/*
 * Polar on the server (concept rules 34 to 37, `PolarDto`): the server fetches the runs of a player who connected their
 * Polar account, if the host registered the server with Polar. The access Polar grants never leaves the server.
 */

/** How the last check went (`PolarStatus`). */
export const PolarStatus = {
  NOT_CHECKED: "not_checked",
  OK: "ok",
  RATE_LIMITED: "rate_limited",
  /** Polar could not be reached or answered with an error. */
  FAILING: "failing",
  /** Polar withdrew the access (disconnected in Polar Flow): no checks until connected again. */
  REVOKED: "revoked",
  /** The player has not accepted Polar's consents: no checks until connected again. */
  CONSENTS: "consents",
} as const;

/** An exercise of the last 8 days the server looked at; [outcome] as `GarminOutcomes`. */
export interface PolarExerciseDto {
  id: string;
  startMs: number;
  endMs: number;
  sport: string;
  outcome: string;
  runId?: string;
  distanceM?: number;
  kmh?: number;
  overlapRunId?: string;
  /** Until when Import anyway (skipped) or Import again (deleted) can still claim. */
  importUntilMs?: number;
}

/** `GET /api/v1/me/polar`: whether the host offers it and, once connected, the state of the checks. */
export interface PolarStateDto {
  offered: boolean;
  connected?: boolean;
  connectedAtMs?: number;
  status?: string;
  lastCheckedMs?: number;
  nextCheckMs?: number;
  /** A check was asked for or is under way: ask again shortly for its outcome. */
  checking?: boolean;
  activities?: PolarExerciseDto[];
}

/** `POST /api/v1/me/polar/connect`: [acceptedConsent] after what connecting means was shown. */
export interface PolarConnectRequest {
  acceptedConsent: boolean;
}

/** The answer to connect: Polar's own page, where the player allows it. */
export interface PolarConnectDto {
  authorizationUrl: string;
}

/** The error codes of the Polar routes (`PolarErrors`); 503 `unavailable` while the server stops. */
export const PolarErrors = {
  OFF: "polar_off",
  CONSENT: "consent_not_accepted",
  CONNECTED: "polar_connected",
  NOT_CONNECTED: "not_connected",
  TOO_SOON: "too_soon",
  NO_ACTIVITY: "no_activity",
  TOO_OLD: "too_old",
  NOT_IMPORTABLE: "not_importable",
  FAILED: "polar_failed",
  BUSY: "polar_busy",
  BAD_SIGNATURE: "bad_signature",
} as const;

/** How coming back from Polar's page went: the server's redirect to `/#polar=<value>` (`PolarReturn`). */
export const PolarReturn = {
  CONNECTED: "connected",
  DENIED: "denied",
  EXPIRED: "expired",
  CONSENTS: "consents",
  FAILED: "failed",
} as const;

/** `GET /api/v1/push/key`: the server's VAPID public key (uncompressed P-256, base64url), the applicationServerKey. */
export interface PushKeyDto {
  publicKey: string;
}

/** `PUT /api/v1/push/subscription`: this browser's push subscription (`PushSubscription.toJSON()`). */
export interface PushSubscriptionRequest {
  endpoint: string;
  p256dh: string;
  auth: string;
}

/** `DELETE /api/v1/push/subscription`. */
export interface PushUnsubscribeRequest {
  endpoint: string;
}

/** The error codes of the push routes: 404 `push_off` when the server does not push. */
export const PushErrors = {
  OFF: "push_off",
  BAD_SUBSCRIPTION: "bad_subscription",
} as const;

/** The screen a notification opens: `open` of a push payload. */
export interface PushTarget {
  screen: "map" | "run" | "landmarks" | "leaderboard" | "import" | "recap" | "landmark";
  /** The run whose detail opens (screen `run`). */
  runId?: string;
  /** The leaderboard's or the recap's season, "2026-11" (screens `leaderboard` and `recap`). */
  season?: string;
  /** The landmark whose card opens (screen `landmark`). */
  landmarkId?: string;
  /** With [landmarkId]: this photo of it shows whole, while the landmark still shows it. */
  pictureId?: string;
}

/** `GET`/`POST /api/v1/me/follows`: the players I am told about when they claim land. */
export interface FollowsDto {
  players: { playerId: string; sinceMs: number }[];
  /** Whoever joins from now on is followed too; missing from an older server, which has no switches for this and everyone. */
  newPlayers?: boolean;
}

/** What a feedback report is about (`FeedbackKind`). */
export type FeedbackKind = "bug" | "idea" | "other";

/** The browser and app state at the moment Feedback was tapped (`FeedbackDiagnostics`, [client] "web"). */
export interface FeedbackDiagnostics {
  appVersion: string;
  /** The web app has none of these three: 0, 0 and "". */
  appVersionCode: number;
  sdkInt: number;
  manufacturer: string;
  /** The browser, as the list of my devices names it ("Firefox on Linux"). */
  model: string;
  screenWidthPx: number;
  screenHeightPx: number;
  densityDpi: number;
  fontScale: number;
  locale: string;
  zone: string;
  screen: string;
  syncStatus: string;
  offlineSinceMs?: number;
  lastSyncOkMs?: number;
  pendingRuns?: number;
  runState: string;
  runPoints?: number;
  playerId?: string;
  playerName?: string;
  client?: string;
  userAgent?: string;
}

/** One line of the trail: what happened at [atMs], in fixed words. */
export interface FeedbackTrailLine {
  atMs: number;
  what: string;
}

/** A run attached to a report: on the web the run whose detail is open ("viewed") or my newest ("last"). */
export interface FeedbackRun {
  source: string;
  runId: string;
  startedAtMs: number;
  endedAtMs?: number;
  imported?: boolean;
  points: TrackPoint[];
  segmentStarts?: number[];
  thinnedFrom?: number;
}

/** `POST /api/v1/feedback`: one report, without pictures from the web app. */
export interface FeedbackUpload {
  id: string;
  createdAtMs: number;
  kind: FeedbackKind;
  text: string;
  diagnostics: FeedbackDiagnostics;
  trail?: FeedbackTrailLine[];
  run?: FeedbackRun;
  dropped?: string[];
}

export interface FeedbackResult {
  id: string;
  duplicate?: boolean;
}
