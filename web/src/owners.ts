// Who is who, as app/src/main/kotlin/de/gebites/app/ui/Owners.kt: the own player shows as "You", an id nobody knows
// as "?" in the last palette colour.
import { initialOf } from "./format";
import { PLAYER_COLORS, playerColor, type PlayerColor } from "./palette";
import type { PlayerDto } from "./types";

export interface Owner {
  id: string;
  /** "You" for the own player. */
  name: string;
  colorIndex: number;
  isMe: boolean;
  color: PlayerColor;
}

export interface OwnerGroup {
  /** The owner ids joined, sorted: the same set gives the same key. */
  key: string;
  /** The own player first, then by name. */
  members: Owner[];
}

/** From this many members a badge shows the first and a count ("You+3"). */
export const GROUP_COUNT_FROM = 4;

export const YOU = "You";
const UNKNOWN_NAME = "?";

export class Owners {
  private readonly byId: Map<string, PlayerDto>;

  constructor(
    players: PlayerDto[],
    readonly me: PlayerDto | null,
  ) {
    this.byId = new Map(players.map((p) => [p.id, p]));
  }

  /** Every player known, with when they joined (when the server says). */
  players(): PlayerDto[] {
    return [...this.byId.values()];
  }

  resolve(id: string): Owner {
    if (this.me && id === this.me.id) {
      const colorIndex = this.byId.get(id)?.colorIndex ?? this.me.colorIndex;
      return { id, name: YOU, colorIndex, isMe: true, color: playerColor(colorIndex) };
    }
    const p = this.byId.get(id);
    if (!p) {
      const last = PLAYER_COLORS.length - 1;
      return { id, name: UNKNOWN_NAME, colorIndex: last, isMe: false, color: playerColor(last) };
    }
    return { id, name: p.name, colorIndex: p.colorIndex, isMe: false, color: playerColor(p.colorIndex) };
  }

  group(ids: string[]): OwnerGroup {
    const members = ids.map((id) => this.resolve(id));
    members.sort((a, b) => {
      if (a.isMe !== b.isMe) return a.isMe ? -1 : 1;
      const an = a.name.toLowerCase();
      const bn = b.name.toLowerCase();
      if (an !== bn) return an < bn ? -1 : 1;
      return a.id < b.id ? -1 : a.id > b.id ? 1 : 0;
    });
    return { key: groupKey(ids), members };
  }
}

export function groupKey(ids: string[]): string {
  return [...ids].sort().join("+");
}

/** The parts of a group's badge: "You" or the initial each; from [GROUP_COUNT_FROM] the first and the others' count. */
export function groupSegments(members: Owner[]): string[] {
  const parts = members.map((m) => (m.isMe ? YOU : initialOf(m.name)));
  return members.length >= GROUP_COUNT_FROM ? [parts[0]!, String(members.length - 1)] : parts;
}

/** The names of a group as a sentence would use them: "You", "You and Lena". */
export function groupNames(group: OwnerGroup): string[] {
  return group.members.map((m) => m.name);
}
