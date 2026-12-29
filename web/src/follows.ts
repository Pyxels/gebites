// Whom I follow (rule 45), one state for the bell on a player's card and the page Followed players. A switch turns at
// once; the taps are sent one after the other in their order, as each may change what the one before did.
import { createContext } from "preact";
import { useContext, useEffect, useState } from "preact/hooks";
import type { Owners } from "./owners";
import type { PushState } from "./push";
import type { FollowsDto, PlayerDto } from "./types";

export interface Follows {
  /** The ids of the players I follow now. */
  players: ReadonlySet<string>;
  /** Whoever joins from now on is followed too; null on an older server, which knows only one player at a time. */
  newPlayers: boolean | null;
}

export type FollowTap =
  { kind: "player"; id: string; on: boolean } | { kind: "everyone"; on: boolean } | { kind: "new"; on: boolean };

/** The part of the API used here. */
export interface FollowApi {
  follows(): Promise<FollowsDto>;
  setFollow(playerId: string, follow: boolean): Promise<FollowsDto>;
  followEveryone(follow: boolean): Promise<FollowsDto>;
  followNewPlayers(follow: boolean): Promise<FollowsDto>;
}

const followsOf = (f: FollowsDto): Follows => ({
  players: new Set(f.players.map((p) => p.playerId)),
  newPlayers: f.newPlayers ?? null,
});

const same = (a: Follows, b: Follows) =>
  a.newPlayers === b.newPlayers && a.players.size === b.players.size && [...a.players].every((id) => b.players.has(id));

/** [f] once the server took [tap]; [others] are the ids of all players but me. */
function after(f: Follows, tap: FollowTap, others: string[]): Follows {
  switch (tap.kind) {
    case "new":
      return { ...f, newPlayers: tap.on };
    case "everyone":
      return { ...f, players: new Set(tap.on ? [...f.players, ...others] : []) };
    case "player": {
      const players = new Set(f.players);
      if (tap.on) players.add(tap.id);
      else players.delete(tap.id);
      return { ...f, players };
    }
  }
}

export interface FollowEvents {
  /** The ids of all players but me, as of now. */
  others: () => string[];
  /** The server took a tap that turned something on, and it still holds. */
  onFollowing: (tap: FollowTap) => void;
  /** The server did not take a tap: the switches turned back. */
  onFailed: () => void;
}

/** Whom I follow as the server last said, with the taps it has not answered yet. */
export class FollowStore {
  private known: Follows | null = null;
  /** Not answered yet, the first of them on its way. */
  private waiting: FollowTap[] = [];
  /** Goes up before and after each change: a list asked for before that may miss it. */
  private changes = 0;
  private closed = false;
  private readonly listeners = new Set<() => void>();

  constructor(
    private readonly api: FollowApi,
    private readonly events: FollowEvents,
  ) {}

  /** What to show; null while not known: then there is no bell and no page. */
  get shown(): Follows | null {
    if (!this.known) return null;
    const others = this.events.others();
    return this.waiting.reduce((f, tap) => after(f, tap, others), this.known);
  }

  subscribe(listener: () => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  /** Asks the server; a failure (an older one has no such route) keeps what is known. */
  async load(): Promise<void> {
    const changes = this.changes;
    try {
      const f = await this.api.follows();
      if (this.changes !== changes) return;
      this.known = followsOf(f);
      this.tell();
    } catch {
      // As it was
    }
  }

  /** Turns a switch; done once every tap waiting is answered. */
  async set(tap: FollowTap): Promise<void> {
    if (!this.known || this.closed) return;
    this.waiting = [...this.waiting, tap];
    this.tell();
    if (this.waiting.length > 1) return;
    while (this.waiting.length) {
      const next = this.waiting[0]!;
      this.changes++;
      try {
        this.known = followsOf(await this.send(next));
        this.changes++;
      } catch {
        this.fail();
        return;
      }
      if (this.closed) return;
      this.waiting = this.waiting.slice(1);
      this.tell();
      const now = this.shown!;
      // Not turned off again meanwhile
      if (next.on && same(after(now, next, this.events.others()), now)) this.events.onFollowing(next);
    }
  }

  /** This account is left: nothing still waiting may go out for the next one. */
  close() {
    this.closed = true;
    this.waiting = [];
  }

  private send(tap: FollowTap): Promise<FollowsDto> {
    switch (tap.kind) {
      case "new":
        return this.api.followNewPlayers(tap.on);
      case "everyone":
        return this.api.followEveryone(tap.on);
      case "player":
        return this.api.setFollow(tap.id, tap.on);
    }
  }

  /** Everything waiting goes, back to what the server last said; asked again, as it may have taken it all the same. */
  private fail() {
    if (this.closed) return;
    const before = this.shown!;
    this.waiting = [];
    this.tell();
    // Tapped back meanwhile: as it was, nothing to say
    if (!same(this.known!, before)) this.events.onFailed();
    void this.load();
  }

  private tell() {
    this.listeners.forEach((l) => l());
  }
}

export const FollowsContext = createContext<FollowStore | null>(null);

/** Whom I follow, asked for anew when this shows and when [key] changes; null while not known. */
export function useFollows(key?: unknown): { follows: Follows | null; set: (tap: FollowTap) => void } {
  const store = useContext(FollowsContext);
  const [, redraw] = useState(0);
  useEffect(() => store?.subscribe(() => redraw((n) => n + 1)), [store]);
  useEffect(() => void store?.load(), [store, key]);
  return { follows: store?.shown ?? null, set: (tap) => void store?.set(tap) };
}

/** The players but me, by name. */
export function otherPlayers(owners: Owners): PlayerDto[] {
  return owners
    .players()
    .filter((p) => p.id !== owners.me?.id)
    .sort((a, b) => a.name.localeCompare(b.name) || (a.id < b.id ? -1 : 1));
}

/** Every one of the [others] is followed; never without others. */
export function followsEveryone(f: Follows, others: PlayerDto[]): boolean {
  return others.length > 0 && others.every((p) => f.players.has(p.id));
}

/** Under "Followed players": the state in a few words; [others] null while the players are not loaded. */
export function followedLine(f: Follows, others: PlayerDto[] | null): string {
  const n = others ? others.filter((p) => f.players.has(p.id)).length : f.players.size;
  if (n === 0) return "Nobody";
  if (n === others?.length) return "Everyone";
  return n === 1 ? "1 player" : `${n} players`;
}

/**
 * What to say after following [name] (null: everyone): with notifications off here ([push]) that too, as only my
 * other devices tell me then.
 */
export function followingText(name: string | null, push: PushState): string {
  if (push === "on") return `You will hear when ${name ?? "anyone"} claims land`;
  return `Following ${name ?? "everyone"}. Notifications are off on this device.`;
}
