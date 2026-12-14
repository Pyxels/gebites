// The gebites API on the same origin (`/api/v1`), with the bearer token from storage. A 401 on a call that needs the
// token means the server no longer knows it: the token is dropped and the app shows First start again.
import { clearAccount, loadToken } from "./storage";
import type {
  ColorUsageDto,
  DeviceDto,
  ErrorDto,
  GpxPreviewDto,
  LandmarkDto,
  LandmarkProposal,
  MapViewDto,
  MyViewDto,
  PairingCodeDto,
  PairRequest,
  PlayerDto,
  RegisterRequest,
  RegisterResponse,
  RunUpload,
  StandingsDto,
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
  mapView: (etag: string | null) => fresh<MapViewDto>("/view/map", etag),
  myView: () => json<MyViewDto>("/view/me"),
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
  vote: (id: string, yes: boolean) => json<LandmarkDto>(`/landmarks/${encodeURIComponent(id)}/vote`, { json: { yes } }),
};
