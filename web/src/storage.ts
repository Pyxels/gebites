// What the web app keeps: its token and player, the registration or pairing attempt across retries, where the map
// was, and small flags (feedback reports wait in feedback.ts). Nothing of the world: that comes from the server every time.
import type { PlayerDto } from "./types";

const KEY = {
  token: "gebites.token",
  player: "gebites.player",
  registration: "gebites.registration",
  pairing: "gebites.pairing",
  camera: "gebites.camera",
  browserOk: "gebites.browserOk",
  signedOut: "gebites.signedOut",
  pushAsked: "gebites.pushAsked",
  recapSeen: "gebites.recapSeen",
  monthStartSeen: "gebites.monthStartSeen",
  feedbackOff: "gebites.feedbackOff",
  takenSeen: "gebites.takenSeen",
  visitSeen: "gebites.visitSeen",
  stampSeen: "gebites.stampSeen",
  agingSeen: "gebites.agingSeen",
  agingQuiet: "gebites.agingQuiet",
  agingOff: "gebites.agingOff",
  whatsNewSeen: "gebites.whatsNewSeen",
} as const;

function get(key: string): string | null {
  try {
    return localStorage.getItem(key);
  } catch {
    return null;
  }
}

function set(key: string, value: string | null) {
  try {
    if (value === null) localStorage.removeItem(key);
    else localStorage.setItem(key, value);
  } catch {
    // Private mode or full: the app still works for this visit
  }
}

function getJson<T>(key: string): T | null {
  const raw = get(key);
  if (!raw) return null;
  try {
    return JSON.parse(raw) as T;
  } catch {
    return null;
  }
}

export const loadToken = (): string | null => get(KEY.token);
export const loadPlayer = (): PlayerDto | null => getJson<PlayerDto>(KEY.player);

export function saveAccount(token: string, player: PlayerDto) {
  set(KEY.token, token);
  set(KEY.player, JSON.stringify(player));
  set(KEY.registration, null);
  set(KEY.pairing, null);
  set(KEY.signedOut, null);
}

export function savePlayer(player: PlayerDto) {
  set(KEY.player, JSON.stringify(player));
}

/** Forgets the account; [unknown] when the server no longer knew the token (First start then says so). */
export function clearAccount(unknown = true) {
  set(KEY.token, null);
  set(KEY.player, null);
  set(KEY.camera, null);
  set(KEY.signedOut, unknown ? "unknown" : null);
  // A new account here gets the map's question about notifications again, and its own recaps
  set(KEY.pushAsked, null);
  set(KEY.recapSeen, null);
  set(KEY.monthStartSeen, null);
  set(KEY.takenSeen, null);
  set(KEY.visitSeen, null);
  set(KEY.stampSeen, null);
  set(KEY.agingSeen, null);
  set(KEY.agingQuiet, null);
}

/** The server forgot this device's token: First start says so once. */
export const wasSignedOut = (): boolean => get(KEY.signedOut) === "unknown";

/** A registration attempt: a repeat with the same id, name and colour within an hour returns the same player. */
export interface RegistrationAttempt {
  id: string;
  name: string;
  colorIndex: number;
}

export const loadRegistration = (): RegistrationAttempt | null => getJson<RegistrationAttempt>(KEY.registration);
export const saveRegistration = (a: RegistrationAttempt | null) => set(KEY.registration, a ? JSON.stringify(a) : null);

/** A pairing attempt: a repeat with the same id and code gets the same player, so a lost answer keeps the code. */
export interface PairingAttempt {
  id: string;
  code: string;
}

export const loadPairing = (): PairingAttempt | null => getJson<PairingAttempt>(KEY.pairing);
export const savePairing = (a: PairingAttempt | null) => set(KEY.pairing, a ? JSON.stringify(a) : null);

export interface SavedCamera {
  lon: number;
  lat: number;
  zoom: number;
}

export const loadCamera = (): SavedCamera | null => getJson<SavedCamera>(KEY.camera);
export const saveCamera = (c: SavedCamera) => set(KEY.camera, JSON.stringify(c));

/** "Continue in the browser" was chosen on the install page. */
export const loadBrowserOk = (): boolean => get(KEY.browserOk) === "1";
export const saveBrowserOk = () => set(KEY.browserOk, "1");

