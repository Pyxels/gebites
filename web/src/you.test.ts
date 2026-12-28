import { describe, expect, it } from "vitest";
import { devicesLine, syncLine } from "./you";

const at = (iso: string) => Date.parse(iso);
const NOW = at("2026-12-28T20:50:00Z");
const line = (w: Partial<Parameters<typeof syncLine>[0]>) =>
  syncLine({ syncing: false, failed: false, lastOkMs: null, ...w }, NOW, "Europe/Berlin");

describe("the You screen", () => {
  it("says how syncing stands", () => {
    expect(line({})).toBe("Not synced yet");
    expect(line({ lastOkMs: at("2026-12-28T20:47:00Z") })).toBe("Last synced 21:47");
    expect(line({ lastOkMs: at("2026-12-27T20:47:00Z") })).toBe("Last synced Dec 27, 21:47");
    expect(line({ lastOkMs: at("2026-12-28T20:47:00Z"), failed: true })).toBe("Sync failed, last synced 21:47");
    expect(line({ failed: true })).toBe("Sync failed");
    expect(line({ failed: true, syncing: true })).toBe("Syncing…");
  });

  it("counts my devices", () => {
    expect(devicesLine(null)).toBeUndefined();
    expect(devicesLine([1])).toBe("Only this one");
    expect(devicesLine([1, 2, 3])).toBe("This one and 2 more");
  });
});
