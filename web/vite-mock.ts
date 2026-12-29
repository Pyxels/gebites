// `npm run dev -- --mode mock`: answers /api/v1 from the made-up world in src/dev/fixtures.ts instead of a server.
// Stories: runs, the land story, player views, history and the graph come from the same made-up world, which
// remembers deletions, a loop closed by hand (run-1), a dispute and join requests until the dev server restarts. A GPX
// file with "noloop" imports a run without a loop (to close by hand), one with "together" a group's first run.
// Joining takes the invite code "dev-invite"; "I already play" any code "Add a device" made, or "devpair2" ("zzzzzzzz"
// answers rate_limited).
// Garmin: any key goes on the server and its first check finds a few activities a few seconds later. Keys "rejected"
// (Garmin refuses it), "phone" (a phone holds a key: signing out the Pixel 8 frees it), and "expired", "busy" or
// "failing" (the first check ends so) show the other states.
// Polar: "Continue to Polar" opens a made-up Polar page whose links come back as Polar's would (allowed, allowed with
// a first check that finds the access withdrawn or Polar busy, denied, too late, consents missing, failed). Allowed,
// the first check finds a few exercises a few seconds later. `GEBITES_MOCK_POLAR=connected` starts connected with
// them, `=off` as a server that does not offer Polar.
// Push: a made-up key (a real P-256 one, so a browser takes it) and the subscriptions kept; `GEBITES_MOCK_PUSH=off`
// answers as a server that does not push. Nothing is ever pushed.
import { generateKeyPairSync } from "node:crypto";
import type { IncomingMessage, ServerResponse } from "node:http";
import type { Plugin } from "vite";
import {
  claimOf,
  CLOSING_SEQ,
  garminActivities,
  polarExercises,
  currentSeasonKey,
  history,
  historyFrame,
  landStory,
  mockWorld,
  myRuns,
  myUnclaimedRuns,
  NO_LOOP_RUN,
  groupDisputeSeqs,
  playerView,
  recap,
  runDetail,
  runTrack,
  seqOf,
  standingsGraph,
  taken,
  fresh,
  gpxPreview,
  initialDevices,
  initialLandmarks,
  LANDMARK_PHOTOS,
  ME,
  pairingCode,
  PHOTO_REACTIONS,
  mapView,
  news,
  standings,
  uploadResult,
} from "./src/dev/fixtures.ts";
import { deviceLabel, normalizeCode } from "./src/device.ts";
import type { GarminActivityDto, GarminKeyRequest, GarminStateDto } from "./src/types";
import type { PolarConnectRequest, PolarExerciseDto, PolarStateDto } from "./src/types";
import type { PushSubscriptionRequest } from "./src/types";
import type { DeviceDto, JoinProposal, JoinRequestDto, LandmarkDto, LandmarkProposal, PairRequest } from "./src/types";
import type { LandmarkHolderDto, LandmarkPhotoChange } from "./src/types";

function body(req: IncomingMessage): Promise<string> {
  return new Promise((resolve) => {
    const chunks: Buffer[] = [];
    req.on("data", (c: Buffer) => chunks.push(c));
    req.on("end", () => resolve(Buffer.concat(chunks).toString("utf8")));
  });
}

/** How long after the map first loads the raid on my land comes (see fixtures' RAID). */
const RAID_AFTER_MS = 30_000;