/** The map's question about notifications was answered (Turn on or Not now): it does not come back. */
export const loadPushAsked = (): boolean => get(KEY.pushAsked) === "1";
export const savePushAsked = () => set(KEY.pushAsked, "1");

/** The newest season ("2026-11") whose recap opened by itself here (or was passed over): older ones do not. */
export const loadRecapSeen = (): string | null => get(KEY.recapSeen);
export const saveRecapSeen = (season: string) => set(KEY.recapSeen, season);

/** The newest season whose new month's card was put away here. */
export const loadMonthStartSeen = (): string | null => get(KEY.monthStartSeen);
export const saveMonthStartSeen = (season: string) => set(KEY.monthStartSeen, season);

/** The newest What's new entry seen in this browser; 0 when it played before there were any. Outlives the account. */
export const loadWhatsNewSeen = (): number => Number(get(KEY.whatsNewSeen)) || 0;
export const saveWhatsNewSeen = (id: number) => set(KEY.whatsNewSeen, String(Math.max(id, loadWhatsNewSeen())));

/** Feedback mode (rule 16): on unless switched off in this browser's settings. */
export const loadFeedbackOn = (): boolean => get(KEY.feedbackOff) !== "1";
export const saveFeedbackOn = (on: boolean) => set(KEY.feedbackOff, on ? null : "1");

/** The newest claim this device looked at for land taken from [playerId] (another player's baseline counts as none). */
export function loadTakenSeen(playerId: string): number | null {
  const saved = getJson<{ playerId: string; seq: number }>(KEY.takenSeen);
  return saved?.playerId === playerId && typeof saved.seq === "number" ? saved.seq : null;
}

export const saveTakenSeen = (playerId: string, seq: number) => set(KEY.takenSeen, JSON.stringify({ playerId, seq }));

/** The map as last looked at on this device: when, and the newest claim it knew then. */
export interface VisitMark {
  atMs: number;
  claimSeq: number;
}

export function loadVisitMark(playerId: string): VisitMark | null {
  const saved = getJson<VisitMark & { playerId: string }>(KEY.visitSeen);
  if (saved?.playerId !== playerId || typeof saved.atMs !== "number" || typeof saved.claimSeq !== "number") return null;
  return { atMs: saved.atMs, claimSeq: saved.claimSeq };
}

export const saveVisitMark = (playerId: string, mark: VisitMark) =>
  set(KEY.visitSeen, JSON.stringify({ playerId, ...mark }));

/** The newest claim this device's map showed (Look > Motion): claims after it stamp in. */
export function loadStampSeen(playerId: string): number | null {
  const saved = getJson<{ playerId: string; seq: number }>(KEY.stampSeen);
  return saved?.playerId === playerId && typeof saved.seq === "number" ? saved.seq : null;
}

export const saveStampSeen = (playerId: string, seq: number) => set(KEY.stampSeen, JSON.stringify({ playerId, seq }));

/** When this device's map last showed the aging steps of its land (Look > Motion, ms): land that stepped down since fades. */
export function loadAgingSeen(playerId: string): number | null {
  const saved = getJson<{ playerId: string; ms: number }>(KEY.agingSeen);
  return saved?.playerId === playerId && typeof saved.ms === "number" ? saved.ms : null;
}

export const saveAgingSeen = (playerId: string, ms: number) => set(KEY.agingSeen, JSON.stringify({ playerId, ms }));

/** The land [playerId] lets age, by what it ages from (AgingStepDto.fromMs): the map tells no step of it. */
export function loadAgingQuiet(playerId: string): number[] {
  const saved = getJson<{ playerId: string; fromMs: number[] }>(KEY.agingQuiet);
  return saved?.playerId === playerId && Array.isArray(saved.fromMs) ? saved.fromMs : [];
}

export const saveAgingQuiet = (playerId: string, fromMs: number[]) =>
  set(KEY.agingQuiet, JSON.stringify({ playerId, fromMs }));

/** The map tells of land about to age (You): on unless switched off in this browser. */
export const loadAgingOn = (): boolean => get(KEY.agingOff) !== "1";
export const saveAgingOn = (on: boolean) => set(KEY.agingOff, on ? null : "1");
