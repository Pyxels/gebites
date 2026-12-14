import { useEffect, useRef, useState } from "preact/hooks";
import { setUnauthorizedHandler } from "./api";
import { Toast } from "./components";
import { isStandalone } from "./install";
import { loadBrowserOk, loadPlayer, loadToken, wasSignedOut } from "./storage";
import type { PlayerDto } from "./types";
import { useWorld } from "./world";
import { FirstStart } from "./screens/FirstStart";
import { HowItWorks } from "./screens/HowItWorks";
import { ImportScreen } from "./screens/ImportScreen";
import { InstallPage } from "./screens/InstallPage";
import { Landmarks } from "./screens/Landmarks";
import { Leaderboard } from "./screens/Leaderboard";
import { MapScreen, type MapIntent } from "./screens/MapScreen";
import { Settings } from "./screens/Settings";

export function App() {
  const [player, setPlayer] = useState<PlayerDto | null>(() => (loadToken() ? loadPlayer() : null));
  const [signedOut, setSignedOut] = useState(wasSignedOut);
  const [browserOk, setBrowserOk] = useState(() => isStandalone() || loadBrowserOk());

  useEffect(() => {
    setUnauthorizedHandler(() => {
      setSignedOut(true);
      setPlayer(null);
    });
  }, []);

  if (!player) {
    if (!browserOk) return <InstallPage onContinue={() => setBrowserOk(true)} />;
    return (
      <FirstStart
        signedOut={signedOut}
        onJoined={(p) => {
          setSignedOut(false);
          setPlayer(p);
        }}
      />
    );
  }
  return <Game key={player.id} me={player} onPlayerChanged={setPlayer} onLeft={() => setPlayer(null)} />;
}

type Screen = "map" | "leaderboard" | "settings" | "howto" | "import" | "landmarks";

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
  const screen = stack[stack.length - 1]!;

  const open = (s: Screen) => setStack((st) => [...st, s]);
  const back = () => setStack((st) => (st.length > 1 ? st.slice(0, -1) : st));
  const home = () => setStack(["map"]);
  const toast = (text: string) => {
    setToastText(text);
    if (toastTimer.current) clearTimeout(toastTimer.current);
    toastTimer.current = setTimeout(() => setToastText(null), 4000);
  };

  return (
    <div class="game">
      <MapScreen
        world={world}
        visible={screen === "map"}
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
        <ImportScreen owners={world.owners} onBack={home} onImported={() => void world.refresh()} />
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
    </div>
  );
}
