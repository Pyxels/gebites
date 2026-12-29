// What the three cards over the map say (concept, Look > Dock): a run, a person and a piece of land. Pure.
import { formatDuration, formatHa, formatKm, formatPace, formatPoints, joinNames, ordinal } from "./format";
import { groupSegments, type Owner, type Owners } from "./owners";
import type { LandStoryDto, LonLat, PlayerEntryDto, PlayerViewDto, RunDetailDto } from "./types";

/** The card open over the map. */
export type MapCard =
  /** The story of the land at [at]; in history up to claim [seq]. */
  | { kind: "land"; at: LonLat; seq?: number }
  | { kind: "player"; id: string; selected: number | null }
  /** With [pictureId] (from a notification) that photo of it whole; [past]: as it was at history's moment. */
  | { kind: "landmark"; id: string; pictureId?: string; past?: boolean }
  /** My land about to age, behind the line under the header. */
  | { kind: "aging" }
  | null;

/** History closed: a card of its moment goes with it, one opened in its place (from a notification) stays. */
export function cardAfterHistory(card: MapCard): MapCard {
  const ofItsMoment = (card?.kind === "land" && card.seq != null) || (card?.kind === "landmark" && card.past);
  return ofItsMoment ? null : card;
}

/** A number and what it counts, under it. */
export interface Figure {
  value: string;
  label: string;
}

const namesOf = (ids: string[], owners: Owners) => joinNames(ids.map((id) => owners.resolve(id).name));

/** "Your run", "Tom's run" */
export const runOf = (o: { name: string; isMe: boolean }) => (o.isMe ? "Your run" : `${o.name}'s run`);

/** "Your land", "Tom's land", "You and Lena" for shared land. */
export function landOf(members: Owner[]): string {
  const [first] = members;
  if (members.length > 1 || !first) return joinNames(members.map((m) => m.name));
  return first.isMe ? "Your land" : `${first.name}'s land`;
}

/** A run's distance, times, pace and loops; what is not known, or a pause there was not, is left out. */
export function runFigures(run: RunDetailDto): Figure[] {
  const loops = run.loops ?? 0;
  const figures: Figure[] = [
    { value: formatKm(run.distanceM ?? 0), label: "km" },
    { value: formatDuration(run.movingMs ?? 0), label: "moving" },
  ];
  if (run.pausedMs) figures.push({ value: formatDuration(run.pausedMs), label: "paused" });
  if (run.paceMsPerKm != null)
    figures.push({ value: formatPace(run.paceMsPerKm).replace(" /km", ""), label: "per km" });
  if (run.mine || loops) figures.push({ value: String(loops), label: loops === 1 ? "loop" : "loops" });
  return figures;
}

/** The group bonus (rule 31) of land [runners] share: "+5 % group" with 2, up to "+20 % group"; null for one. */
export function groupBonusText(runners: number): string | null {
  return runners < 2 ? null : `+${5 * Math.min(4, runners - 1)} % group`;
}

/** A player's rank (left out without points), points and land. */
export function playerFigures(view: PlayerViewDto): Figure[] {
  const land = { value: formatHa(view.heldM2), label: "ha of land" };
  if (view.rank == null) return [land];
  const points = formatPoints(view.shownTenths ?? (view.points ?? 0) * 10);
  return [{ value: ordinal(view.rank), label: "rank" }, { value: points, label: "points" }, land];
}

/** "From You and Bob, with Cat", "With Cat", "Taken by You"; a loop closed by hand adds ", closed by hand". */
export function entryFacts(entry: PlayerEntryDto, owners: Owners): string | null {
  if (entry.kind === "loss") return `Taken by ${namesOf(entry.takers ?? [], owners) || "someone"}`;
  const parts = [
    entry.takenFrom?.length ? `from ${namesOf(entry.takenFrom, owners)}` : null,
    entry.sharedWith?.length ? `with ${namesOf(entry.sharedWith, owners)}` : null,
    entry.closedByHand ? "closed by hand" : null,
  ].filter((p): p is string => p !== null);
  const text = parts.join(", ");
  return text ? text[0]!.toUpperCase() + text.slice(1) : null;
}

/** A stretch of the strip on the land card: who held it for how long. */
export interface Hold {
  key: string;
  members: Owner[];
  /** "T", "You + L" */
  text: string;
  ms: number;
}

/** Who held the land of [story] until [nowMs], oldest first, its holders now last; empty for land nobody held before. */
export function holdsOf(story: LandStoryDto, owners: Owners, nowMs: number): Hold[] {
  if (!story.previous.length) return [];
  const all = [...story.previous, { owners: story.owners, fromMs: story.sinceMs, untilMs: nowMs }];
  return all
    .sort((a, b) => a.fromMs - b.fromMs)
    .map((h) => {
      const g = owners.group(h.owners);
      const text = groupSegments(g.members).join(" + ");
      return { key: `${g.key}-${h.fromMs}`, members: g.members, text, ms: Math.max(1, h.untilMs - h.fromMs) };
    });
}
