// Web Push: whether this browser can be told things (on an iPhone or iPad only from the home screen), turning it on
// from a tap and off again, sending the subscription to the server again on every start, and where a notification
// leads. The service worker's part is public/push-sw.js; what is pushed the server decides.
import { useEffect, useRef, useState } from "preact/hooks";
import { api, ApiError } from "./api";
import { isIos } from "./device";
import { isStandalone } from "./install";
import { PushErrors, type PushSubscriptionRequest, type PushTarget } from "./types";

/** What notifications are on this device: loading, or the server could not be asked, then what it answered. */
export type PushState =
  | "loading"
  | "failed"
  /** The server does not push: nothing about notifications shows. */
  | "server_off"
  /** The browser cannot be told things. */
  | "unsupported"
  /** Safari on an iPhone or iPad: only the app on the home screen can. */
  | "install"
  /** The player said no to the browser's question: only the system settings can change it. */
  | "blocked"
  | "off"
  | "on";

export type PushSupport = "supported" | "unsupported" | "install";

export interface SupportEnv {
  serviceWorker: boolean;
  pushManager: boolean;
  notification: boolean;
  ios: boolean;
  standalone: boolean;
}

/** Whether this browser can take pushes: on an iPhone or iPad only the app added to the home screen can. */
export function pushSupportOf(env: SupportEnv): PushSupport {
  if (env.ios && !env.standalone) return "install";
  return env.serviceWorker && env.pushManager && env.notification ? "supported" : "unsupported";
}

function browserSupport(): PushSupport {
  if (typeof window === "undefined" || typeof navigator === "undefined") return "unsupported";
  return pushSupportOf({
    serviceWorker: "serviceWorker" in navigator,
    pushManager: "PushManager" in window,
    notification: "Notification" in window,
    ios: isIos(navigator.userAgent, navigator.maxTouchPoints ?? 0),
    standalone: isStandalone(),
  });
}

/** The state from what the server and the browser say; [key] null: the server does not push. */
export function pushStateOf(s: {
  key: string | null;
  support: PushSupport;
  permission: NotificationPermission;
  subscribed: boolean;
}): PushState {
  if (s.key === null) return "server_off";
  if (s.support !== "supported") return s.support;
  if (s.permission === "denied") return "blocked";
  return s.subscribed && s.permission === "granted" ? "on" : "off";
}

/** Whether the map's one-time question shows: land of mine shows, not asked before, and Turn on would work. */
export function shouldAsk(state: PushState, asked: boolean, myLand: boolean): boolean {
  return state === "off" && !asked && myLand;
}

// ---- The subscription

/** The part of a subscription used here. */
export interface SubscriptionLike {
  endpoint: string;
  options?: { applicationServerKey: ArrayBuffer | null };
  toJSON(): PushSubscriptionJSON;
  unsubscribe(): Promise<boolean>;
}

/** The part of the service worker's registration used here. */
export interface RegistrationLike {
  pushManager: {
    getSubscription(): Promise<SubscriptionLike | null>;
    subscribe(options: PushSubscriptionOptionsInit): Promise<SubscriptionLike>;
  };
}

/** What the push functions use of the browser and the server; tests give their own. */
export interface PushDeps {
  support(): PushSupport;
  permission(): NotificationPermission;
  requestPermission(): Promise<NotificationPermission>;
  /** The service worker's registration; [wait] for it to be active (subscribing needs that), else as it is now. */
  registration(wait: boolean): Promise<RegistrationLike | null>;
  /** The server's key, null when it does not push. */
  key(): Promise<string | null>;
  put(s: PushSubscriptionRequest): Promise<void>;
  remove(endpoint: string): Promise<void>;
}

/** A base64url string (padding or not) as bytes. */
export function base64UrlToBytes(s: string): Uint8Array<ArrayBuffer> {
  const b64 = s.replace(/-/g, "+").replace(/_/g, "/").replace(/=+$/, "");
  const raw = atob(b64 + "=".repeat((4 - (b64.length % 4)) % 4));
  const bytes = new Uint8Array(new ArrayBuffer(raw.length));
  for (let i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i);
  return bytes;
}