export function mockApi(): Plugin {
  const now = Date.now();
  let landmarks: LandmarkDto[] = initialLandmarks(now);
  // Landmark photos: the pictures sent, and the one each landmark's holding shows (one holding per landmark here)
  const pictures = new Map(LANDMARK_PHOTOS.map((p) => [p.id, Buffer.from(p.svg)]));
  const shownPhoto = new Map(LANDMARK_PHOTOS.map((p) => [p.landmarkId, { id: p.id, by: p.by }]));
  const withPhotos = <T extends { holders: LandmarkHolderDto[] }>(v: T): T => ({
    ...v,
    holders: v.holders.map((h) => {
      const photo = shownPhoto.get(h.landmarkId);
      return photo ? { ...h, photo: photo.id, photoBy: photo.by } : h;
    }),
  });
  // Reactions to them (rule 47), and a version for their ETag
  let reactions = PHOTO_REACTIONS.map((r, i) => ({ ...r, id: i + 1 }));
  let reactionVersion = 1;
  const reactionsTo = (pictureId: string) => ({
    pictureId,
    reactions: reactions
      .filter((r) => r.pictureId === pictureId)
      .map(({ id, playerId, emoji }) => ({ id, playerId, emoji })),
  });
  let version = 1;
  // Whom I follow (the bell on a player's card)
  const follows = new Set<string>();
  let followsNew = false;
  let devices: DeviceDto[] | null = null;
  // Deleted runs, a loop closed by hand, disputes and join requests
  const world = mockWorld(now);
  let raidAtMs: number | undefined;
  const codes = new Map<string, number>([["devpair2", Number.MAX_SAFE_INTEGER]]);
  // Garmin on the server: where my key is, and what the server's checks found
  const garmin = {
    place: "none",
    intervalMinutes: 60,
    status: "not_checked",
    lastCheckedMs: undefined as number | undefined,
    checkingUntil: 0,
    /** How the check under way ends. */
    ends: "ok",
    activities: [] as GarminActivityDto[],
  };
  const garminState = (): GarminStateDto => {
    const t = Date.now();
    if (garmin.checkingUntil && garmin.checkingUntil <= t) {
      garmin.checkingUntil = 0;
      garmin.status = garmin.ends;
      garmin.lastCheckedMs = t;
      if (garmin.ends === "ok" && !garmin.activities.length) {
        garmin.activities = garminActivities(t);
        version++;
      }
    }
    if (garmin.place !== "server") return { offered: true, place: garmin.place };
    const last = garmin.lastCheckedMs;
    return {
      offered: true,
      place: "server",
      intervalMinutes: garmin.intervalMinutes,
      status: garmin.status,
      lastCheckedMs: last,
      nextCheckMs: garmin.status === "key_rejected" ? undefined : (last ?? t) + garmin.intervalMinutes * 60_000,
      activities: garmin.activities,
      checking: garmin.checkingUntil > 0 || undefined,
    };
  };
  const garminCheck = (ends = "ok") => {
    garmin.checkingUntil = Date.now() + 4_000;
    garmin.ends = ends;
  };
  // Polar on the server: connected or not, and what the server's checks found
  const polarMode = process.env.GEBITES_MOCK_POLAR ?? "";
  const polar = {
    offered: polarMode !== "off",
    connected: polarMode === "connected",
    connectedAtMs: polarMode === "connected" ? now - 3 * 24 * 3_600_000 : (undefined as number | undefined),
    status: polarMode === "connected" ? "ok" : "not_checked",
    lastCheckedMs: polarMode === "connected" ? now - 20 * 60_000 : (undefined as number | undefined),
    checkingUntil: 0,
    ends: "ok",
    activities: polarMode === "connected" ? polarExercises(now) : ([] as PolarExerciseDto[]),
  };
  // The states of "Continue to Polar" not yet back
  const polarStates = new Set<string>();
  // Push: the uncompressed public key (0x04, x, y) in base64url, and the endpoints told
  const pushOn = process.env.GEBITES_MOCK_PUSH !== "off";
  const jwk = generateKeyPairSync("ec", { namedCurve: "prime256v1" }).publicKey.export({ format: "jwk" });
  const pushKey = Buffer.concat([
    Buffer.from([4]),
    Buffer.from(jwk.x!, "base64url"),
    Buffer.from(jwk.y!, "base64url"),
  ]).toString("base64url");
  const pushSubscriptions = new Set<string>();
  const polarState = (): PolarStateDto => {
    const t = Date.now();
    if (polar.checkingUntil && polar.checkingUntil <= t) {
      polar.checkingUntil = 0;
      polar.status = polar.ends;
      polar.lastCheckedMs = t;
      if (polar.ends === "ok" && !polar.activities.length) {
        polar.activities = polarExercises(t);
        version++;
      }
    }
    if (!polar.connected) return { offered: polar.offered, connected: false, status: "not_checked", activities: [] };
    const last = polar.lastCheckedMs;
    const stopped = polar.status === "revoked" || polar.status === "consents";
    return {
      offered: polar.offered,
      connected: true,
      connectedAtMs: polar.connectedAtMs,
      status: polar.status,
      lastCheckedMs: last,
      nextCheckMs: stopped ? undefined : (last ?? t) + 60 * 60_000,
      checking: polar.checkingUntil > 0,
      activities: polar.activities,
    };
  };
  const polarCheck = (ends = "ok") => {
    polar.checkingUntil = Date.now() + 4_000;
    polar.ends = ends;
  };
  return {
    name: "gebites-mock-api",
    configureServer(server) {
      server.middlewares.use(async (req: IncomingMessage, res: ServerResponse, next: () => void) => {
        const url = new URL(req.url ?? "", "http://mock");
        if (!url.pathname.startsWith("/api/v1/")) return next();
        const path = url.pathname.slice("/api/v1".length);
        const send = (status: number, value?: unknown, headers: Record<string, string> = {}) => {
          res.statusCode = status;
          for (const [k, v] of Object.entries(headers)) res.setHeader(k, v);
          if (value === undefined) return res.end();
          res.setHeader("Content-Type", "application/json");
          res.end(JSON.stringify(value));
        };
        // Slow enough to see the waiting states
        await new Promise((r) => setTimeout(r, 300));
        if (path === "/colors") return send(200, { counts: [2, 1, 1, 1, 1, 0, 0, 0] });
        if (path === "/version") return send(200, { version: "0.10.0", minAppVersion: "0.1.0" });
        if (path === "/register") {
          const req2 = JSON.parse(await body(req)) as { name: string; inviteCode: string };
          if (req2.inviteCode !== "dev-invite") return send(403, { code: "bad_invite", message: "Wrong invite code" });
          if (req2.name.toLowerCase() === "lena") return send(409, { code: "name_taken", message: "Taken" });
          return send(200, { player: { ...ME, name: req2.name }, token: "mock-token" });
        }
        if (path === "/pair") {
          const p = JSON.parse(await body(req)) as PairRequest;
          const code = normalizeCode(p.code);
          if (code === "zzzzzzzz") return send(429, { code: "rate_limited", message: "Too many wrong codes" });
          if ((codes.get(code) ?? 0) < Date.now()) return send(403, { code: "bad_code", message: "Wrong code" });
          if (code !== "devpair2") codes.delete(code);
          return send(200, { player: ME, token: "mock-token" });
        }
        if (path === "/polar/mock-authorize" && polar.offered) {
          // Polar's own page, made up: each link comes back to the callback as Polar would
          const st = encodeURIComponent(url.searchParams.get("state") ?? "");
          const cb = (query: string) => `/api/v1/polar/callback?${query}`;
          const links: [string, string][] = [
            ["Allow", cb(`code=ok&state=${st}`)],
            ["Allow (the first check finds the access withdrawn)", cb(`code=revoked&state=${st}`)],
            ["Allow (the first check finds Polar busy)", cb(`code=busy&state=${st}`)],
            ["Allow without Polar's consents", cb(`code=consents&state=${st}`)],
            ["Allow, but Polar fails", cb(`code=failed&state=${st}`)],
            ["Deny", cb(`error=access_denied&state=${st}`)],
            ["Come back too late", cb("code=ok&state=stale")],
          ];
          res.statusCode = 200;
          res.setHeader("Content-Type", "text/html; charset=utf-8");
          return res.end(
            `<!DOCTYPE html><meta name="viewport" content="width=device-width"><title>Polar (mock)</title>` +
              `<h1>Polar (mock)</h1><p>Allow gebites to read your exercises?</p><ul>` +
              links.map(([text, href]) => `<li><a href="${href}">${text}</a></li>`).join("") +
              `</ul>`,
          );
        }
        if (path === "/polar/callback" && polar.offered) {
          const st = url.searchParams.get("state") ?? "";
          const known = polarStates.delete(st);
          const code = url.searchParams.get("code");
          let value = "connected";
          if (!known) value = "expired";
          else if (url.searchParams.get("error"))
            value = url.searchParams.get("error") === "access_denied" ? "denied" : "failed";
          else if (code === "consents" || code === "failed") value = code;
          else {
            polar.connected = true;
            polar.connectedAtMs = Date.now();
            polar.status = "not_checked";
            polar.lastCheckedMs = undefined;
            polar.activities = [];
            polarCheck({ revoked: "revoked", busy: "rate_limited" }[code ?? ""] ?? "ok");
          }
          res.statusCode = 302;
          res.setHeader("Location", `/#polar=${value}`);
          res.setHeader("Cache-Control", "no-store");
          return res.end();
        }
        if (!req.headers.authorization) return send(401, { code: "unauthorized", message: "Bearer token required" });
        if (path === "/view/map") {
          // Ida and Tom take land of mine half a minute after the map first loads: the next poll (or Sync) tells it
          raidAtMs ??= Date.now() + RAID_AFTER_MS;
          if (world.raidedAtMs === undefined && Date.now() >= raidAtMs) {
            world.raidedAtMs = Date.now();
            version++;
          }
          const etag = `"v${version}"`;
          if (req.headers["if-none-match"] === etag) return send(304, undefined, { ETag: etag });
          return send(200, withPhotos(mapView(Date.now(), landmarks, world)), { ETag: etag });
        }
        // The stories: no ETags here, every ask is answered anew
        if (path === "/view/me") {
          return send(200, { runs: myRuns(world), unclaimed: myUnclaimedRuns(world, Date.now()) });
        }
        const q = url.searchParams;
        if (path === "/view/land-story") {
          const seq = q.get("seq");
          const story = landStory(world, [Number(q.get("lon")), Number(q.get("lat"))], seq ? Number(seq) : Infinity);
          return story ? send(200, story) : send(204);
        }
        const player = /^\/view\/player\/([^/]+)$/.exec(path);
        if (player) {
          const sel = q.get("selected");
          const v = playerView(world, decodeURIComponent(player[1]!), sel ? Number(sel) : null, Date.now());
          return v ? send(200, v) : send(404, { code: "no_player", message: "No such player" });
        }
        const runView = /^\/view\/runs\/([^/]+)$/.exec(path);
        if (runView) {
          const d = runDetail(world, decodeURIComponent(runView[1]!), Date.now());
          if (!d) return send(404, { code: "no_run", message: "No such run" });
          // My runs hold the landmarks I hold
          const held = mapView(Date.now(), landmarks, world)
            .holders.filter((h) => h.owners.includes(ME.id))
            .map((h) => h.landmarkId);
          return send(200, d.mine ? { ...d, landmarks: held } : d);
        }
        if (path === "/view/taken") return send(200, taken(world, Number(q.get("since") ?? 0)));
        if (path === "/view/news") {
          const claim = q.get("claim");
          return send(200, news(world, claim === null ? null : Number(claim), Date.now()));
        }
        if (path === "/view/fresh") return send(200, fresh(world, Number(q.get("since") ?? 0), Date.now()));
        // Nothing ages and no run plays here yet
        if (path === "/view/aged") return send(200, { atMs: Date.now(), lands: [] });
        if (/^\/view\/runs\/[^/]+\/playback$/.test(path)) {
          return send(404, { code: "no_track", message: "No playback for this run" });
        }
        if (path === "/view/recap") {
          const r = recap(q.get("season") ?? "", Date.now(), world);
          return r ? send(200, r) : send(404, { code: "not_final", message: "That season is not final" });
        }
        if (path === "/view/history") return send(200, history(world, Date.now()));
        if (path === "/view/history/at") {
          // Without a time: the minute of the claim (before the first, the start)
          const seq = Number(q.get("seq"));
          const h = history(world, Date.now());
          const at = q.get("at") ?? h.marks.find((m) => m.seq === seq)?.ms ?? h.startMs;
          const frame = historyFrame(world, seq, Math.min(Date.now(), Number(at)));
          const f = frame && withPhotos(frame);
          return f ? send(200, f) : send(404, { code: "no_claim", message: "No such claim" });
        }
        if (path === "/view/standings/graph") return send(200, standingsGraph(Date.now(), world));
        const claim = /^\/claims\/(\d+)$/.exec(path);
        if (claim) {
          const c = claimOf(world, Number(claim[1])).at(0);
          return c ? send(200, c) : send(404, { code: "no_claim", message: "No such claim" });
        }
        const track = /^\/runs\/([^/]+)\/track$/.exec(path);
        if (track) {
          const t = runTrack(world, decodeURIComponent(track[1]!));
          return t ? send(200, t) : send(404, { code: "no_run", message: "No such run" });
        }
        const del = /^\/runs\/([^/]+)\/delete$/.exec(path);
        if (del && req.method === "POST") {
          const id = decodeURIComponent(del[1]!);
          world.deleted.add(id);
          version++;
          return send(200, { runId: id, deletedAtMs: Date.now() });
        }
        const close = /^\/runs\/([^/]+)\/close$/.exec(path);
        if (close && req.method === "POST" && decodeURIComponent(close[1]!) === NO_LOOP_RUN) {
          if (world.closedImports.has(NO_LOOP_RUN))
            return send(409, { code: "close_closed", message: "Closed already" });
          world.closedImports.add(NO_LOOP_RUN);
          version++;
          const claim = { seq: CLOSING_SEQ + 2, playerId: ME.id, runId: NO_LOOP_RUN, acceptedAtMs: Date.now() };
          return send(200, {
            runId: NO_LOOP_RUN,
            claim,
            loops: 1,
            lineM: 91,
            claimM2: 6_200,
            gainedM2: 6_200,
            acceptedAtMs: Date.now(),
          });
        }
        if (close && req.method === "POST") {
          if (world.closed) return send(409, { code: "close_closed", message: "Closed already" });
          world.closed = true;
          version++;
          const claim = { seq: CLOSING_SEQ, playerId: ME.id, runId: "run-1", acceptedAtMs: Date.now() };
          return send(200, {
            runId: "run-1",
            claim,
            loops: 1,
            lineM: 160,
            claimM2: 12_000,
            gainedM2: 12_000,
            acceptedAtMs: Date.now(),
          });
        }
        if (path === "/links/void" && req.method === "POST") {
          const { claimSeq } = JSON.parse(await body(req)) as { claimSeq: number };
          if (groupDisputeSeqs.includes(claimSeq)) {
            world.voided.add(claimSeq);
            version++;
            return send(200, { seq: 1, kind: "void", claimSeq, playerId: ME.id, atMs: Date.now() });
          }
          world.disputed = true;
          version++;
          return send(200, { seq: 1, kind: "void", claimSeq: seqOf("run-s1"), playerId: ME.id, atMs: Date.now() });
        }
        if (path === "/join-requests" && req.method === "POST") {
          const p = JSON.parse(await body(req)) as JoinProposal;
          const r: JoinRequestDto = {
            id: `jr-${world.requests.length + 1}`,
            fromPlayerId: ME.id,
            fromClaimSeq: p.fromClaimSeq,
            toPlayerId: p.toClaimSeq === seqOf("run-l1") ? "p-lena" : "p-mia",
            toClaimSeq: p.toClaimSeq,
            createdAtMs: Date.now(),
            expiresAtMs: Date.now() + 24 * 3_600_000,
            status: "open",
          };
          world.requests.push(r);
          return send(200, r);
        }
        if (path === "/join-requests") return send(200, world.requests);
        const answer = /^\/join-requests\/([^/]+)\/(accept|decline)$/.exec(path);
        if (answer && req.method === "POST") {
          const r = world.requests.find((x) => x.id === decodeURIComponent(answer[1]!));
          if (!r) return send(404, { code: "no_request", message: "No such request" });
          if (r.status !== "open") return send(409, { code: "request_closed", message: "The request is closed" });
          r.status = answer[2] === "accept" ? "accepted" : "declined";
          version++;
          return answer[2] === "accept"
            ? send(200, {
                seq: 2,
                kind: "join",
                claimSeq: r.toClaimSeq,
                withSeq: r.fromClaimSeq,
                playerId: ME.id,
                atMs: Date.now(),
              })
            : send(200, r);
        }
        if (path === "/standings") {
          return send(
            200,
            standings(url.searchParams.get("season") ?? currentSeasonKey(Date.now()), Date.now(), world),
          );
        }
        if (path === "/me/follows" || path.startsWith("/me/follows/")) {
          if (req.method === "POST") {
            const { playerId, follow } = JSON.parse(await body(req)) as { playerId: string; follow: boolean };
            const others = mapView(Date.now(), landmarks, world).players.filter((p) => p.id !== ME.id);
            if (path.endsWith("/new")) followsNew = follow;
            else
              for (const id of path.endsWith("/everyone") ? others.map((p) => p.id) : [playerId])
                if (follow) follows.add(id);
                else follows.delete(id);
          }
          const players = [...follows].map((playerId) => ({ playerId, sinceMs: now }));
          return send(200, { players, newPlayers: followsNew });
        }
        if (path === "/me/color") {
          const { colorIndex } = JSON.parse(await body(req)) as { colorIndex: number };
          ME.colorIndex = colorIndex;
          version++;
          return send(200, ME);
        }
        if (path === "/me/devices" || path === "/me/pairing" || path.startsWith("/me/devices/")) {
          devices ??= initialDevices(now, deviceLabel(req.headers["user-agent"] ?? ""));
        }
        if (path === "/me/devices") return send(200, devices);
        if (path === "/me/garmin") return send(200, garminState());
        if (path === "/me/garmin/key" && req.method === "POST") {
          const k = JSON.parse(await body(req)) as GarminKeyRequest;
          if (!k.acceptedTerms) return send(400, { code: "terms_not_accepted", message: "Accept the notices" });
          if (![30, 60, 180].includes(k.intervalMinutes)) return send(400, { code: "bad_interval", message: "No" });
          if (!/^[\x21-\x7e]{1,4096}$/.test(k.key)) return send(400, { code: "bad_key", message: "No key" });
          if (k.key === "rejected") return send(422, { code: "key_rejected", message: "Garmin refused this key" });
          if (k.key === "phone" || garmin.place === "phone") {
            garmin.place = "phone";
            return send(409, { code: "garmin_on_phone", message: "Your Garmin key is on your phone" });
          }
          garmin.place = "server";
          garmin.intervalMinutes = k.intervalMinutes;
          garmin.status = "not_checked";
          garmin.lastCheckedMs = undefined;
          const ends = { expired: "key_rejected", busy: "rate_limited", failing: "failing" }[k.key] ?? "ok";
          garminCheck(ends);
          return send(200, garminState());
        }
        if (path.startsWith("/me/garmin/") && garmin.place !== "server" && path !== "/me/garmin/remove") {
          return send(409, { code: "no_key", message: "No Garmin key on the server" });
        }
        if (path === "/me/garmin/interval" && req.method === "POST") {
          const { intervalMinutes } = JSON.parse(await body(req)) as { intervalMinutes: number };
          if (![30, 60, 180].includes(intervalMinutes)) return send(400, { code: "bad_interval", message: "No" });
          garmin.intervalMinutes = intervalMinutes;
          return send(200, garminState());
        }
        if (path === "/me/garmin/check" && req.method === "POST") {
          const state = garminState();
          const last = garmin.lastCheckedMs;
          if (last != null && Date.now() - last < 5 * 60_000) {
            return send(429, { code: "too_soon", message: "Garmin was checked a moment ago" });
          }
          if (!state.checking && garmin.status !== "key_rejected") garminCheck();
          return send(200, garminState());
        }
        if (path === "/me/garmin/remove" && req.method === "POST") {
          if (garmin.place === "server") garmin.place = "none";
          garmin.activities = [];
          garmin.checkingUntil = 0;
          return send(200, garminState());
        }
        const garminImport = /^\/me\/garmin\/import\/(\d+)$/.exec(path);
        if (garminImport && req.method === "POST") {
          const again = url.searchParams.get("again") === "true";
          const a = garmin.activities.find((x) => x.id === Number(garminImport[1]));
          const allowed = again ? a?.outcome === "deleted" : a?.outcome.startsWith("skipped_");
          if (!a || !allowed) return send(404, { code: "no_activity", message: "No such activity to import" });
          if ((a.importUntilMs ?? 0) <= Date.now()) {
            return send(409, { code: "too_old", message: "Imported runs must have ended in the last 7 days" });
          }
          const result = { ...uploadResult(), runId: `run-garmin-${a.id}` };
          garmin.activities = garmin.activities.map((x) =>
            x.id === a.id ? { ...x, outcome: "imported", runId: result.runId, importUntilMs: undefined } : x,
          );
          version++;
          return send(200, result);
        }
        if (path === "/push/key" || path === "/push/subscription") {
          if (!pushOn) return send(404, { code: "push_off", message: "This server does not push" });
          if (path === "/push/key") return send(200, { publicKey: pushKey });
          const sub = JSON.parse((await body(req)) || "{}") as Partial<PushSubscriptionRequest>;
          if (!sub.endpoint?.startsWith("https://")) {
            return send(400, { code: "bad_subscription", message: "Not a push endpoint" });
          }
          if (req.method === "PUT") {
            if (!sub.p256dh || !sub.auth) return send(400, { code: "bad_subscription", message: "Keys missing" });
            pushSubscriptions.add(sub.endpoint);
          } else if (req.method === "DELETE") pushSubscriptions.delete(sub.endpoint);
          return send(204);
        }
        if (path === "/me/polar") return send(200, polarState());
        if (path.startsWith("/me/polar/") && !polar.offered) {
          return send(403, { code: "polar_off", message: "This server does not fetch Polar runs" });
        }
        if (path === "/me/polar/connect" && req.method === "POST") {
          const r = JSON.parse(await body(req)) as PolarConnectRequest;
          if (!r.acceptedConsent) return send(400, { code: "consent_not_accepted", message: "Accept first" });
          // Connect again is taken while Polar stopped the checks
          const stopped = polar.status === "revoked" || polar.status === "consents";
          if (polar.connected && !stopped) return send(409, { code: "polar_connected", message: "Polar is connected" });
          const st = Math.random().toString(36).slice(2);
          polarStates.clear();
          polarStates.add(st);
          return send(200, { authorizationUrl: `/api/v1/polar/mock-authorize?state=${st}` });
        }
        if (path === "/me/polar/disconnect" && req.method === "POST") {
          polar.connected = false;
          polar.activities = [];
          polar.checkingUntil = 0;
          polar.status = "not_checked";
          polar.lastCheckedMs = undefined;
          return send(200, polarState());
        }
        if (path.startsWith("/me/polar/") && !polar.connected) {
          return send(409, { code: "not_connected", message: "Polar is not connected" });
        }
        if (path === "/me/polar/check" && req.method === "POST") {
          const state = polarState();
          const last = polar.lastCheckedMs;
          if (last != null && Date.now() - last < 5 * 60_000) {
            return send(429, { code: "too_soon", message: "Polar was checked a moment ago" });
          }
          if (!state.checking && polar.status !== "revoked" && polar.status !== "consents") polarCheck();
          return send(200, polarState());
        }
        const polarImport = /^\/me\/polar\/import\/([A-Za-z0-9_-]{1,64})$/.exec(path);
        if (polarImport && req.method === "POST") {
          const again = url.searchParams.get("again") === "true";
          const e = polar.activities.find((x) => x.id === polarImport[1]);
          const allowed = again ? e?.outcome === "deleted" : e?.outcome.startsWith("skipped_");
          if (!e || !allowed) return send(404, { code: "no_activity", message: "No such exercise to import" });
          if ((e.importUntilMs ?? 0) <= Date.now()) {
            return send(409, { code: "too_old", message: "Imported runs must have ended in the last 7 days" });
          }
          const result = { ...uploadResult(), runId: `run-polar-${e.id}` };
          polar.activities = polar.activities.map((x) =>
            x.id === e.id ? { ...x, outcome: "imported", runId: result.runId, importUntilMs: undefined } : x,
          );
          version++;
          return send(200, result);
        }
        const revoke = /^\/me\/devices\/([^/]+)\/revoke$/.exec(path);
        if (revoke && req.method === "POST") {
          const id = decodeURIComponent(revoke[1]!);
          if (!devices!.some((d) => d.id === id)) return send(404, { code: "no_device", message: "No such device" });
          devices = devices!.filter((d) => d.id !== id);
          const answer = devices;
          // Signed out here: the next start shows a fresh list again
          if (id === "d-this") devices = null;
          // The phone that held a Garmin key is gone
          if (id === "d-pixel" && garmin.place === "phone") garmin.place = "none";
          return send(200, answer);
        }
        if (path === "/me/pairing" && req.method === "POST") {
          // At most 5 open codes: a 6th drops the oldest
          const open = [...codes.keys()].filter((c) => c !== "devpair2");
          if (open.length >= 5) codes.delete(open[0]!);
          const code = pairingCode();
          const untilMs = Date.now() + 10 * 60_000;
          codes.set(code, untilMs);
          return send(200, { code, untilMs });
        }
        if (path === "/import/gpx") {
          return send(200, gpxPreview(Date.now(), await body(req), url.searchParams.get("again") === "true"));
        }
        if (path === "/runs") {
          const { id } = JSON.parse(await body(req)) as { id: string };
          world.imports.add(id);
          world.deleted.delete(id);
          version++;
          return send(200, uploadResult(id));
        }
        if (path === "/landmarks" && req.method === "POST") {
          const p = JSON.parse(await body(req)) as LandmarkProposal;
          if (p.name.toLowerCase() === "offline") return send(502, undefined);
          const l: LandmarkDto = { ...p, proposedBy: ME.id, proposedAtMs: Date.now() };
          landmarks = [...landmarks.filter((x) => x.id !== p.id), l];
          version++;
          return send(200, l);
        }
        const photo = /^\/landmarks\/([^/]+)\/photo$/.exec(path);
        if (photo && req.method === "POST") {
          const id = decodeURIComponent(photo[1]!);
          const c = JSON.parse(await body(req)) as LandmarkPhotoChange;
          const l = landmarks.find((x) => x.id === id);
          if (!l) return send(404, { code: "no_landmark", message: "No such landmark" });
          const held = mapView(Date.now(), landmarks, world).holders.find((h) => h.landmarkId === id);
          if (!held?.owners.includes(ME.id)) return send(403, { code: "not_holder", message: "Not yours" });
          let pictureId: string | undefined;
          if (c.jpeg) {
            pictures.set(c.id, Buffer.from(c.jpeg, "base64"));
            pictureId = c.id;
          } else if (c.reuse) {
            if (!pictures.has(c.reuse)) return send(404, { code: "no_photo", message: "No such photo" });
            pictureId = c.reuse;
          } else {
            const gone = shownPhoto.get(id)?.id;
            if (gone) pictures.delete(gone);
            reactions = reactions.filter((r) => r.pictureId !== gone);
            reactionVersion++;
          }
          if (pictureId) shownPhoto.set(id, { id: pictureId, by: ME.id });
          else shownPhoto.delete(id);
          const after: LandmarkDto = {
            ...l,
            photos: [...(l.photos ?? []), { id: c.id, playerId: ME.id, atMs: Date.now(), pictureId }],
          };
          landmarks = landmarks.map((x) => (x.id === id ? after : x));
          version++;
          return send(200, after);
        }
        if (path === "/landmark-photos/reactions") {
          const etag = `"r${reactionVersion}"`;
          if (req.headers["if-none-match"] === etag) return send(304, undefined, { ETag: etag });
          const ids = [...new Set(reactions.map((r) => r.pictureId))];
          return send(200, ids.map(reactionsTo), { ETag: etag });
        }
        const reaction = /^\/landmark-photos\/([^/]+)\/reaction$/.exec(path);
        if (reaction && req.method === "POST") {
          const pictureId = decodeURIComponent(reaction[1]!);
          const { emoji } = JSON.parse(await body(req)) as { emoji?: string };
          if (!pictures.has(pictureId)) return send(404, { code: "no_photo", message: "No such photo" });
          const before = reactions.find((r) => r.pictureId === pictureId && r.playerId === ME.id);
          reactions = reactions.filter((r) => r !== before);
          if (emoji) reactions.push({ id: before?.id ?? Date.now(), pictureId, playerId: ME.id, emoji });
          reactionVersion++;
          return send(200, reactionsTo(pictureId));
        }
        const picture = /^\/landmark-photos\/([^/]+)$/.exec(path);
        if (picture) {
          const bytes = pictures.get(decodeURIComponent(picture[1]!));
          if (!bytes) return send(404, { code: "no_photo", message: "No such photo" });
          res.statusCode = 200;
          res.setHeader("Content-Type", bytes[0] === 0x3c ? "image/svg+xml" : "image/jpeg");
          return res.end(bytes);
        }
        const vote = /^\/landmarks\/([^/]+)\/vote$/.exec(path);
        if (vote) {
          const { yes } = JSON.parse(await body(req)) as { yes: boolean };
          const l = landmarks.find((x) => x.id === decodeURIComponent(vote[1]!));
          if (!l) return send(404, { code: "no_landmark", message: "No such landmark" });
          if ((l.state ?? "pending") !== "pending") {
            return send(409, { code: "not_pending", message: "The proposal is no longer pending" });
          }
          const votes = [
            ...(l.votes ?? []).filter((v) => v.playerId !== ME.id),
            { playerId: ME.id, yes, atMs: Date.now() },
          ];
          const approved = votes.filter((v) => v.yes).length >= 2;
          const rejected = votes.filter((v) => !v.yes).length >= 2;
          const after: LandmarkDto = approved
            ? { ...l, votes, state: "approved", approvedAtMs: Date.now() }
            : rejected
              ? { ...l, votes, state: "rejected", rejectedAtMs: Date.now() }
              : { ...l, votes };
          landmarks = landmarks.map((x) => (x.id === l.id ? after : x));
          version++;
          return send(200, after);
        }
        send(404, { code: "not_found", message: path });
      });
    },
  };
}
