import { describe, expect, it } from "vitest";
import { deviceLabel, groupCode, isIos, isIosSafari, MAX_LABEL, normalizeCode, pairCodeOf } from "./device";
import { deviceLine, localExpiry, PAIRING_VALID_MS, sortDevices } from "./deviceList";

const UA = {
  iphone:
    "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1",
  iphoneChrome:
    "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/131.0.6778.73 Mobile/15E148 Safari/604.1",
  ipad: "Mozilla/5.0 (iPad; CPU OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1",
  // iPadOS asks for desktop sites: it says Mac, only its touch points give it away
  ipadAsMac:
    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Safari/605.1.15",
  firefoxLinux: "Mozilla/5.0 (X11; Linux x86_64; rv:133.0) Gecko/20100101 Firefox/133.0",
  chromeWindows:
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
  edgeWindows:
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.2903.70",
  chromeAndroid:
    "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
  chromeMac:
    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
  chromeOs:
    "Mozilla/5.0 (X11; CrOS x86_64 14541.0.0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
  firefoxMac: "Mozilla/5.0 (Macintosh; Intel Mac OS X 14.7; rv:133.0) Gecko/20100101 Firefox/133.0",
  operaWindows:
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36 OPR/115.0.0.0",
};

describe("device label", () => {
  it("names phones and tablets by what they are", () => {
    expect(deviceLabel(UA.iphone)).toBe("iPhone");
    expect(deviceLabel(UA.iphoneChrome)).toBe("iPhone");
    expect(deviceLabel(UA.ipad)).toBe("iPad");
    expect(deviceLabel(UA.ipadAsMac, 5)).toBe("iPad");
  });

  it("names computers by browser and system", () => {
    expect(deviceLabel(UA.firefoxLinux)).toBe("Firefox on Linux");
    expect(deviceLabel(UA.chromeWindows)).toBe("Chrome on Windows");
    expect(deviceLabel(UA.edgeWindows)).toBe("Edge on Windows");
    expect(deviceLabel(UA.ipadAsMac, 0)).toBe("Safari on Mac");
    expect(deviceLabel(UA.chromeMac)).toBe("Chrome on Mac");
    expect(deviceLabel(UA.firefoxMac)).toBe("Firefox on Mac");
    expect(deviceLabel(UA.chromeOs)).toBe("Chrome on ChromeOS");
    expect(deviceLabel(UA.operaWindows)).toBe("Opera on Windows");
    expect(deviceLabel(UA.chromeAndroid)).toBe("Chrome on Android");
  });

  it("falls back to a web browser", () => {
    expect(deviceLabel("")).toBe("Web browser");
    expect(deviceLabel("curl/8.0")).toBe("Web browser");
    expect(deviceLabel("SomeBrowser (X11; Linux x86_64)")).toBe("Web browser on Linux");
    expect(deviceLabel("Mozilla/5.0 Firefox/133.0")).toBe("Firefox");
  });

  it("stays short", () => {
    for (const ua of Object.values(UA)) expect(deviceLabel(ua, 5).length).toBeLessThanOrEqual(MAX_LABEL);
  });
});

describe("iOS", () => {
  it("finds iPhones and iPads, also an iPad that says Mac", () => {
    expect(isIos(UA.iphone)).toBe(true);
    expect(isIos(UA.ipad)).toBe(true);
    expect(isIos(UA.ipadAsMac, 5)).toBe(true);
    expect(isIos(UA.ipadAsMac, 0)).toBe(false);
    expect(isIos(UA.chromeAndroid, 5)).toBe(false);
  });

  it("tells Safari from the other browsers there", () => {
    expect(isIosSafari(UA.iphone)).toBe(true);
    expect(isIosSafari(UA.ipadAsMac, 5)).toBe(true);
    expect(isIosSafari(UA.iphoneChrome)).toBe(false);
    expect(isIosSafari(UA.firefoxMac, 0)).toBe(false);
  });
});

describe("pairing code", () => {
  it("ignores case, spaces and dashes", () => {
    expect(normalizeCode(" abcd efgh ")).toBe("abcdefgh");
    expect(normalizeCode("ab-cd-ef-gh-jk")).toBe("abcdefgh");
  });

  it("shows in two groups", () => {
    expect(groupCode("abcdefgh")).toBe("abcd efgh");
    expect(groupCode("abcde")).toBe("abcd e");
    expect(groupCode("abc")).toBe("abc");
    expect(groupCode("")).toBe("");
  });

  it("comes from the link in the hash or the query", () => {
    expect(pairCodeOf("#pair=abcd2345", "")).toBe("abcd2345");
    expect(pairCodeOf("", "?pair=ABCD%202345")).toBe("abcd2345");
    expect(pairCodeOf("#pair=WXYZ2345", "?pair=ABCD2345")).toBe("wxyz2345");
    expect(pairCodeOf("", "")).toBeNull();
    expect(pairCodeOf("#pair=", "")).toBeNull();
    expect(pairCodeOf("#other=1", "?x=2")).toBeNull();
  });
});

describe("my devices", () => {
  const at = Date.UTC(2026, 11, 6, 20, 47);
  const BERLIN = "Europe/Berlin";

  it("says when a device was used", () => {
    expect(deviceLine({ id: "a", label: "Pixel 8", createdAtMs: at, current: true }, at, BERLIN)).toBe("This device");
    expect(deviceLine({ id: "a", label: "Pixel 8", createdAtMs: 0, lastSeenAtMs: at }, at, BERLIN)).toBe(
      "Last used Dec 6, 21:47",
    );
    expect(deviceLine({ id: "a", label: "Pixel 8", createdAtMs: at }, at, BERLIN)).toBe("Added Dec 6");
  });

  it("lists this device first, then the latest used", () => {
    const list = sortDevices([
      { id: "old", label: "a", createdAtMs: 1 },
      { id: "new", label: "b", createdAtMs: 1, lastSeenAtMs: 50 },
      { id: "me", label: "c", createdAtMs: 1, lastSeenAtMs: 10, current: true },
      { id: "mid", label: "d", createdAtMs: 20 },
    ]);
    expect(list.map((d) => d.id)).toEqual(["me", "new", "mid", "old"]);
  });

  it("counts a code down on this device's clock", () => {
    expect(localExpiry({ code: "X", untilMs: at + 9 * 60_000 }, at)).toBe(at + 9 * 60_000);
    // A clock far off: the 10 minutes from receiving it
    expect(localExpiry({ code: "X", untilMs: at - 60_000 }, at)).toBe(at + PAIRING_VALID_MS);
    expect(localExpiry({ code: "X", untilMs: at + 3_600_000 }, at)).toBe(at + PAIRING_VALID_MS);
  });
});