/** Whether [sub] was made with [key]; a browser that does not say counts as the same. */
export function sameKey(sub: SubscriptionLike, key: string): boolean {
  const had = sub.options?.applicationServerKey;
  if (!had) return true;
  const a = new Uint8Array(had);
  const b = base64UrlToBytes(key);
  return a.length === b.length && a.every((x, i) => x === b[i]);
}

/** The body of `PUT /push/subscription` from a subscription. */
export function subscriptionBody(sub: SubscriptionLike): PushSubscriptionRequest {
  const json = sub.toJSON();
  const p256dh = json.keys?.p256dh;
  const auth = json.keys?.auth;
  if (!json.endpoint || !p256dh || !auth) throw new ApiError(0, PushErrors.BAD_SUBSCRIPTION, "incomplete subscription");
  return { endpoint: json.endpoint, p256dh, auth };
}

async function currentSubscription(deps: PushDeps, wait = false): Promise<SubscriptionLike | null> {
  const reg = await deps.registration(wait);
  return reg ? reg.pushManager.getSubscription() : null;
}

/** What notifications are on this device now. Throws when the server could not be asked. */
export async function loadPushState(deps: PushDeps = browserDeps): Promise<PushState> {
  const key = await deps.key();
  const support = deps.support();
  const permission = support === "supported" ? deps.permission() : "default";
  const sub = key !== null && support === "supported" ? await currentSubscription(deps) : null;
  return pushStateOf({ key, support, permission, subscribed: sub !== null });
}

/**
 * Turn on, from the tap itself (iOS asks only then, so the browser's question comes first): the browser's question,
 * a subscription with the server's key, and the server told about it. Answers the state it ended in.
 */
export async function turnOnPush(deps: PushDeps = browserDeps): Promise<PushState> {
  const permission = await deps.requestPermission();
  if (permission === "denied") return "blocked";
  if (permission !== "granted") return "off";
  const key = await deps.key();
  if (key === null) return "server_off";
  const reg = await deps.registration(true);
  if (!reg) throw new Error("no service worker");
  let sub = await reg.pushManager.getSubscription();
  if (sub && !sameKey(sub, key)) {
    await sub.unsubscribe();
    sub = null;
  }
  sub ??= await reg.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: base64UrlToBytes(key) });
  try {
    await deps.put(subscriptionBody(sub));
  } catch (e) {
    // The server does not know it: no subscription that pushes nothing
    await sub.unsubscribe().catch(() => false);
    throw e;
  }
  return "on";
}

/** Turn off: the server forgets the subscription (if it can be reached; else a push to it fails and drops it). */
export async function turnOffPush(deps: PushDeps = browserDeps): Promise<PushState> {
  const sub = await currentSubscription(deps);
  if (sub) {
    await deps.remove(sub.endpoint).catch(() => undefined);
    await sub.unsubscribe();
  }
  return "off";
}

/**
 * On start: the subscription goes to the server again, so it knows it after the server lost it, the device joined
 * again or the push service replaced it. A new server key subscribes anew. Nothing without the permission.
 */
export async function resyncPush(deps: PushDeps = browserDeps): Promise<void> {
  if (deps.support() !== "supported" || deps.permission() !== "granted") return;
  const key = await deps.key();
  if (key === null) return;
  const reg = await deps.registration(false);
  let sub = reg ? await reg.pushManager.getSubscription() : null;
  if (!reg || !sub) return;
  if (!sameKey(sub, key)) {
    await sub.unsubscribe();
    sub = await reg.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: base64UrlToBytes(key) });
  }
  await deps.put(subscriptionBody(sub));
}

/**
 * Signing this device out, before its token goes: the server forgets the subscription. Answers it, for
 * [restorePushOnServer] when signing out does not go through, and the browser keeps it until [forgetPush]. Never
 * throws.
 */
export async function forgetPushOnServer(deps: PushDeps = browserDeps): Promise<SubscriptionLike | null> {
  try {
    if (deps.support() !== "supported") return null;
    const sub = await currentSubscription(deps);
    if (!sub) return null;
    await withTimeout(deps.remove(sub.endpoint), 5_000).catch(() => undefined);
    return sub;
  } catch {
    return null;
  }
}

