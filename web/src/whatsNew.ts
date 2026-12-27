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

/** [list] by version, newest first, for the settings' list of all. */
export function byVersion(list: WhatsNewEntry[]): { version: string; entries: WhatsNewEntry[] }[] {
  const groups = new Map<string, WhatsNewEntry[]>();
  for (const e of list) groups.set(e.version, [...(groups.get(e.version) ?? []), e]);
  return [...groups].map(([version, entries]) => ({ version, entries }));
}

/** The card's line: the first title and how many more. */
export function whatsNewLine(list: WhatsNewEntry[]): string {
  const first = list[0]?.title ?? "";
  return list.length > 1 ? `${first}, and ${list.length - 1} more` : first;
}

/** The section of "How it works" [target] opens, null for another screen. */
export function helpSection(target: WhatsNewTarget): string | null {
  return target.startsWith("how-") ? target.slice("how-".length) : null;
}

/** An entry's day at local midnight, so it shows as that day. */
export function entryMs(date: string): number {
  return new Date(`${date}T00:00:00`).getTime();
}
