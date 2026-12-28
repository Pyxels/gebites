// What's new (rule 46): the highlights after an update, from the file the Android app has too (WhatsNew.kt). An entry's
// id counts up; this browser remembers the newest it showed (storage.ts).
import entries from "../../app/src/main/assets/whats-new.json";

/** The screen an entry's button opens; "how-…" is a section of "How it works". */
export type WhatsNewTarget =
  "standings" | "landmarks" | "history" | "import" | "how-landmarks" | "how-awards" | "how-points" | "how-loops";

export interface WhatsNewEntry {
  id: number;
  /** The release it comes with, like "0.18.0". */
  version: string;
  /** The day it was written, like "2026-12-26". */
  date: string;
  on: ("app" | "web")[];
  /** A changed game rule. */
  rule?: boolean;
  icon: string;
  title: string;
  text: string;
  open?: WhatsNewTarget;
}

const ALL = entries as WhatsNewEntry[];

/** Every entry for the web app, newest first. */
export const ENTRIES: WhatsNewEntry[] = ALL.filter((e) => e.on.includes("web"));

/** The newest entry, of either app. */
export const NEWEST_ID: number = Math.max(0, ...ALL.map((e) => e.id));

/** Those of [list] after [seen], changed rules first, else in their order. */
export function unseenEntries(list: WhatsNewEntry[], seen: number): WhatsNewEntry[] {
  const fresh = list.filter((e) => e.id > seen);
  return [...fresh.filter((e) => e.rule), ...fresh.filter((e) => !e.rule)];
}

/** [list] by version, newest first, each version's entries in the order they have. */
export function byVersion(list: WhatsNewEntry[]): { version: string; entries: WhatsNewEntry[] }[] {
  const groups = new Map<string, WhatsNewEntry[]>();
  for (const e of list) groups.set(e.version, [...(groups.get(e.version) ?? []), e]);
  const newest = (of: WhatsNewEntry[]) => Math.max(...of.map((e) => e.id));
  return [...groups]
    .map(([version, entries]) => ({ version, entries }))
    .sort((a, b) => newest(b.entries) - newest(a.entries));
}

/** A version as the player reads it: "0.18" for "0.18.0". */
export const shortVersion = (version: string): string => version.replace(/\.0$/, "");

/** The card's first line, so it reads as news of the app and not of the game: "What's new in 0.18", the newest. */
export function whatsNewTitle(list: WhatsNewEntry[]): string {
  const version = byVersion(list)[0]?.version;
  return version ? `What's new in ${shortVersion(version)}` : "What's new";
}

/** The card's second line: how many more there are than the first, null for none. */
export function whatsNewMore(list: WhatsNewEntry[]): string | null {
  return list.length > 1 ? `and ${list.length - 1} more` : null;
}

/** The section of "How it works" [target] opens, null for another screen. */
export function helpSection(target: WhatsNewTarget): string | null {
  return target.startsWith("how-") ? target.slice("how-".length) : null;
}

/** An entry's day at local midnight, so it shows as that day. */
export function entryMs(date: string): number {
  return new Date(`${date}T00:00:00`).getTime();
}
