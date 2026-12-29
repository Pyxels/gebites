// The gebites API on the same origin (`/api/v1`), with the bearer token from storage. A 401 on a call that needs the
// token means the server no longer knows it: the token is dropped and the app shows First start again.
import { clearAccount, loadToken } from "./storage";
import { PushErrors } from "./types";
import type {
  AgedDto,
  CloseRunResult,
  ColorUsageDto,
  DeleteRunResult,
  DeviceDto,
  ErrorDto,
  FeedbackResult,
  FeedbackUpload,
  FollowsDto,
  FreshDto,
  GarminKeyRequest,
  GarminStateDto,
  GpxPreviewDto,
  HistoryDto,
  HistoryFrameDto,
  JoinProposal,
  JoinRequestDto,
  LandmarkDto,
  LandmarkPhotoChange,
  LandStoryDto,
  LinkEventDto,
  LoggedClaimDto,
  LandmarkProposal,
  MapViewDto,
  MyViewDto,
  PairingCodeDto,
  PairRequest,
  PhotoReactionsDto,
  PlayerDto,
  PlayerViewDto,
  PolarConnectDto,
  PolarStateDto,
  PushKeyDto,
  PushSubscriptionRequest,
  RegisterRequest,
  RegisterResponse,
  RunDetailDto,
  RunPlaybackDto,
  RunTrackDto,
  RunUpload,
  StandingsDto,
  StandingsGraphDto,
  TakenDto,
  UploadResult,
  VersionDto,
} from "./types";

const BASE = "/api/v1";

/** A failed call: [status] 0 when the server could not be reached (no connection, no answer). */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
  ) {
    super(message);
  }

  get network(): boolean {
    return this.status === 0;
  }
}

/** The server is there, but cannot work out the land of a run beside the land there is now (503 `claim_failed`). */
export const CLAIM_FAILED_TEXT = "The server can't work out this run's land right now. Try again later.";
export const isClaimFailed = (e: unknown): boolean => e instanceof ApiError && e.code === "claim_failed";

let onUnauthorized: () => void = () => {};

/** What happens when the server answers 401 to a call with the token. */
export function setUnauthorizedHandler(handler: () => void) {
  onUnauthorized = handler;
}

interface CallOptions {
  method?: string;
  body?: BodyInit;
  json?: unknown;
  headers?: Record<string, string>;
  /** Without the token (the public routes). */
  anonymous?: boolean;
}

async function call(path: string, opts: CallOptions = {}): Promise<Response> {
  const headers: Record<string, string> = { Accept: "application/json", ...opts.headers };
  const token = opts.anonymous ? null : loadToken();
  if (token) headers.Authorization = `Bearer ${token}`;
  let body = opts.body;
  if (opts.json !== undefined) {
    headers["Content-Type"] = "application/json";
    body = JSON.stringify(opts.json);
  }
  let res: Response;
  try {
    res = await fetch(BASE + path, {
      method: opts.method ?? (body ? "POST" : "GET"),
      headers,
      body,
      cache: "no-store",
    });
  } catch (e) {
    throw new ApiError(0, "network", e instanceof Error ? e.message : String(e));
  }
  if (res.ok || res.status === 304) return res;
  let error: ErrorDto = { code: "http_" + res.status, message: res.statusText };
  try {
    const parsed = (await res.json()) as Partial<ErrorDto>;
    if (typeof parsed.code === "string") error = { code: parsed.code, message: parsed.message ?? "" };
  } catch {
    // Not our JSON: a proxy's page
  }
  // Only when the token sent is still the stored one: a late answer must not wipe an account joined meanwhile
  if (res.status === 401 && token && loadToken() === token) {
    clearAccount();
    onUnauthorized();
  }
  throw new ApiError(res.status, error.code, error.message);
}

async function json<T>(path: string, opts?: CallOptions): Promise<T> {
  const res = await call(path, opts);
  try {
    return (await res.json()) as T;
  } catch (e) {
    throw new ApiError(0, "bad_body", e instanceof Error ? e.message : String(e));
  }
}

export type Fresh<T> = { changed: false } | { changed: true; value: T; etag: string | null };

/** A GET with `If-None-Match`: `304` keeps what the caller has. */
async function fresh<T>(path: string, etag: string | null): Promise<Fresh<T>> {
  const res = await call(path, { headers: etag ? { "If-None-Match": etag } : {} });
  if (res.status === 304) return { changed: false };
  const value = (await res.json()) as T;
  return { changed: true, value, etag: res.headers.get("ETag") };
}

/** The last answer per view path, so a view shown again shows at once (and is asked for with its ETag). */
const views = new Map<string, { etag: string | null; value: unknown }>();
const MAX_VIEWS = 60;

/** The token the caches below were filled with: another account (sign out, joining, pairing) starts them anew. */
let cachedFor: string | null = null;

