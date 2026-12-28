import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { readFileSync } from "node:fs";
import { UI_ICONS } from "./icons.gen";
import { loadWhatsNewSeen, saveWhatsNewSeen } from "./storage";
import {
  byVersion,
  ENTRIES,
  helpSection,
  NEWEST_ID,
  unseenEntries,
  shortVersion,
  whatsNewMore,
  whatsNewTitle,
  type WhatsNewEntry,
} from "./whatsNew";

const entry = (id: number, more: Partial<WhatsNewEntry> = {}): WhatsNewEntry => ({
  id,
  version: `0.${id}.0`,
  date: "2026-12-26",
  on: ["app", "web"],
  icon: "bell",
  title: `T${id}`,
  text: "Text.",
  ...more,
});

describe("what's new", () => {
  it("shows what came after the last entry seen, changed rules first", () => {
    const list = [entry(4), entry(3, { rule: true }), entry(2), entry(1)];
    expect(unseenEntries(list, 1).map((e) => e.id)).toEqual([3, 4, 2]);
    expect(unseenEntries(list, 4)).toEqual([]);
  });

  it("groups by version", () => {
    const list = [entry(3, { version: "0.2.0" }), entry(2, { version: "0.2.0" }), entry(1)];
    expect(byVersion(list).map((g) => [g.version, g.entries.map((e) => e.id)])).toEqual([
      ["0.2.0", [3, 2]],
      ["0.1.0", [1]],
    ]);
  });

  it("has the newest version first when a changed rule is older", () => {
    const list = [entry(3, { version: "0.17.0", rule: true }), entry(4, { version: "0.18.0" })];
    expect(byVersion(list).map((g) => g.version)).toEqual(["0.18.0", "0.17.0"]);
    expect(whatsNewTitle(list)).toBe("What's new in 0.18");
    expect(shortVersion("0.18.2")).toBe("0.18.2");
  });

  it("names the first and counts the rest", () => {
    expect(whatsNewMore([entry(1)])).toBeNull();
    expect(whatsNewMore([entry(3), entry(2), entry(1)])).toBe("and 2 more");
  });

  it("has only icons, screens and help sections the web app knows", () => {
    const help = readFileSync(new URL("./screens/HowItWorks.tsx", import.meta.url), "utf8");
    for (const e of ENTRIES) {
      expect(Object.keys(UI_ICONS)).toContain(e.icon);
      if (!e.open) continue;
      const section = helpSection(e.open);
      if (section) expect(help).toContain(`id: "${section}"`);
      else expect(["standings", "landmarks", "history", "import"]).toContain(e.open);
    }
    expect(NEWEST_ID).toBeGreaterThanOrEqual(ENTRIES[0]!.id);
  });
});

describe("the newest entry seen", () => {
  beforeEach(() => {
    const kept = new Map<string, string>();
    vi.stubGlobal("localStorage", {
      getItem: (k: string) => kept.get(k) ?? null,
      setItem: (k: string, v: string) => void kept.set(k, v),
      removeItem: (k: string) => void kept.delete(k),
    });
  });
  afterEach(() => vi.unstubAllGlobals());

  it("starts at none and never goes back", () => {
    expect(loadWhatsNewSeen()).toBe(0);
    saveWhatsNewSeen(5);
    saveWhatsNewSeen(3);
    expect(loadWhatsNewSeen()).toBe(5);
  });
});
