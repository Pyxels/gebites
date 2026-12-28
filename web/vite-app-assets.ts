// Files the web app shares with the Android app, taken from app/ at build time instead of copied by hand: the map
// style, its glyphs (street names), the Nunito fonts and their licences. The dev server serves them from app/, the
// build writes them into dist/.
import { existsSync, readdirSync, readFileSync, statSync } from "node:fs";
import { dirname, join, relative, resolve, sep } from "node:path";
import { fileURLToPath } from "node:url";
import type { Plugin } from "vite";

const app = resolve(dirname(fileURLToPath(import.meta.url)), "../app/src/main");

/** Served path (no leading slash) to the file in app/. */
function appFiles(): Map<string, string> {
  const files = new Map<string, string>();
  const add = (served: string, file: string) => files.set(served, file);
  add("board-style.json", join(app, "assets/board-style.json"));
  for (const font of ["nunito_light", "nunito_semibold", "nunito_bold", "nunito_extrabold", "nunito_black"]) {
    add(`fonts/${font}.ttf`, join(app, `res/font/${font}.ttf`));
  }
  add("licenses/nunito-OFL.txt", join(app, "assets/licenses/nunito-OFL.txt"));
  add("licenses/noto-OFL.txt", join(app, "assets/licenses/noto-OFL.txt"));
  const glyphs = join(app, "assets/glyphs");
  const walk = (dir: string) => {
    for (const name of readdirSync(dir)) {
      const file = join(dir, name);
      if (statSync(file).isDirectory()) walk(file);
      else add(`glyphs/${relative(glyphs, file).split(sep).join("/")}`, file);
    }
  };
  walk(glyphs);
  for (const file of files.values()) {
    if (!existsSync(file)) throw new Error(`gebites: ${file} is missing`);
  }
  return files;
}

const TYPES: Record<string, string> = {
  ".json": "application/json",
  ".ttf": "font/ttf",
  ".txt": "text/plain; charset=utf-8",
  ".pbf": "application/x-protobuf",
};

export function appAssets(): Plugin {
  const files = appFiles();
  return {
    name: "gebites-app-assets",
    configureServer(server) {
      server.middlewares.use((req, res, next) => {
        const path = decodeURIComponent((req.url ?? "").split("?")[0] ?? "").replace(/^\//, "");
        const file = files.get(path);
        if (!file) return next();
        const ext = path.slice(path.lastIndexOf("."));
        res.setHeader("Content-Type", TYPES[ext] ?? "application/octet-stream");
        res.end(readFileSync(file));
      });
    },
    generateBundle() {
      for (const [served, file] of files) {
        this.emitFile({ type: "asset", fileName: served, source: readFileSync(file) });
      }
    },
  };
}
