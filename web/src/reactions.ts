// Reactions to landmark photos (rule 47): one state for a photo's chips on a landmark's card and full screen. A tap
// changes the chips at once and goes to the server; when it does not take it they turn back.
import { createContext } from "preact";
import { useContext, useEffect, useState } from "preact/hooks";
import { ApiError, type Fresh } from "./api";
import { joinNames } from "./format";
import type { Owners } from "./owners";
import type { PhotoReactionsDto } from "./types";

/** The emojis in the order they show, as `Reaction` in core: the server knows the keys, a screen reader the names. */
export const REACTIONS = [
  { key: "heart", emoji: "\u2764\uFE0F", name: "Heart" },
  { key: "laugh", emoji: "\u{1F602}", name: "Laughing" },
  { key: "fire", emoji: "\u{1F525}", name: "Fire" },
  { key: "wow", emoji: "\u{1F62E}", name: "Wow" },
  { key: "clap", emoji: "\u{1F44F}", name: "Applause" },
  { key: "muscle", emoji: "\u{1F4AA}", name: "Strong" },
] as const;

export type ReactionKey = (typeof REACTIONS)[number]["key"];

/** Who reacted with which emoji to a picture, the first to react first: player id to key. */
export type PhotoReactions = ReadonlyMap<string, ReactionKey>;

/** The part of the API used here. */
export interface ReactionApi {
  reactions(etag: string | null): Promise<Fresh<PhotoReactionsDto[]>>;
  react(pictureId: string, emoji: ReactionKey | null): Promise<PhotoReactionsDto>;
}

export const NO_REACTIONS: PhotoReactions = new Map();

/** Those taken back (only the adder's devices hear of them) and emojis of a newer server stay out. */
const reactionsOf = (dto: PhotoReactionsDto): PhotoReactions =>
  new Map(
    dto.reactions.flatMap((r) => {
      const known = REACTIONS.find((x) => x.key === r.emoji);
      return known ? [[r.playerId, known.key] as const] : [];
    }),
  );

/** What the server last said about reactions, with my taps it has not answered yet. */
export class ReactionStore {
  private known: ReadonlyMap<string, PhotoReactions> | null = null;
  private etag: string | null = null;
  /** My reaction to a picture as tapped, until the server has it (null: none). */
  private readonly wanted = new Map<string, ReactionKey | null>();
  /** The pictures a tap is on its way for: one at a time each, so the last tap is what the server ends up with. */
  private readonly sending = new Set<string>();
  /** Goes up with each answer to a tap: a list asked for before may miss it. */
  private changes = 0;
  private closed = false;
  private readonly listeners = new Set<() => void>();

  constructor(
    private readonly api: ReactionApi,
    private readonly meId: string,
    /** The server did not take a tap: the chips turned back. */
    private readonly onFailed: (e: unknown) => void,
  ) {}

  /** The reactions to [pictureId]; null while not known (an older server has none): then nothing shows. */
  of(pictureId: string): PhotoReactions | null {
    if (!this.known) return null;
    const known = this.known.get(pictureId) ?? NO_REACTIONS;
    const mine = this.wanted.get(pictureId);
    if (mine === undefined || mine === (known.get(this.meId) ?? null)) return known;
    const shown = new Map(known);
    if (mine === null) shown.delete(this.meId);
    else shown.set(this.meId, mine);
    return shown;
  }

  subscribe(listener: () => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  /** Asks the server for what changed; without an answer all stays, a server that knows no reactions has none. */
  async load(): Promise<void> {
    const changes = this.changes;
    try {
      const f = await this.api.reactions(this.etag);
      // A tap was answered or is on its way: the next load has it
      if (!f.changed || this.changes !== changes || this.closed) return;
      this.etag = f.etag;
      this.known = new Map(f.value.map((p) => [p.pictureId, reactionsOf(p)]));
    } catch (e) {
      if (!(e instanceof ApiError) || e.status !== 404) return;
      this.known = null;
      this.etag = null;
    }
    this.tell();
  }

  /** A tap on [key] for [pictureId]: my reaction now, or taken back when it was already. */
  async tap(pictureId: string, key: ReactionKey): Promise<void> {
    const shown = this.of(pictureId);
    if (!shown || this.closed) return;
    this.wanted.set(pictureId, shown.get(this.meId) === key ? null : key);
    this.tell();
    if (this.sending.has(pictureId)) return;
    this.sending.add(pictureId);
    try {
      while (this.wanted.has(pictureId)) {
        const mine = this.wanted.get(pictureId)!;
        const answer = await this.api.react(pictureId, mine);
        if (this.closed) return;
        this.changes++;
        this.known = new Map(this.known ?? []).set(pictureId, reactionsOf(answer));
        // A list that came meanwhile may be newer than this answer: the next load gets it again
        this.etag = null;
        // Not tapped again meanwhile
        if (this.wanted.get(pictureId) === mine) this.wanted.delete(pictureId);
        this.tell();
      }
    } catch (e) {
      if (this.closed) return;
      this.changes++;
      const before = this.of(pictureId)?.get(this.meId);
      this.wanted.delete(pictureId);
      this.tell();
      // Tapped back meanwhile: as it was, nothing to say
      if (this.of(pictureId)?.get(this.meId) !== before) this.onFailed(e);
      // It may have taken it all the same
      this.etag = null;
      void this.load();
    } finally {
      this.sending.delete(pictureId);
    }
  }

  /** This account is left: nothing goes out for the next one, and no answer shows. */
  close() {
    this.closed = true;
    this.wanted.clear();
  }

  private tell() {
    this.listeners.forEach((l) => l());
  }
}

export const ReactionsContext = createContext<ReactionStore | null>(null);

/** The reactions to a picture as they show now, and a tap on an emoji; null reactions: show nothing of them. */
export function useReactions(pictureId: string): {
  reactions: PhotoReactions | null;
  tap: (key: ReactionKey) => void;
} {
  const store = useContext(ReactionsContext);
  const [, redraw] = useState(0);
  useEffect(() => store?.subscribe(() => redraw((n) => n + 1)), [store]);
  return { reactions: store?.of(pictureId) ?? null, tap: (key) => void store?.tap(pictureId, key) };
}

/** A photo's chip: an emoji, who chose it, and whether I am among them. */
export interface ReactionChip {
  key: ReactionKey;
  emoji: string;
  name: string;
  players: string[];
  mine: boolean;
}

/** The chips of a photo, in the emojis' order. */
export function chipsOf(reactions: PhotoReactions, meId: string): ReactionChip[] {
  return REACTIONS.map((r) => {
    const players = [...reactions].filter(([, key]) => key === r.key).map(([id]) => id);
    return { ...r, players, mine: players.includes(meId) };
  }).filter((c) => c.players.length > 0);
}

/** What a screen reader says for a chip: "Heart, 2 reactions, one is yours". */
export function chipLabel(c: ReactionChip): string {
  const n = c.players.length;
  if (n === 1) return `${c.name}, ${c.mine ? "your reaction" : "1 reaction"}`;
  return `${c.name}, ${n} reactions${c.mine ? ", one is yours" : ""}`;
}

/** Who chose a chip's emoji: "You, Tom and Lena". */
export function reactedNames(c: ReactionChip, owners: Owners): string {
  const others = c.players.filter((id) => id !== owners.me?.id).map((id) => owners.resolve(id).name);
  return joinNames(c.mine ? ["You", ...others] : others);
}
