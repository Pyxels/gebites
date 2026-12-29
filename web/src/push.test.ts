import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "./api";
import {
  base64UrlToBytes,
  forgetPush,
  forgetPushOnServer,
  loadPushState,
  openMessageTarget,
  pushErrorText,
  pushStateOf,
  pushSupportOf,
  restorePushOnServer,
  resyncPush,
  sameKey,
  seenOnOpen,
  shouldAsk,
  takeOpenTarget,
  targetOf,
  targetOfHash,
  targetUrl,
  turnOffPush,
  turnOnPush,
  type PushDeps,
  type SubscriptionLike,
} from "./push";
import type { PushSubscriptionRequest } from "./types";

// 65 bytes like a real uncompressed P-256 key
const KEY = "BAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8gISIjJCUmJygpKissLS4vMDEyMzQ1Njc4OTo7PD0-P0A";
const OTHER = "BEECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8gISIjJCUmJygpKissLS4vMDEyMzQ1Njc4OTo7PD0-P0A";

type Sub = SubscriptionLike & { gone: boolean };

function subscription(endpoint: string, key: string | null = KEY): Sub {
  const sub = {
    endpoint,
    gone: false,
    options: { applicationServerKey: key ? base64UrlToBytes(key).buffer : null },
    toJSON: () => ({ endpoint, keys: { p256dh: "p-" + endpoint, auth: "a-" + endpoint } }),
    unsubscribe: async () => {
      sub.gone = true;
      return true;
    },
  };
  return sub;
}

/** A browser and server: [sub] the subscription the browser has, the calls the server got. */
function fake(
  more: {
    permission?: NotificationPermission;
    answer?: NotificationPermission;
    key?: string | null;
    sub?: Sub | null;
    noWorker?: boolean;
    put?: (s: PushSubscriptionRequest) => Promise<void>;
  } = {},
) {
  const calls: string[] = [];
  const state: { permission: NotificationPermission; sub: Sub | null; n: number } = {
    permission: more.permission ?? "default",
    sub: more.sub ?? null,
    n: 0,
  };
  const reg = {
    pushManager: {
      getSubscription: async () => (state.sub && !state.sub.gone ? state.sub : null),
      subscribe: async (o: PushSubscriptionOptionsInit) => {
        calls.push(`subscribe ${new Uint8Array(o.applicationServerKey as ArrayBuffer)[1]}`);
        state.sub = subscription(`https://push.example/${++state.n}`, null);
        return state.sub;
      },
    },
  };
  const deps: PushDeps = {
    support: () => "supported",
    permission: () => state.permission,
    requestPermission: async () => {
      calls.push("ask");
      state.permission = more.answer ?? "granted";
      return state.permission;
    },
    registration: async () => (more.noWorker ? null : reg),
    key: async () => (more.key === undefined ? KEY : more.key),
    put:
      more.put ??
      (async (s) => {
        calls.push(`put ${s.endpoint} ${s.p256dh} ${s.auth}`);
      }),
    remove: async (endpoint) => {
      calls.push(`delete ${endpoint}`);
    },
  };
  return { deps, calls, state };
}

describe("support", () => {
  const all = { serviceWorker: true, pushManager: true, notification: true, ios: false, standalone: false };

  it("needs the service worker, push and notifications", () => {
    expect(pushSupportOf(all)).toBe("supported");
    expect(pushSupportOf({ ...all, pushManager: false })).toBe("unsupported");
    expect(pushSupportOf({ ...all, notification: false })).toBe("unsupported");
  });

  it("on an iPhone or iPad only from the home screen", () => {
    expect(pushSupportOf({ ...all, ios: true, pushManager: false, notification: false })).toBe("install");
    expect(pushSupportOf({ ...all, ios: true, standalone: true })).toBe("supported");
    expect(pushSupportOf({ ...all, ios: true, standalone: true, pushManager: false })).toBe("unsupported");
  });
});

describe("the state", () => {
  const base = { key: KEY, support: "supported" as const, permission: "default" as const, subscribed: false };

  it("is nothing while the server does not push, whatever the browser", () => {
    expect(pushStateOf({ ...base, key: null })).toBe("server_off");
    expect(pushStateOf({ ...base, key: null, support: "install" })).toBe("server_off");
  });

  it("says why the browser cannot", () => {
    expect(pushStateOf({ ...base, support: "install" })).toBe("install");
    expect(pushStateOf({ ...base, support: "unsupported" })).toBe("unsupported");
  });

  it("is on only with the permission and a subscription", () => {
    expect(pushStateOf(base)).toBe("off");
    expect(pushStateOf({ ...base, permission: "granted" })).toBe("off");
    expect(pushStateOf({ ...base, subscribed: true })).toBe("off");
    expect(pushStateOf({ ...base, permission: "granted", subscribed: true })).toBe("on");
    expect(pushStateOf({ ...base, permission: "denied", subscribed: true })).toBe("blocked");
  });

  it("is loaded from the server and the browser", async () => {
    expect(await loadPushState(fake().deps)).toBe("off");
    expect(await loadPushState(fake({ key: null }).deps)).toBe("server_off");
    expect(await loadPushState(fake({ permission: "denied" }).deps)).toBe("blocked");
    expect(await loadPushState(fake({ permission: "granted", sub: subscription("e") }).deps)).toBe("on");
    expect(await loadPushState(fake({ permission: "granted", noWorker: true }).deps)).toBe("off");
  });

  it("fails when the server cannot be asked", async () => {
    const { deps } = fake();
    deps.key = () => Promise.reject(new ApiError(0, "network", "offline"));
    await expect(loadPushState(deps)).rejects.toThrow();
  });
});