function checkAccount() {
  const token = loadToken();
  if (token !== cachedFor) {
    cachedFor = token;
    forgetViews();
  }
}

/** Forgets every story view and track, after an action that changes them (delete, close, dispute, join). */
export function forgetViews() {
  views.clear();
  tracks.clear();
}

/** The answer [path] had last time: undefined when not asked yet, null for "nothing there" (204). */
export function cachedView<T>(path: string): T | null | undefined {
  checkAccount();
  return views.get(path)?.value as T | null | undefined;
}

/** A story view (`/view/...`) with `If-None-Match`: `304` keeps the last answer, `204` is null. */
async function view<T>(path: string): Promise<T | null> {
  checkAccount();
  const known = views.get(path);
  const res = await call(path, { headers: known?.etag ? { "If-None-Match": known.etag } : {} });
  if (res.status === 304 && known) return known.value as T | null;
  let value: T | null = null;
  if (res.status !== 204) {
    try {
      value = (await res.json()) as T;
    } catch (e) {
      throw new ApiError(0, "bad_body", e instanceof Error ? e.message : String(e));
    }
  }
  views.delete(path);
  views.set(path, { etag: res.headers.get("ETag"), value });
  // The oldest go first
  while (views.size > MAX_VIEWS) views.delete(views.keys().next().value!);
  return value;
}

/** Tracks of the last few runs asked for: they never change. */
const tracks = new Map<string, Promise<RunTrackDto>>();
const MAX_TRACKS = 8;

const q = encodeURIComponent;

/**
 * The last landmark pictures seen, as object URLs: a picture never changes under its id. One shown on screen
 * ([holdPicture]) is never revoked; the others go oldest first beyond [MAX_PICTURES].
 */
const pictures = new Map<string, Promise<string>>();
const pictureUsers = new Map<string, number>();
const MAX_PICTURES = 12;

function forgetPictures() {
  for (const [id, url] of [...pictures]) {
    if (pictures.size <= MAX_PICTURES) break;
    if (pictureUsers.has(id)) continue;
    pictures.delete(id);
    void url.then(URL.revokeObjectURL, () => {});
  }
}

/**
 * Landmark picture [id] as an object URL, kept while held: call the release returned once it is no longer shown.
 */
export function holdPicture(id: string): { url: Promise<string>; release: () => void } {
  checkAccount();
  let p = pictures.get(id);
  if (p) {
    // Seen again: it stays longer
    pictures.delete(id);
  } else {
    p = call(`/landmark-photos/${q(id)}`, { headers: { Accept: "image/jpeg" } })
      .then((res) => res.blob())
      .then((blob) => URL.createObjectURL(blob));
    // A failed one is asked again next time
    p.catch(() => pictures.delete(id));
  }
  pictures.set(id, p);
  pictureUsers.set(id, (pictureUsers.get(id) ?? 0) + 1);
  forgetPictures();
  let held = true;
  return {
    url: p,
    release: () => {
      if (!held) return;
      held = false;
      const n = (pictureUsers.get(id) ?? 1) - 1;
      if (n > 0) pictureUsers.set(id, n);
      else pictureUsers.delete(id);
      forgetPictures();
    },
  };
}

export const paths = {
  landStory: (lon: number, lat: number, seq?: number) =>
    `/view/land-story?lon=${lon.toFixed(6)}&lat=${lat.toFixed(6)}${seq != null ? `&seq=${seq}` : ""}`,
  player: (id: string, selected?: number | null) =>
    `/view/player/${q(id)}${selected != null ? `?selected=${selected}` : ""}`,
  run: (id: string) => `/view/runs/${q(id)}`,
  me: () => "/view/me",
  history: () => "/view/history",
  historyAt: (seq: number, at?: number) => `/view/history/at?seq=${seq}${at != null ? `&at=${at}` : ""}`,
  graph: (season?: string) => `/view/standings/graph${season ? `?season=${q(season)}` : ""}`,
  recap: (season: string) => `/view/recap?season=${q(season)}`,
  monthStart: () => "/view/month-start",
  news: (mark?: { atMs: number; claimSeq: number } | null) =>
    `/view/news${mark ? `?at=${mark.atMs}&claim=${mark.claimSeq}` : ""}`,
  taken: (since: number) => `/view/taken?since=${since}`,
  fresh: (since: number) => `/view/fresh?since=${since}`,
  aged: (since: number, at?: number, bbox?: readonly number[]) =>
    `/view/aged?since=${since}${at != null ? `&at=${at}` : ""}${bbox ? `&bbox=${bbox.map((n) => Number(n.toFixed(5))).join(",")}` : ""}`,
  runPlayback: (id: string) => `/view/runs/${q(id)}/playback`,
};

