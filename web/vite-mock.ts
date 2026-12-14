// `npm run dev -- --mode mock`: answers /api/v1 from the made-up world in src/dev/fixtures.ts instead of a server.
import type { IncomingMessage, ServerResponse } from "node:http";
import type { Plugin } from "vite";
import {
  currentSeasonKey,
  gpxPreview,
  initialLandmarks,
  ME,
  mapView,
  standings,
  uploadResult,
} from "./src/dev/fixtures.ts";
import type { LandmarkDto, LandmarkProposal } from "./src/types";

function body(req: IncomingMessage): Promise<string> {
  return new Promise((resolve) => {
    const chunks: Buffer[] = [];
    req.on("data", (c: Buffer) => chunks.push(c));
    req.on("end", () => resolve(Buffer.concat(chunks).toString("utf8")));
  });
}

export function mockApi(): Plugin {
  const now = Date.now();
  let landmarks: LandmarkDto[] = initialLandmarks(now);
  let version = 1;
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
        if (!req.headers.authorization) return send(401, { code: "unauthorized", message: "Bearer token required" });
        if (path === "/view/map") {
          const etag = `"v${version}"`;
          if (req.headers["if-none-match"] === etag) return send(304, undefined, { ETag: etag });
          return send(200, mapView(Date.now(), landmarks), { ETag: etag });
        }
        if (path === "/view/me") {
          const run = {
            runId: "run-1",
            seq: 9,
            startedAtMs: now - 3 * 3_600_000,
            endedAtMs: now - 2 * 3_600_000,
            acceptedAtMs: now - 2 * 3_600_000,
            imported: true,
            claimM2: 554_000,
            gainedM2: 400_000,
            takenFrom: { "p-tom": 120_000 },
            sharedWith: [],
            sharedM2: 0,
          };
          return send(200, { runs: [run] });
        }
        if (path === "/standings") {
          return send(200, standings(url.searchParams.get("season") ?? currentSeasonKey(Date.now()), Date.now()));
        }
        if (path === "/me/color") {
          const { colorIndex } = JSON.parse(await body(req)) as { colorIndex: number };
          ME.colorIndex = colorIndex;
          version++;
          return send(200, ME);
        }
        if (path === "/import/gpx") {
          return send(200, gpxPreview(Date.now(), await body(req), url.searchParams.get("again") === "true"));
        }
        if (path === "/runs") return send(200, uploadResult());
        if (path === "/landmarks" && req.method === "POST") {
          const p = JSON.parse(await body(req)) as LandmarkProposal;
          if (p.name.toLowerCase() === "offline") return send(502, undefined);
          const l: LandmarkDto = { ...p, proposedBy: ME.id, proposedAtMs: Date.now() };
          landmarks = [...landmarks.filter((x) => x.id !== p.id), l];
          version++;
          return send(200, l);
        }
        const vote = /^\/landmarks\/([^/]+)\/vote$/.exec(path);
        if (vote) {
          const { yes } = JSON.parse(await body(req)) as { yes: boolean };
          const l = landmarks.find((x) => x.id === decodeURIComponent(vote[1]!));
          if (!l) return send(404, { code: "no_landmark", message: "No such landmark" });
          const votes = [
            ...(l.votes ?? []).filter((v) => v.playerId !== ME.id),
            { playerId: ME.id, yes, atMs: Date.now() },
          ];
          const approved = votes.filter((v) => v.yes).length >= 2;
          const after: LandmarkDto = approved
            ? { ...l, votes, state: "approved", approvedAtMs: Date.now() }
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
