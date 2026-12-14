// The list of my devices and the code that adds one, as the settings show them (concept rules 23 and 24).
import { formatRunTime, formatShortDay } from "./format";
import type { DeviceDto, PairingCodeDto } from "./types";

/** How long a pairing code works (DeviceLimits.PAIRING_VALID_MS). */
export const PAIRING_VALID_MS = 10 * 60 * 1000;

/** "This device" first, then the most recently used (or added). */
export function sortDevices(devices: DeviceDto[]): DeviceDto[] {
  const used = (d: DeviceDto) => d.lastSeenAtMs ?? d.createdAtMs;
  return [...devices].sort((a, b) => Number(!!b.current) - Number(!!a.current) || used(b) - used(a));
}

/** The line under a device's name: "This device", "Last used Dec 6, 21:47", or "Added Dec 6" when never seen. */
export function deviceLine(d: DeviceDto, nowMs: number = Date.now(), timeZone?: string): string {
  if (d.current) return "This device";
  if (d.lastSeenAtMs != null) return `Last used ${formatRunTime(d.lastSeenAtMs, nowMs, timeZone)}`;
  return `Added ${formatShortDay(d.createdAtMs, nowMs, timeZone)}`;
}

/**
 * Until when a code works on this device's clock: [untilMs] is the server's, so a clock that is off would count down
 * wrong; then the 10 minutes from receiving it count instead.
 */
export function localExpiry(code: PairingCodeDto, receivedAtMs: number): number {
  const left = code.untilMs - receivedAtMs;
  return left > 0 && left <= PAIRING_VALID_MS + 60_000 ? receivedAtMs + left : receivedAtMs + PAIRING_VALID_MS;
}
