import { useEffect, useRef, useState } from "preact/hooks";
import { setUnauthorizedHandler } from "./api";
import { Icon, Toast } from "./components";
import { takePairLink } from "./device";
import { needsInstallPage } from "./install";
import { useEscape } from "./keys";
import { PANEL_WIDTH, useWide } from "./layout";
import { loadBrowserOk, loadPlayer, loadToken, wasSignedOut } from "./storage";
import type { PlayerDto } from "./types";
import { useWorld } from "./world";
import { FirstStart } from "./screens/FirstStart";
import { HowItWorks } from "./screens/HowItWorks";
import { ImportScreen, type DroppedFile } from "./screens/ImportScreen";
import { InstallPage } from "./screens/InstallPage";
import { Landmarks } from "./screens/Landmarks";
import { Leaderboard } from "./screens/Leaderboard";
import { MapScreen, type MapIntent } from "./screens/MapScreen";
import { Settings } from "./screens/Settings";

export function App() {
  const [player, setPlayer] = useState<PlayerDto | null>(() => (loadToken() ? loadPlayer() : null));
  const [signedOut, setSignedOut] = useState(wasSignedOut);
  const [browserOk, setBrowserOk] = useState(() => !needsInstallPage() || loadBrowserOk());
  // Opened from another device's pairing link: "I already play" with its code
  const [pairCode, setPairCode] = useState(takePairLink);
  // A pairing link opened in a tab that shows the app already: only the address' hash changes
  useEffect(() => {
    const onHash = () => {
      const code = takePairLink();
      if (code) setPairCode(code);
    };
    window.addEventListener("hashchange", onHash);
    return () => window.removeEventListener("hashchange", onHash);
  }, []);

  useEffect(() => {
    setUnauthorizedHandler(() => {
      setSignedOut(true);
      setPlayer(null);
    });
  }, []);

  if (!player) {
    if (!browserOk) return <InstallPage pairCode={pairCode} onContinue={() => setBrowserOk(true)} />;
    return (
      <FirstStart
        signedOut={signedOut}
        pairCode={pairCode}
        onJoined={(p) => {
          setSignedOut(false);
          setPairCode(null);
          setPlayer(p);
        }}
      />
    );
  }
  return (
    <Game
      key={player.id}
      me={player}
      onPlayerChanged={setPlayer}
      onLeft={() => {
        // A deliberate sign out: a poll's 401 in the meantime must not say the server forgot this device
        setSignedOut(false);
        setPlayer(null);
      }}
    />
  );
}

type Screen = "map" | "leaderboard" | "settings" | "howto" | "import" | "landmarks";

const hasFiles = (e: DragEvent) => e.dataTransfer?.types.includes("Files") === true;

/** A GPX file dragged over the window: whether one is over it now, and the one dropped. */
function useFileDrop(onDrop: (file: File) => void): boolean {
  const [dragging, setDragging] = useState(false);
  const latest = useRef(onDrop);
  latest.current = onDrop;
  useEffect(() => {
    // Enter and leave come for every element crossed: the window is left when they even out
    let depth = 0;
    const enter = (e: DragEvent) => {
      if (!hasFiles(e)) return;
      e.preventDefault();
      depth++;
      setDragging(true);
    };
    const over = (e: DragEvent) => {
      if (!hasFiles(e)) return;
      e.preventDefault();
      if (e.dataTransfer) e.dataTransfer.dropEffect = "copy";
    };
    const leave = (e: DragEvent) => {
      if (!hasFiles(e)) return;
      depth = Math.max(0, depth - 1);
      if (depth === 0) setDragging(false);
    };
    const drop = (e: DragEvent) => {
      if (!hasFiles(e)) return;
      // Not opened by the browser in place of the app
      e.preventDefault();
      depth = 0;
      setDragging(false);
      const file = e.dataTransfer?.files[0];
      if (file) latest.current(file);
    };
    window.addEventListener("dragenter", enter);
    window.addEventListener("dragover", over);
    window.addEventListener("dragleave", leave);
    window.addEventListener("drop", drop);
    return () => {
      window.removeEventListener("dragenter", enter);
      window.removeEventListener("dragover", over);
      window.removeEventListener("dragleave", leave);
      window.removeEventListener("drop", drop);
    };
  }, []);
  return dragging;
}

function Game({
  me,
  onPlayerChanged,
  onLeft,
}: {
  me: PlayerDto;
  onPlayerChanged: (p: PlayerDto) => void;
  onLeft: () => void;
}) {
  const world = useWorld(me);
  const [stack, setStack] = useState<Screen[]>(["map"]);
  const [intent, setIntent] = useState<MapIntent>(null);
  const [toastText, setToastText] = useState<string | null>(null);
  const toastTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const [dropped, setDropped] = useState<DroppedFile | null>(null);
  const screen = stack[stack.length - 1]!;
  // On a wide window the screens open as a panel beside the map, which stays in use
  const wide = useWide();
  const panelOpen = wide && screen !== "map";

  const open = (s: Screen) => setStack((st) => [...st, s]);
  const back = () => setStack((st) => (st.length > 1 ? st.slice(0, -1) : st));
  const home = () => setStack(["map"]);
  const toast = (text: string) => {
    setToastText(text);
    if (toastTimer.current) clearTimeout(toastTimer.current);
    toastTimer.current = setTimeout(() => setToastText(null), 4000);
  };

  useEscape(screen !== "map" && back);

  const dragging = useFileDrop((file) => {
    setDropped({ file, n: Date.now() });
    setStack(["map", "import"]);
  });

  return (
    <div class={`game${panelOpen ? " panel-open" : ""}`}>
      <MapScreen
        world={world}
        visible={screen === "map" || wide}
        panel={panelOpen ? PANEL_WIDTH : 0}
        intent={intent}
        onIntentDone={() => setIntent(null)}
        onOpenLeaderboard={() => open("leaderboard")}
        onOpenImport={() => open("import")}
        onOpenLandmarks={() => open("landmarks")}
        toast={toast}
      />
      {screen === "leaderboard" ? (
        <Leaderboard
          current={world.standings}
          owners={world.owners}
          onBack={back}
          onOpenSettings={() => open("settings")}
        />
      ) : null}
      {screen === "settings" ? (
        <Settings
          world={world}
          onBack={back}
          onHowItWorks={() => open("howto")}
          onPlayerChanged={onPlayerChanged}
          onLeft={onLeft}
        />
      ) : null}
      {screen === "howto" ? <HowItWorks onBack={back} /> : null}
      {screen === "import" ? (
        <ImportScreen
          owners={world.owners}
          dropped={dropped}
          onDroppedTaken={() => setDropped(null)}
          onBack={home}
          onImported={() => void world.refresh()}
        />
      ) : null}
      {screen === "landmarks" ? (
        <Landmarks
          world={world}
          onBack={back}
          toast={toast}
          onShow={(id) => {
            setIntent({ kind: "landmark", id });
            home();
          }}
          onPropose={() => {
            setIntent({ kind: "pick" });
            home();
          }}
        />
      ) : null}
      <Toast text={toastText} />
      {dragging ? (
        <div class="drop-overlay" aria-hidden="true">
          <div class="drop-card">
            <Icon name="file" size={40} />
            <strong>Drop the GPX file to import it</strong>
          </div>
        </div>
      ) : null}
    </div>
  );
}