describe("the map's question", () => {
  it("shows once land of mine shows, while Turn on would work, until answered", () => {
    expect(shouldAsk("off", false, true)).toBe(true);
    expect(shouldAsk("off", false, false)).toBe(false);
    expect(shouldAsk("off", true, true)).toBe(false);
    for (const s of ["on", "blocked", "server_off", "unsupported", "install", "loading", "failed"] as const) {
      expect(shouldAsk(s, false, true)).toBe(false);
    }
  });
});

describe("turning on", () => {
  it("asks first, then subscribes with the server's key and tells the server", async () => {
    const { deps, calls } = fake();
    expect(await turnOnPush(deps)).toBe("on");
    expect(calls).toEqual([
      "ask",
      "subscribe 1",
      "put https://push.example/1 p-https://push.example/1 a-https://push.example/1",
    ]);
  });

  it("stops at a no", async () => {
    const denied = fake({ answer: "denied" });
    expect(await turnOnPush(denied.deps)).toBe("blocked");
    expect(denied.calls).toEqual(["ask"]);
    const dismissed = fake({ answer: "default" });
    expect(await turnOnPush(dismissed.deps)).toBe("off");
  });

  it("subscribes anew when the key changed", async () => {
    const old = subscription("old", OTHER);
    const { deps, calls } = fake({ sub: old });
    expect(await turnOnPush(deps)).toBe("on");
    expect(old.gone).toBe(true);
    expect(calls[1]).toBe("subscribe 1");
  });

  it("keeps a subscription of the same key", async () => {
    const { deps, calls } = fake({ sub: subscription("same") });
    await turnOnPush(deps);
    expect(calls).toEqual(["ask", "put same p-same a-same"]);
  });

  it("drops the subscription when the server does not take it", async () => {
    const { deps, state } = fake({
      put: () => Promise.reject(new ApiError(400, "bad_subscription", "")),
    });
    await expect(turnOnPush(deps)).rejects.toThrow();
    expect(state.sub?.gone).toBe(true);
  });

  it("fails without a service worker", async () => {
    await expect(turnOnPush(fake({ noWorker: true }).deps)).rejects.toThrow();
  });
});

describe("turning off and signing out", () => {
  it("tells the server and drops the subscription", async () => {
    const sub = subscription("e");
    const { deps, calls } = fake({ permission: "granted", sub });
    expect(await turnOffPush(deps)).toBe("off");
    expect(calls).toEqual(["delete e"]);
    expect(sub.gone).toBe(true);
  });

  it("drops it also when the server cannot be reached", async () => {
    const sub = subscription("e");
    const { deps } = fake({ permission: "granted", sub });
    deps.remove = () => Promise.reject(new ApiError(0, "network", ""));
    expect(await turnOffPush(deps)).toBe("off");
    expect(sub.gone).toBe(true);
  });

  it("signing out: the server forgets first, the browser only once signed out, and nothing throws", async () => {
    const kept = subscription("e");
    const a = fake({ permission: "granted", sub: kept });
    expect(await forgetPushOnServer(a.deps)).toBe(kept);
    expect(a.calls).toEqual(["delete e"]);
    expect(kept.gone).toBe(false);
    // Signing out did not go through: the server takes it back
    await restorePushOnServer(kept, a.deps);
    expect(a.calls).toEqual(["delete e", "put e p-e a-e"]);
    await restorePushOnServer(null, a.deps);
    expect(a.calls.length).toBe(2);
    const sub = subscription("f");
    const b = fake({ permission: "granted", sub });
    await forgetPush(b.deps);
    expect(b.calls).toEqual([]);
    expect(sub.gone).toBe(true);
    const c = fake({ permission: "granted", sub: subscription("g") });
    c.deps.registration = () => Promise.reject(new Error("no"));
    await expect(forgetPushOnServer(c.deps)).resolves.toBeNull();
    await expect(forgetPush(c.deps)).resolves.toBeUndefined();
    const d = fake({ permission: "granted", put: () => Promise.reject(new Error("offline")) });
    await expect(restorePushOnServer(subscription("h"), d.deps)).resolves.toBeUndefined();
  });
});

describe("on start", () => {
  it("sends the subscription again", async () => {
    const { deps, calls } = fake({ permission: "granted", sub: subscription("e") });
    await resyncPush(deps);
    expect(calls).toEqual(["put e p-e a-e"]);
  });

  it("subscribes anew for a new server key", async () => {
    const old = subscription("old", OTHER);
    const { deps, calls } = fake({ permission: "granted", sub: old });
    await resyncPush(deps);
    expect(old.gone).toBe(true);
    expect(calls).toEqual([
      "subscribe 1",
      "put https://push.example/1 p-https://push.example/1 a-https://push.example/1",
    ]);
  });

  it("does nothing without the permission, a subscription or a pushing server", async () => {
    for (const f of [
      fake({ sub: subscription("e") }),
      fake({ permission: "granted" }),
      fake({ permission: "granted", sub: subscription("e"), key: null }),
    ]) {
      await resyncPush(f.deps);
      expect(f.calls).toEqual([]);
    }
  });
});

