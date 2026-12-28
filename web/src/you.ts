// What the You screen's rows say.
import { formatClock, formatRunTime } from "./format";
import type { World } from "./world";

/** Under "Sync now": how syncing stands, "Last synced 21:47", with its day once that was not today. */
export function syncLine(
  world: Pick<World, "syncing" | "failed" | "lastOkMs">,
  nowMs: number = Date.now(),
  timeZone?: string,
): string {
  if (world.syncing) return "Syncing…";
  const at = world.lastOkMs;
  const day = (ms: number) => formatRunTime(ms, nowMs, timeZone).split(",")[0];
  const time =
    at == null ? null : day(at) === day(nowMs) ? formatClock(at, timeZone) : formatRunTime(at, nowMs, timeZone);
  if (world.failed) return time ? `Sync failed, last synced ${time}` : "Sync failed";
  return time ? `Last synced ${time}` : "Not synced yet";
}

/** Under "Devices": how many there are; nothing while that is not known. */
export function devicesLine(devices: unknown[] | null): string | undefined {
  if (!devices) return undefined;
  return devices.length > 1 ? `This one and ${devices.length - 1} more` : "Only this one";
}