/** Signing out did not go through: the server takes [sub] back, as far as it can be reached. Never throws. */
export async function restorePushOnServer(sub: SubscriptionLike | null, deps: PushDeps = browserDeps): Promise<void> {
  if (!sub) return;
  try {
    await withTimeout(deps.put(subscriptionBody(sub)), 5_000);
  } catch {
    // The next start sends it again (resyncPush)
  }
}

/**
 * Signed out: the browser drops the subscription, so the next account here is not told things it never turned on.
 * Never throws.
 */
export async function forgetPush(deps: PushDeps = browserDeps): Promise<void> {
  try {
    if (deps.support() !== "supported") return;
    const sub = await currentSubscription(deps);
    await sub?.unsubscribe();
  } catch {
    // Nothing to forget, or the browser would not: a push for an account gone fails on the server and drops it
  }
}

function withTimeout<T>(p: Promise<T>, ms: number): Promise<T> {
  return Promise.race([p, new Promise<T>((_, reject) => setTimeout(() => reject(new Error("timeout")), ms))]);
}

/** The words for Turn on or Turn off that did not work. */
export function pushErrorText(e: unknown): string {
  if (e instanceof ApiError && e.code === PushErrors.OFF) return "This server does not send notifications.";
  if (e instanceof ApiError && e.code === PushErrors.BAD_SUBSCRIPTION) {
    return "The server refused this browser's notifications. Try again later.";
  }
  if (e instanceof ApiError && !e.network && e.status < 500) return "That did not work. Try again in a moment.";
  if (e instanceof ApiError) return "No connection. Try again later.";
  return "This browser would not turn notifications on. Try again in a moment.";
}

let keyPromise: Promise<string | null> | null = null;

/** The server's key, asked for once per visit (a failed ask is asked again). */
function serverKey(): Promise<string | null> {
  if (!keyPromise) {
    keyPromise = api.pushKey();
    keyPromise.catch(() => (keyPromise = null));
  }
  return keyPromise;
}

const browserDeps: PushDeps = {
  support: browserSupport,
  permission: () => Notification.permission,
  requestPermission: () => Notification.requestPermission(),
  registration: async (wait) => {
    if (!wait) return ((await navigator.serviceWorker.getRegistration()) as RegistrationLike | undefined) ?? null;
    // Not registered (the dev server has no service worker): no waiting for ever
    const ready = navigator.serviceWorker.ready as Promise<RegistrationLike>;
    return withTimeout(ready, 10_000).catch(() => null);
  },
  key: serverKey,
  put: (s) => api.putPushSubscription(s),
  remove: (endpoint) => api.deletePushSubscription(endpoint),
};

// ---- Where a notification leads

const SCREENS: readonly PushTarget["screen"][] = [
  "map",
  "run",
  "landmarks",
  "leaderboard",
  "import",
  "recap",
  "landmark",
];

/** Where a notification leads, from its payload's `open`: the map for anything this app does not know. */
export function targetOf(open: unknown): PushTarget {
  if (!open || typeof open !== "object") return { screen: "map" };
  const o = open as Record<string, unknown>;
  const screen = SCREENS.find((s) => s === o.screen);
  if (!screen) return { screen: "map" };
  const target: PushTarget = { screen };
  if (typeof o.runId === "string" && o.runId) target.runId = o.runId;
  if (typeof o.season === "string" && /^\d{4}-\d{2}$/.test(o.season)) target.season = o.season;
  if (typeof o.landmarkId === "string" && o.landmarkId) target.landmarkId = o.landmarkId;
  if (typeof o.pictureId === "string" && o.pictureId) target.pictureId = o.pictureId;
  // A run's detail without a run, or a landmark's card without a landmark: the map
  if ((screen === "run" && !target.runId) || (screen === "landmark" && !target.landmarkId)) return { screen: "map" };
  return target;
}

/** The app's address that opens [target]: `/#open=run&run=<id>` (public/push-sw.js builds the same). */
export function targetUrl(target: PushTarget): string {
  const p = new URLSearchParams({ open: target.screen });
  if (target.runId) p.set("run", target.runId);
  if (target.season) p.set("season", target.season);
  if (target.landmarkId) p.set("landmark", target.landmarkId);
  if (target.pictureId) p.set("picture", target.pictureId);
  return `/#${p.toString()}`;
}