export const api = {
  colors: () => json<ColorUsageDto>("/colors", { anonymous: true }),
  version: () => json<VersionDto>("/version", { anonymous: true }),
  register: (req: RegisterRequest) => json<RegisterResponse>("/register", { json: req, anonymous: true }),
  /** Joins as the player of another device's pairing code. */
  pair: (req: PairRequest) => json<RegisterResponse>("/pair", { json: req, anonymous: true }),
  devices: () => json<DeviceDto[]>("/me/devices"),
  /** Signs a device of mine out (this one too); the answer is the devices left. */
  revokeDevice: (id: string) => json<DeviceDto[]>(`/me/devices/${encodeURIComponent(id)}/revoke`, { method: "POST" }),
  /** A new one-time code for another device to join as me. */
  newPairingCode: () => json<PairingCodeDto>("/me/pairing", { method: "POST" }),
  changeColor: (colorIndex: number) => json<PlayerDto>("/me/color", { json: { colorIndex } }),
  /** The players I follow; an older server has no such route (404). */
  follows: () => json<FollowsDto>("/me/follows"),
  /** Follows a player or no longer; the answer is everyone I follow then. */
  setFollow: (playerId: string, follow: boolean) => json<FollowsDto>("/me/follows", { json: { playerId, follow } }),
  /** Follows all other players there are, or none of them; an older server has no such route, nor the next. */
  followEveryone: (follow: boolean) => json<FollowsDto>("/me/follows/everyone", { json: { follow } }),
  /** Follows whoever joins from now on, or no longer. */
  followNewPlayers: (follow: boolean) => json<FollowsDto>("/me/follows/new", { json: { follow } }),
  mapView: (etag: string | null) => fresh<MapViewDto>("/view/map", etag),
  myView: () => json<MyViewDto>("/view/me"),
  /** Any of the story views by its path (see [paths]); null for 204. */
  view: <T>(path: string) => view<T>(path),
  landStory: (lon: number, lat: number, seq?: number) => view<LandStoryDto>(paths.landStory(lon, lat, seq)),
  playerView: (id: string, selected?: number | null) => view<PlayerViewDto>(paths.player(id, selected)),
  runDetail: (id: string) => view<RunDetailDto>(paths.run(id)),
  /** The land others took from me after claim [since], as the notification counts it; never kept here (one per baseline). */
  taken: (since: number) => json<TakenDto>(paths.taken(since)),
  fresh: (since: number) => json<FreshDto>(paths.fresh(since)),
  /**
   * The land that reached another aging step after [since] (ms) as of [at] (a map view's atMs; now without it); never
   * kept here (one per mark); only the land within [bbox] (west, south, east, north) when given.
   */
  aged: (since: number, at?: number, bbox?: readonly number[]) => json<AgedDto>(paths.aged(since, at, bbox)),
  /** What run [id]'s playback stamps in, loop by loop. */
  runPlayback: (id: string) => view<RunPlaybackDto>(paths.runPlayback(id)),
  history: () => view<HistoryDto>(paths.history()),
  /** A history frame: never kept here (History keeps its own), so frames do not push the story views out. */
  historyAt: (seq: number, at?: number) => json<HistoryFrameDto>(paths.historyAt(seq, at)),
  standingsGraph: (season?: string) => view<StandingsGraphDto>(paths.graph(season)),
  /** A run's track as uploaded (any player's); kept for the last few runs. */
  runTrack: (id: string): Promise<RunTrackDto> => {
    checkAccount();
    let p = tracks.get(id);
    if (!p) {
      p = json<RunTrackDto>(`/runs/${q(id)}/track`);
      // A failed one is asked again next time
      p.catch(() => tracks.delete(id));
      tracks.set(id, p);
      while (tracks.size > MAX_TRACKS) tracks.delete(tracks.keys().next().value!);
    }
    return p;
  },
  /** The claim [seq] with its land; null for a deleted one. */
  claim: async (seq: number): Promise<LoggedClaimDto | null> => {
    try {
      return await json<LoggedClaimDto>(`/claims/${seq}`);
    } catch (e) {
      if (e instanceof ApiError && e.code === "no_claim") return null;
      throw e;
    }
  },
  deleteRun: (id: string) => json<DeleteRunResult>(`/runs/${q(id)}/delete`, { method: "POST" }),
  closeRun: (id: string) => json<CloseRunResult>(`/runs/${q(id)}/close`, { method: "POST" }),
  /** "We didn't run together" for the joint claim [claimSeq]. */
  voidLink: (claimSeq: number) => json<LinkEventDto>("/links/void", { json: { claimSeq } }),
  joinRequests: () => json<JoinRequestDto[]>("/join-requests"),
  proposeJoin: (p: JoinProposal) => json<JoinRequestDto>("/join-requests", { json: p }),
  acceptJoin: (id: string) => json<LinkEventDto>(`/join-requests/${q(id)}/accept`, { method: "POST" }),
  declineJoin: (id: string) => json<JoinRequestDto>(`/join-requests/${q(id)}/decline`, { method: "POST" }),
  standings: (season?: string) =>
    json<StandingsDto>(season ? `/standings?season=${encodeURIComponent(season)}` : "/standings"),
  /** [again]: the player confirmed importing a run they deleted before, as a new run. */
  importGpx: (file: Blob, again = false) =>
    json<GpxPreviewDto>(again ? "/import/gpx?again=true" : "/import/gpx", {
      method: "POST",
      body: file,
      headers: { "Content-Type": "application/gpx+xml" },
    }),
  uploadRun: (run: RunUpload) => json<UploadResult>("/runs", { json: run }),
  landmarks: () => json<LandmarkDto[]>("/landmarks"),
  propose: (p: LandmarkProposal) => json<LandmarkDto>("/landmarks", { json: p }),
  /** Sets, uses again or removes the photo of my holding of landmark [id]; the answer is the landmark. */
  setLandmarkPhoto: (id: string, change: LandmarkPhotoChange) =>
    json<LandmarkDto>(`/landmarks/${q(id)}/photo`, { json: change }),
  /** The reactions to every landmark photo; an older server has no such route (404). */
  reactions: (etag: string | null) => fresh<PhotoReactionsDto[]>("/landmark-photos/reactions", etag),
  /** My reaction to a landmark photo is [emoji] now, null takes it back; the answer is all of the photo's. */
  react: (pictureId: string, emoji: string | null) =>
    json<PhotoReactionsDto>(`/landmark-photos/${q(pictureId)}/reaction`, { json: emoji ? { emoji } : {} }),
  vote: (id: string, yes: boolean) => json<LandmarkDto>(`/landmarks/${encodeURIComponent(id)}/vote`, { json: { yes } }),
  /** Garmin on the server: whether the host offers it, where my key is, and its state. The key never comes back. */
  garmin: () => json<GarminStateDto>("/me/garmin"),
  /** Puts my key on the server; the first check runs in the background (the answer says `checking`). */
  garminAddKey: (req: GarminKeyRequest) => json<GarminStateDto>("/me/garmin/key", { json: req }),
  garminInterval: (intervalMinutes: number) =>
    json<GarminStateDto>("/me/garmin/interval", { json: { intervalMinutes } }),
  /** Check now: answers at once, the check runs in the background. */
  garminCheck: () => json<GarminStateDto>("/me/garmin/check", { method: "POST" }),
  garminRemove: () => json<GarminStateDto>("/me/garmin/remove", { method: "POST" }),
  /** Import anyway on a skipped activity, or with [again] Import again on one whose run I deleted. */
  garminImport: (activityId: number, again = false) =>
    json<UploadResult>(`/me/garmin/import/${activityId}${again ? "?again=true" : ""}`, { method: "POST" }),
  /** Polar on the server: whether the host offers it and, once connected, its state. Polar's access never comes back. */
  polar: () => json<PolarStateDto>("/me/polar"),
  /** Polar's page to allow the access on; [acceptedConsent] after what it means was shown. */
  polarConnect: (acceptedConsent: boolean) => json<PolarConnectDto>("/me/polar/connect", { json: { acceptedConsent } }),
  /** Check now: answers at once, the check runs in the background. */
  polarCheck: () => json<PolarStateDto>("/me/polar/check", { method: "POST" }),
  polarDisconnect: () => json<PolarStateDto>("/me/polar/disconnect", { method: "POST" }),
  /** Import anyway on a skipped exercise, or with [again] Import again on one whose run I deleted. */
  polarImport: (exerciseId: string, again = false) =>
    json<UploadResult>(`/me/polar/import/${q(exerciseId)}${again ? "?again=true" : ""}`, {
      method: "POST",
    }),
  /** The server's push key, or null when it does not push (404 `push_off`; also a server older than push). */
  pushKey: async (): Promise<string | null> => {
    try {
      return (await json<PushKeyDto>("/push/key")).publicKey;
    } catch (e) {
      if (e instanceof ApiError && (e.code === PushErrors.OFF || e.status === 404)) return null;
      throw e;
    }
  },
  /** Pushes for me go to this subscription (again: the same endpoint is kept once). */
  putPushSubscription: (s: PushSubscriptionRequest) =>
    call("/push/subscription", { method: "PUT", json: s }).then(() => undefined),
  /** A feedback report, sent from the queue with the poll. */
  feedback: (u: FeedbackUpload) => json<FeedbackResult>("/feedback", { json: u }),
  deletePushSubscription: (endpoint: string) =>
    call("/push/subscription", { method: "DELETE", json: { endpoint } }).then(() => undefined),
};
