// Web Push in the service worker (pulled into workbox's sw.js by `importScripts`, see vite.config.ts). Plain JS: it
// is served as it is, not bundled.
//
// Every push shows a notification, also one that does not parse: Safari revokes a subscription whose pushes show
// none. A tap focuses the app and tells it where to go (src/push.ts reads the message), or opens it at an address
// that says so (`/#open=run&run=...`).

const OPEN_MESSAGE = "gebites-open";
const SCREENS = ["map", "run", "landmarks", "leaderboard", "import", "recap", "landmark"];

/** Where a notification leads, from the payload's `open`; the map for anything else. */
function targetOf(open) {
  if (!open || typeof open !== "object" || !SCREENS.includes(open.screen)) return { screen: "map" };
  const target = { screen: open.screen };
  if (typeof open.runId === "string" && open.runId) target.runId = open.runId;
  if (typeof open.season === "string" && /^\d{4}-\d{2}$/.test(open.season)) target.season = open.season;
  if (typeof open.landmarkId === "string" && open.landmarkId) target.landmarkId = open.landmarkId;
  if (typeof open.pictureId === "string" && open.pictureId) target.pictureId = open.pictureId;
  return target;
}

/** The app's address that opens [target] (src/push.ts `targetUrl`). */
function targetUrl(target) {
  const p = new URLSearchParams({ open: target.screen });
  if (target.runId) p.set("run", target.runId);
  if (target.season) p.set("season", target.season);
  if (target.landmarkId) p.set("landmark", target.landmarkId);
  if (target.pictureId) p.set("picture", target.pictureId);
  return `/#${p.toString()}`;
}

self.addEventListener("push", (event) => {
  let payload;
  try {
    payload = event.data ? event.data.json() : null;
  } catch {
    payload = null;
  }
  const ok = payload && typeof payload === "object";
  const title = ok && typeof payload.title === "string" && payload.title ? payload.title : "gebites";
  const options = {
    body: ok && typeof payload.body === "string" ? payload.body : "Something happened on the map.",
    icon: "/icon-192.png",
    data: targetOf(ok ? payload.open : null),
  };
  if (ok && typeof payload.tag === "string" && payload.tag) {
    // A newer one of the same tag replaces the old (land taken by the same player adds up)
    options.tag = payload.tag;
    options.renotify = true;
  }
  event.waitUntil(self.registration.showNotification(title, options));
});

self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  const target = targetOf(event.notification.data);
  event.waitUntil(
    (async () => {
      const windows = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
      for (const client of windows) {
        try {
          const focused = await client.focus();
          (focused ?? client).postMessage({ type: OPEN_MESSAGE, target });
          return;
        } catch {
          // Not allowed to focus this one: try the next, else open a new window
        }
      }
      await self.clients.openWindow(targetUrl(target));
    })(),
  );
});

// The push service replaced the subscription (or dropped it): subscribe again with the same key. The worker has no
// token, so the app sends the new one to the server the next time it opens (src/push.ts `resyncPush`); an app open
// now is told at once.
self.addEventListener("pushsubscriptionchange", (event) => {
  event.waitUntil(
    (async () => {
      try {
        let sub = event.newSubscription ?? null;
        const key = event.oldSubscription?.options?.applicationServerKey ?? null;
        if (!sub && key)
          sub = await self.registration.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: key });
        if (!sub) return;
        const windows = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
        for (const client of windows) client.postMessage({ type: "gebites-push-changed" });
      } catch {
        // Best effort: without a subscription notifications read as off in the settings
      }
    })(),
  );
});
