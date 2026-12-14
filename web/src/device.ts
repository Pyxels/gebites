// This device as the server lists it (concept, Devices): a short human name from the browser's user agent, whether it
// is an iPhone or iPad (where joining happens on the home screen), and the pairing code another device shows.

/** The server keeps labels up to this long (DeviceLimits.MAX_LABEL). */
export const MAX_LABEL = 40;

/** Characters of a pairing code (DeviceLimits.PAIRING_CODE_LENGTH). */
export const PAIRING_CODE_LENGTH = 8;

/** An iPhone, iPod or iPad, also an iPad that says it is a Mac (iPadOS asks for desktop sites) but has a touch screen. */
export function isIos(ua: string, maxTouchPoints = 0): boolean {
  return /iPhone|iPad|iPod/.test(ua) || (/Macintosh/.test(ua) && maxTouchPoints > 1);
}

/** Safari on an iPhone or iPad: not Chrome, Firefox, Edge or Opera, which say so in their user agent. */
export function isIosSafari(ua: string, maxTouchPoints = 0): boolean {
  return isIos(ua, maxTouchPoints) && !/CriOS|FxiOS|EdgiOS|OPiOS|GSA\//.test(ua);
}

function browserOf(ua: string): string | null {
  if (/Edg(e|A|iOS)?\//.test(ua)) return "Edge";
  if (/OPR\/|Opera/.test(ua)) return "Opera";
  if (/SamsungBrowser\//.test(ua)) return "Samsung Internet";
  if (/Firefox\/|FxiOS\//.test(ua)) return "Firefox";
  if (/Chrome\/|CriOS\/|Chromium\//.test(ua)) return "Chrome";
  if (/Safari\//.test(ua) && /Version\//.test(ua)) return "Safari";
  return null;
}

function systemOf(ua: string): string | null {
  if (/Windows/.test(ua)) return "Windows";
  if (/Android/.test(ua)) return "Android";
  if (/CrOS/.test(ua)) return "ChromeOS";
  if (/Macintosh|Mac OS X/.test(ua)) return "Mac";
  if (/Linux|X11/.test(ua)) return "Linux";
  return null;
}

/**
 * A short name for this device from its user agent, for the list of my devices: "iPhone", "iPad", "Firefox on
 * Linux", "Chrome on Windows", "Safari on Mac"; "Web browser" when nothing is known.
 */
export function deviceLabel(ua: string, maxTouchPoints = 0): string {
  let label: string;
  if (/iPhone/.test(ua)) label = "iPhone";
  else if (/iPod/.test(ua)) label = "iPod";
  else if (isIos(ua, maxTouchPoints)) label = "iPad";
  else {
    const browser = browserOf(ua);
    const system = systemOf(ua);
    label = system ? `${browser ?? "Web browser"} on ${system}` : (browser ?? "Web browser");
  }
  return label.slice(0, MAX_LABEL);
}

/** This device's label, from the browser it runs in. */
export function thisDeviceLabel(): string {
  return deviceLabel(navigator.userAgent, navigator.maxTouchPoints ?? 0);
}

/**
 * A pairing code as typed: letters and digits only, lower case as the server sends them, at most 8 (case, spaces and
 * dashes are ignored).
 */
export function normalizeCode(text: string): string {
  return text
    .replace(/[^0-9a-z]/gi, "")
    .toLowerCase()
    .slice(0, PAIRING_CODE_LENGTH);
}

/** A pairing code in two groups of four, "abcd efgh", for reading and typing. */
export function groupCode(text: string): string {
  const code = normalizeCode(text);
  return code.length > 4 ? `${code.slice(0, 4)} ${code.slice(4)}` : code;
}

/**
 * The pairing code of a link another device shows (`https://host/#pair=CODE`, also `?pair=CODE`), or null. The link
 * is opened on the new device, which then shows "I already play" with the code filled in.
 */
export function pairCodeOf(hash: string, search: string): string | null {
  const fromHash = new URLSearchParams(hash.replace(/^#/, "")).get("pair");
  const raw = fromHash ?? new URLSearchParams(search).get("pair");
  if (raw === null) return null;
  const code = normalizeCode(raw);
  return code ? code : null;
}

/** The pairing code of the address the app was opened at, taken out of the address (it works once anyway). */
export function takePairLink(): string | null {
  const code = pairCodeOf(location.hash, location.search);
  if (code === null) return null;
  const search = new URLSearchParams(location.search);
  search.delete("pair");
  const rest = search.toString();
  try {
    history.replaceState(history.state, "", location.pathname + (rest ? `?${rest}` : ""));
  } catch {
    // The address keeps the code: harmless
  }
  return code;
}
