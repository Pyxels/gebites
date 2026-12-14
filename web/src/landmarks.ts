// Landmark rules the web app checks before it asks the server (core's Landmarks.kt; the server enforces them all),
// and the app's texts for the server's refusals.
import { ApiError } from "./api";
import { distanceM } from "./map/features";
import type { LandmarkDto, LonLat } from "./types";

export const MAX_NAME_CHARS = 40;
export const YES_VOTES = 2;
export const EXPIRES_AFTER_MS = 7 * 24 * 60 * 60 * 1000;
export const MIN_DISTANCE_M = 300;
export const MAX_PENDING = 3;
export const LANDMARK_HA = 20;

export const stateOf = (l: LandmarkDto) => l.state ?? "pending";
export const expiresAtMs = (l: LandmarkDto) => l.proposedAtMs + EXPIRES_AFTER_MS;
export const yesVotes = (l: LandmarkDto) => (l.votes ?? []).filter((v) => v.yes).length;
export const myVote = (l: LandmarkDto, meId: string) => (l.votes ?? []).find((v) => v.playerId === meId);

/** Pending proposals of others I have not voted on, expiring first: the Landmarks button counts them. */
export function needsMyVote(landmarks: LandmarkDto[], meId: string): LandmarkDto[] {
  return landmarks
    .filter((l) => stateOf(l) === "pending" && l.proposedBy !== meId && !myVote(l, meId))
    .sort((a, b) => expiresAtMs(a) - expiresAtMs(b));
}

/** Pending proposals of others I voted on, expiring first. */
export function votedByMe(landmarks: LandmarkDto[], meId: string): LandmarkDto[] {
  return landmarks
    .filter((l) => stateOf(l) === "pending" && l.proposedBy !== meId && !!myVote(l, meId))
    .sort((a, b) => expiresAtMs(a) - expiresAtMs(b));
}

export function myPending(landmarks: LandmarkDto[], meId: string): LandmarkDto[] {
  return landmarks.filter((l) => stateOf(l) === "pending" && l.proposedBy === meId);
}

/** Where a new landmark may not go: [null] when [at] is allowed, else the reason the pin shows. */
export function pickRefusal(at: LonLat, landmarks: LandmarkDto[], meId: string): string | null {
  let nearest: { l: LandmarkDto; d: number } | null = null;
  for (const l of landmarks) {
    const state = stateOf(l);
    // Expired ones keep only their proposer away (the server sends a player's own lately expired ones)
    if (state === "expired" && l.proposedBy !== meId) continue;
    const d = distanceM(at, [l.lon, l.lat]);
    if (d < MIN_DISTANCE_M && (!nearest || d < nearest.d)) nearest = { l, d };
  }
  if (!nearest) return null;
  return stateOf(nearest.l) === "expired"
    ? `Too close to your expired ${nearest.l.name}`
    : `Too close to ${nearest.l.name}`;
}

/** A landmark name as the server stores it, or null when it has not 1 to 40 visible characters. */
export function cleanLandmarkName(raw: string): string | null {
  const name = raw.normalize("NFKC").replace(/\s+/g, " ").trim();
  const length = [...name].length;
  if (length < 1 || length > MAX_NAME_CHARS) return null;
  // Invisible format characters (zero width, direction overrides) and controls
  if (/[\p{Cf}\p{Cc}\p{Co}\p{Cn}]/u.test(name)) return null;
  return name;
}

export const tooManyText = (n: number) =>
  n === 1
    ? `You have ${n} proposal waiting. Propose another once it is approved or expired.`
    : `You have ${n} proposals waiting. Propose another once one is approved or expired.`;

/** The text for a refused proposal; null when it got no answer (it may have arrived: Retry sends it again). */
export function proposeError(e: unknown): string | null {
  if (!(e instanceof ApiError) || e.network || e.status >= 500) return null;
  switch (e.code) {
    case "too_close":
      return "Too close to another landmark or proposal by now. Cancel and pick a spot farther away.";
    case "too_many_pending":
      return `You have ${MAX_PENDING} proposals waiting already. Propose another once one is approved or expired.`;
    case "bad_name":
      return `The server did not take this name. Use 1 to ${MAX_NAME_CHARS} visible characters.`;
    case "bad_icon":
      return "The server does not know this icon. Pick another one.";
    case "bad_position":
      return "No landmark can go at this spot.";
    default:
      return e.message ? `That did not work: ${e.message}` : "That did not work. Try again later.";
  }
}

/** The text for a refused vote. */
export function voteError(e: unknown): string {
  if (!(e instanceof ApiError) || e.network || e.status >= 500)
    return "No answer from the server. Your vote was not sent.";
  switch (e.code) {
    case "not_pending":
      return "This proposal is no longer open: it was approved or expired meanwhile.";
    case "own_proposal":
      return "You cannot vote on your own proposal.";
    case "no_landmark":
      return "This proposal is gone.";
    default:
      return "That did not work. Try again later.";
  }
}