describe("keys", () => {
  it("reads base64url with and without padding", () => {
    expect([...base64UrlToBytes("-_8")]).toEqual([251, 255]);
    expect([...base64UrlToBytes("-_8=")]).toEqual([251, 255]);
    expect(base64UrlToBytes(KEY).length).toBe(65);
  });

  it("compares a subscription's key", () => {
    expect(sameKey(subscription("e", KEY), KEY)).toBe(true);
    expect(sameKey(subscription("e", OTHER), KEY)).toBe(false);
    expect(sameKey(subscription("e", null), KEY)).toBe(true);
  });
});

describe("where a notification leads", () => {
  it("reads the payload's target", () => {
    expect(targetOf({ screen: "run", runId: "r1" })).toEqual({ screen: "run", runId: "r1" });
    expect(targetOf({ screen: "leaderboard", season: "2026-11" })).toEqual({
      screen: "leaderboard",
      season: "2026-11",
    });
    expect(targetOf({ screen: "landmarks" })).toEqual({ screen: "landmarks" });
    expect(targetOf({ screen: "import" })).toEqual({ screen: "import" });
    // "November is final": its recap
    expect(targetOf({ screen: "recap", season: "2026-11" })).toEqual({ screen: "recap", season: "2026-11" });
    // A reaction to my photo: the landmark's card with it
    expect(targetOf({ screen: "landmark", landmarkId: "l1", pictureId: "p1" })).toEqual({
      screen: "landmark",
      landmarkId: "l1",
      pictureId: "p1",
    });
  });

  it("goes to the map for anything else", () => {
    expect(targetOf(null)).toEqual({ screen: "map" });
    expect(targetOf("run")).toEqual({ screen: "map" });
    expect(targetOf({ screen: "shop" })).toEqual({ screen: "map" });
    expect(targetOf({ screen: "run" })).toEqual({ screen: "map" });
    expect(targetOf({ screen: "landmark", pictureId: "p1" })).toEqual({ screen: "map" });
    expect(targetOf({ screen: "leaderboard", season: "Nov" })).toEqual({ screen: "leaderboard" });
  });

  it("goes through the address and back", () => {
    for (const t of [
      { screen: "map" },
      { screen: "run", runId: "a b/c" },
      { screen: "landmark", landmarkId: "l&1", pictureId: "p 1" },
      { screen: "leaderboard", season: "2026-11" },
      { screen: "import" },
      { screen: "recap", season: "2026-11" },
    ] as const) {
      const url = targetUrl(t);
      expect(url.startsWith("/#open=")).toBe(true);
      expect(targetOfHash(url.slice(1))).toEqual(t);
    }
    expect(targetOfHash("#polar=connected")).toBeNull();
    expect(targetOfHash("")).toBeNull();
  });

  it("reads the service worker's message", () => {
    expect(openMessageTarget({ type: "gebites-open", target: { screen: "landmarks" } })).toEqual({
      screen: "landmarks",
    });
    expect(openMessageTarget({ type: "other" })).toBeNull();
    expect(openMessageTarget(null)).toBeNull();
  });

  it("closes land taken and landmark notifications on open", () => {
    expect(seenOnOpen("taken-p2")).toBe(true);
    expect(seenOnOpen("landmark-l1")).toBe(true);
    expect(seenOnOpen("shared-r1")).toBe(false);
    expect(seenOnOpen("")).toBe(false);
  });
});

describe("taking the target from the address", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("takes it out of the address", () => {
    const replaceState = vi.fn();
    vi.stubGlobal("location", { hash: "#open=run&run=r1", pathname: "/", search: "" });
    vi.stubGlobal("history", { state: null, replaceState });
    expect(takeOpenTarget()).toEqual({ screen: "run", runId: "r1" });
    expect(replaceState).toHaveBeenCalledWith(null, "", "/");
  });

  it("leaves another address alone", () => {
    const replaceState = vi.fn();
    vi.stubGlobal("location", { hash: "#pair=abcd2345", pathname: "/", search: "" });
    vi.stubGlobal("history", { state: null, replaceState });
    expect(takeOpenTarget()).toBeNull();
    expect(replaceState).not.toHaveBeenCalled();
  });
});

describe("error words", () => {
  it("never shows a code", () => {
    expect(pushErrorText(new ApiError(0, "network", ""))).toMatch(/No connection/);
    expect(pushErrorText(new ApiError(404, "push_off", ""))).toMatch(/does not send/);
    expect(pushErrorText(new ApiError(400, "bad_subscription", ""))).toMatch(/refused/);
    expect(pushErrorText(new DOMException("denied", "NotAllowedError"))).toMatch(/browser/);
  });
});
