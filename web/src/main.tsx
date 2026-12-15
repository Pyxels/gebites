import { render } from "preact";
import { registerSW } from "virtual:pwa-register";
import { App } from "./app";
import { FeedbackProvider } from "./screens/Feedback";
import "./style.css";

// The badges on the map are drawn with Nunito: load its weights before the first one is drawn
const fonts = ["600", "700", "800", "900"].map((w) => document.fonts.load(`${w} 16px Nunito`).catch(() => []));

void Promise.all(fonts).then(() =>
  render(
    <FeedbackProvider>
      <App />
    </FeedbackProvider>,
    document.getElementById("app")!,
  ),
);

// The app shell comes from the cache. A new version waits and takes over once the app is out of sight (the reload
// then costs nothing on screen), so typed fields or an import under way are never thrown away
const updateSW = registerSW({
  immediate: true,
  onNeedRefresh() {
    document.addEventListener("visibilitychange", () => {
      if (document.visibilityState === "hidden") void updateSW(true);
    });
  },
});