/** The target of an address' hash, or null when it opens nothing. */
export function targetOfHash(hash: string): PushTarget | null {
  const p = new URLSearchParams(hash.replace(/^#/, ""));
  const screen = p.get("open");
  if (screen === null) return null;
  return targetOf({
    screen,
    runId: p.get("run") ?? undefined,
    season: p.get("season") ?? undefined,
    landmarkId: p.get("landmark") ?? undefined,
    pictureId: p.get("picture") ?? undefined,
  });
}

/** The target of the address the app was opened at from a notification, taken out of the address. */
export function takeOpenTarget(): PushTarget | null {
  const target = targetOfHash(location.hash);
  if (target === null) return null;
  try {
    history.replaceState(history.state, "", location.pathname + location.search);
  } catch {
    // The address keeps it: opened once more on a reload, harmless
  }
  return target;
}

/** The service worker's message after a tap on a notification, with where it leads; null for other messages. */
export function openMessageTarget(data: unknown): PushTarget | null {
  if (!data || typeof data !== "object") return null;
  const m = data as { type?: unknown; target?: unknown };
  return m.type === "gebites-open" ? targetOf(m.target) : null;
}

/** Notifications that opening the app answers (like the Android app): land taken and landmark proposals. */
export function seenOnOpen(tag: string): boolean {
  return tag.startsWith("taken-") || tag.startsWith("landmark-");
}

/** Closes the notifications that opening the app answers. */
export async function closeSeenNotifications(): Promise<void> {
  try {
    if (!("serviceWorker" in navigator)) return;
    const reg = await navigator.serviceWorker.getRegistration();
    if (!reg || typeof reg.getNotifications !== "function") return;
    for (const n of await reg.getNotifications()) if (seenOnOpen(n.tag)) n.close();
  } catch {
    // They stay until tapped or swiped away
  }
}

// ---- The hook the game uses

export interface Push {
  state: PushState;
  busy: boolean;
  error: string | null;
  /** The state it ended in; null when it did not work ([Push.error] says why). */
  turnOn: () => Promise<PushState | null>;
  turnOff: () => Promise<void>;
  reload: () => void;
}

/**
 * Notifications for the game: the state (asked again when the app comes back into view: the system settings may
 * have changed), the subscription sent again on start, seen notifications closed when the app shows, and taps on a
 * notification while the app is open passed to [onOpen].
 */
export function usePush(onOpen: (target: PushTarget) => void): Push {
  const [state, setState] = useState<PushState>("loading");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const latestOpen = useRef(onOpen);
  latestOpen.current = onOpen;
  const busyRef = useRef(false);

  const reload = () => {
    loadPushState().then(
      (s) => !busyRef.current && setState(s),
      () => !busyRef.current && setState((s) => (s === "loading" ? "failed" : s)),
    );
  };

  useEffect(() => {
    void resyncPush()
      .catch(() => undefined)
      .then(reload);
    void closeSeenNotifications();
    const onVisible = () => {
      if (document.visibilityState !== "visible") return;
      void closeSeenNotifications();
      reload();
    };
    document.addEventListener("visibilitychange", onVisible);
    const sw = "serviceWorker" in navigator ? navigator.serviceWorker : null;
    const onMessage = (e: MessageEvent) => {
      const target = openMessageTarget(e.data);
      if (target) latestOpen.current(target);
      else if ((e.data as { type?: unknown } | null)?.type === "gebites-push-changed") {
        void resyncPush()
          .catch(() => undefined)
          .then(reload);
      }
    };
    sw?.addEventListener("message", onMessage);
    return () => {
      document.removeEventListener("visibilitychange", onVisible);
      sw?.removeEventListener("message", onMessage);
    };
  }, []);

  const run = async <T>(action: () => Promise<T>, fallback: T): Promise<T> => {
    busyRef.current = true;
    setBusy(true);
    setError(null);
    try {
      return await action();
    } catch (e) {
      setError(pushErrorText(e));
      return fallback;
    } finally {
      busyRef.current = false;
      setBusy(false);
    }
  };

  return {
    state,
    busy,
    error,
    turnOn: async () => {
      const s = await run(turnOnPush, null);
      if (s) setState(s);
      else reload();
      return s;
    },
    turnOff: async () => {
      const s = await run(turnOffPush, null);
      if (s) setState(s);
      else reload();
    },
    reload,
  };
}
