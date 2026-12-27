import { readFileSync } from "node:fs";
import preact from "@preact/preset-vite";
import { VitePWA } from "vite-plugin-pwa";
import { defineConfig } from "vite";
import { appAssets } from "./vite-app-assets.ts";
import { mockApi } from "./vite-mock.ts";

// Served by the gebites server at `/`, the API at `/api/v1` on the same origin. In development `/api` goes to
// `just run-server` (http://127.0.0.1:8473); `--mode mock` answers it from made-up data instead.
// The version of the release (version.txt, kept by release-please), sent with feedback reports.
function appVersion(): string {
  try {
    return readFileSync(new URL("../version.txt", import.meta.url), "utf8").trim() || "dev";
  } catch {
    return "dev";
  }
}

export default defineConfig(({ mode }) => ({
  define: { __APP_VERSION__: JSON.stringify(appVersion()) },
  plugins: [
    preact(),
    appAssets(),
    mode === "mock" ? mockApi() : null,
    VitePWA({
      registerType: "prompt",
      injectRegister: false,
      manifest: {
        name: "gebites",
        short_name: "gebites",
        description: "A running game for friends: run loops, claim land.",
        start_url: "/",
        scope: "/",
        display: "standalone",
        orientation: "portrait",
        background_color: "#EEF3F8",
        theme_color: "#EEF3F8",
        icons: [
          { src: "/icon-192.png", sizes: "192x192", type: "image/png" },
          { src: "/icon-512.png", sizes: "512x512", type: "image/png" },
          { src: "/icon-maskable-512.png", sizes: "512x512", type: "image/png", purpose: "maskable" },
        ],
      },
      workbox: {
        // Only the app shell; the API is network only (never cached), tiles and glyphs come from the network too
        globPatterns: ["**/*.{js,mjs,css,html,svg,png,ttf,json,webmanifest}"],
        navigateFallback: "/index.html",
        navigateFallbackDenylist: [/^\/api\//, /^\/health$/, /^\/licenses\//],
        runtimeCaching: [],
        maximumFileSizeToCacheInBytes: 4 * 1024 * 1024,
        // Web Push: showing a push and opening the app on a tap (public/push-sw.js)
        importScripts: ["/push-sw.js"],
      },
    }),
  ],
  server: {
    // src/whatsNew.ts imports the app's whats-new.json from outside web/
    fs: { allow: [".", "../app/src/main/assets/whats-new.json"] },
    proxy: mode === "mock" ? undefined : { "/api": "http://127.0.0.1:8473" },
  },
  build: {
    target: "es2022",
    chunkSizeWarningLimit: 1500,
  },
}));
