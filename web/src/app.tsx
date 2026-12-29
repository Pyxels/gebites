import { useContext, useEffect, useMemo, useRef, useState } from "preact/hooks";
import { api, ApiError, paths, setUnauthorizedHandler } from "./api";
import { Icon, Toast } from "./components";
import { takePairLink } from "./device";
import { FollowsContext, FollowStore, followingText, otherPlayers } from "./follows";
import { needsInstallPage } from "./install";
import { useEscape } from "./keys";
import { photoError } from "./landmarkPhotos";
import { PANEL_WIDTH, useWide } from "./layout";
import { agingChip, existed, isAfterSeen, monthStartDue, recapDue, shownMonthStart } from "./recap";
import { ReactionsContext, ReactionStore } from "./reactions";
import {
  loadBrowserOk,
  loadMonthStartSeen,
  loadPlayer,
  loadRecapSeen,
  loadToken,
  loadWhatsNewSeen,
  saveMonthStartSeen,
  saveRecapSeen,
  saveWhatsNewSeen,
  wasSignedOut,
  loadAgingOn,
  saveAgingOn,
} from "./storage";
import { PhotoRefusals } from "./types";
import type { MonthStartDto, PlayerDto, PushTarget, RecapDto } from "./types";
import { useView } from "./view";
import { useWorld } from "./world";
import { polarReturnText, takePolarReturn } from "./polar";
import { forgetPush, loadPushState, takeOpenTarget, usePush, type PushState } from "./push";
import { FeedbackIconButton, FeedbackContext, recordTrail, useTrailWatch } from "./screens/Feedback";
import { Followed } from "./screens/Followed";
import { FirstStart } from "./screens/FirstStart";
import { HowItWorks } from "./screens/HowItWorks";
import { ImportScreen, type DroppedFile } from "./screens/ImportScreen";
import { InstallPage } from "./screens/InstallPage";
import { Landmarks, useVotes } from "./screens/Landmarks";
import { Leaderboard } from "./screens/Leaderboard";
import { MapScreen, type MapIntent } from "./screens/MapScreen";
import { RunMenu } from "./screens/Dock";
import { MyRuns } from "./screens/MyRuns";
import { Recap } from "./screens/Recap";
import { ImportSettings } from "./screens/ImportSettings";
import { About, Devices, You } from "./screens/You";
import { WhatsNew } from "./screens/WhatsNew";
import { ENTRIES, helpSection, NEWEST_ID, unseenEntries, type WhatsNewTarget } from "./whatsNew";

export function App() {
  const [player, setPlayer] = useState<PlayerDto | null>(() => (loadToken() ? loadPlayer() : null));
  // Without an account nothing is new: a player who joins now is not told what changed before
  useEffect(() => {
    if (!player) saveWhatsNewSeen(NEWEST_ID);
  }, [player]);
  const [signedOut, setSignedOut] = useState(wasSignedOut);
  const [browserOk, setBrowserOk] = useState(() => !needsInstallPage() || loadBrowserOk());
  // Back from Polar's page (`#polar=connected`): taken out of the address before anything else reads it
  const [polarReturn, setPolarReturn] = useState(takePolarReturn);
  // Opened from another device's pairing link: "I already play" with its code
  const [pairCode, setPairCode] = useState(takePairLink);
  // Opened from a notification (`#open=run&run=...`): the screen it leads to
  const [openTarget, setOpenTarget] = useState(takeOpenTarget);
  // This device joined in this visit: the map does not ask about notifications right away
  const [joinedNow, setJoinedNow] = useState(false);
  // A pairing link opened in a tab that shows the app already: only the address' hash changes
  useEffect(() => {
    const onHash = () => {
      const polar = takePolarReturn();
      if (polar) setPolarReturn(polar);
      const code = takePairLink();
      if (code) setPairCode(code);
      const target = takeOpenTarget();
      if (target) setOpenTarget(target);
    };
    window.addEventListener("hashchange", onHash);
    return () => window.removeEventListener("hashchange", onHash);
  }, []);

  const feedback = useContext(FeedbackContext);
  const outside = !player ? (polarReturn ? "polar-return" : !browserOk ? "install" : "first-start") : null;
  useTrailWatch(outside ? { screen: outside, sync: "ok" } : null, feedback.on);

  useEffect(() => {
    setUnauthorizedHandler(() => {
      setSignedOut(true);
      setPlayer(null);
      // The server forgot this device, its subscription with it: the next account here starts without
      void forgetPush();
    });
  }, []);

  if (!player) {
    // Polar's page sent the browser back where this device has not joined (on an iPhone often Safari, not the app on
    // the home screen): the server has done its part, this only says how it went
    let page;
    if (polarReturn) page = <PolarReturnPage value={polarReturn} onDone={() => setPolarReturn(null)} />;
    else if (!browserOk) page = <InstallPage pairCode={pairCode} onContinue={() => setBrowserOk(true)} />;
    else
      page = (
        <FirstStart
          signedOut={signedOut}
          pairCode={pairCode}
          onJoined={(p) => {
            setSignedOut(false);
            setPairCode(null);
            setOpenTarget(null);
            setJoinedNow(true);
            setPlayer(p);
          }}
        />
      );
    return (
      <>
        {page}
        <FeedbackIconButton extraClass="lone-feedback corner-feedback" />
      </>
    );
  }
  return (
    <Game
      key={player.id}
      me={player}
      polarReturn={polarReturn}
      onPolarReturnShown={() => setPolarReturn(null)}
      openTarget={openTarget}
      onOpenTargetShown={() => setOpenTarget(null)}
      joinedNow={joinedNow}
      onPlayerChanged={setPlayer}
      onLeft={() => {
        // A deliberate sign out: a poll's 401 in the meantime must not say the server forgot this device
        setSignedOut(false);
        setPlayer(null);
      }}
    />
  );
}

/** Back from Polar's page in a browser that does not play here: how it went, and where to go on. */
function PolarReturnPage({ value, onDone }: { value: string; onDone: () => void }) {
  return (
    <div class="page center-page">
      <img class="app-icon" src="/apple-touch-icon.png" alt="" width={88} height={88} />
      <h1>Back from Polar</h1>
      <div class="card install-steps">
        <p>
          <strong>{polarReturnText(value)}</strong>
        </p>
        <p class="secondary">Go back to gebites on your home screen, or wherever you play.</p>
      </div>
      <button class="link small" onClick={onDone}>
        Open gebites here
      </button>
    </div>
  );
}

type Screen =
  | {
      kind:
        "map" | "leaderboard" | "you" | "devices" | "followed" | "about" | "howto" | "import" | "landmarks" | "myruns";
    }
  /** The leaderboard with a past [season] ("2026-11") open, from its recap or the new month's card. */
  | { kind: "leaderboard"; season: string }
  /** The recap of the final [season]: by itself once, from its notification or the leaderboard. */
  | { kind: "recap"; season: string; /** Told one screen at a time first. */ story?: boolean }
  /** What changed for the player: the new entries (from the map's card) or [all] (from the You screen). */
  | { kind: "whatsnew"; all: boolean }
  /** "How it works" opened at one [section] (its id), from an (i) button. */
  | { kind: "howto"; section: string }
  /** Import settings scrolled to one [section] ("garmin", "polar"). */
  | { kind: "importsettings"; section: string }
  /** A run's detail: over the map, which shows the run. */
  | { kind: "run"; runId: string }
  /** A pending proposal on the map, opened from the Landmarks screen, which Back returns to. */
  | { kind: "proposal"; id: string };

const MAP: Screen = { kind: "map" };

/** The screen in the feedback trail's and a report's words (as the app's, where it has the same). */
function trailName(s: Screen, mapMode: string | null): string {
  switch (s.kind) {
    case "map":
      return mapMode ?? "map";
    case "run":
      return "run-detail";
    case "leaderboard":
      return "standings";
    case "howto":
      return "how-it-works";
    case "myruns":
      return "my-runs";
    case "whatsnew":
      return "whats-new";
    case "you":
      return "settings";
    case "followed":
      return "followed-players";
    case "importsettings":
      return "import-settings";
    default:
      return s.kind;
  }
}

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
  polarReturn,
  onPolarReturnShown,
  openTarget,
  onOpenTargetShown,
  joinedNow,
  onPlayerChanged,
  onLeft,
}: {
  me: PlayerDto;
  /** Back from Polar's page: Import settings open with how it went. */
  polarReturn: string | null;
  onPolarReturnShown: () => void;
  /** Opened from a notification: the screen it leads to. */
  openTarget: PushTarget | null;
  onOpenTargetShown: () => void;
  /** This device joined in this visit (the map's question about notifications waits for an import then). */
  joinedNow: boolean;
  onPlayerChanged: (p: PlayerDto) => void;
  onLeft: () => void;
}) {
  const world = useWorld(me);
  const [stack, setStack] = useState<Screen[]>([MAP]);
  const [intent, setIntent] = useState<MapIntent>(null);
  const [toastText, setToastText] = useState<string | null>(null);
  const toastTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const [dropped, setDropped] = useState<DroppedFile | null>(null);
  const [runMenu, setRunMenu] = useState(false);
  const runMenuRef = useRef(runMenu);
  runMenuRef.current = runMenu;
  const screen = stack[stack.length - 1]!;
  // On a wide window the screens open as a panel beside the map, which stays in use; a run's detail is the map's
  const wide = useWide();
  const onMap = screen.kind === "map" || screen.kind === "run" || screen.kind === "proposal";
  const panelOpen = wide && !onMap;

  /** The screen [s] on top; open already (the dock beside a panel), back to it instead of a second one. */
  const open = (s: Screen["kind"]) =>
    setStack((st) => {
      const at = st.findIndex((x) => x.kind === s && !("season" in x) && !("section" in x));
      return at > 0 ? st.slice(0, at + 1) : [...st, { kind: s } as Screen];
    });
  const openRun = (runId: string) => setStack((st) => [...st, { kind: "run", runId }]);
  const [whatsNewSeen, setWhatsNewSeen] = useState(loadWhatsNewSeen);
  const whatsNew = unseenEntries(ENTRIES, whatsNewSeen);
  const seeWhatsNew = () => {
    saveWhatsNewSeen(NEWEST_ID);
    setWhatsNewSeen(NEWEST_ID);
  };
  const back = () => {
    // Its list closed: seen. Left through an entry's button it is not, so its card stays on the map
    if (screen.kind === "whatsnew") seeWhatsNew();
    setStack((st) => (st.length > 1 ? st.slice(0, -1) : st));
  };
  /** An entry's button on the What's new list: its screen over the list, history on the map. */
  const openFromWhatsNew = (target: WhatsNewTarget) => {
    const section = helpSection(target);
    if (section) setStack((st) => [...st, { kind: "howto", section }]);
    else if (target === "history") {
      setIntent({ kind: "history" });
      home();
    } else open(target === "standings" ? "leaderboard" : (target as "landmarks" | "import"));
  };
  // A vote taken and the proposal approved by it both close the view of [id]: once, and never another one
  const closeProposal = (id: string) =>
    setStack((st) => {
      const top = st[st.length - 1];
      return top?.kind === "proposal" && top.id === id ? st.slice(0, -1) : st;
    });
  const home = () => setStack([MAP]);
  const feedback = useContext(FeedbackContext);
  const [mapMode, setMapMode] = useState<string | null>(null);
  useTrailWatch(
    {
      screen: trailName(screen, mapMode),
      sync: world.sync,
      failedSinceMs: world.failedSinceMs,
      lastOkMs: world.lastOkMs,
      runId: screen.kind === "run" ? screen.runId : null,
    },
    feedback.on,
  );
  const toast = (text: string) => {
    // Its kind only: a toast's words can hold names
    recordTrail({ kind: "message", what: "toast" });
    setToastText(text);
    if (toastTimer.current) clearTimeout(toastTimer.current);
    toastTimer.current = setTimeout(() => setToastText(null), 4000);
  };
  const votes = useVotes(world, toast);
  // Whom I follow, for the bells and the page alike
  const ownersRef = useRef(world.owners);
  ownersRef.current = world.owners;
  const toastRef = useRef(toast);
  toastRef.current = toast;
  const follows = useMemo(
    () =>
      new FollowStore(api, {
        others: () => otherPlayers(ownersRef.current).map((p) => p.id),
        onFollowing: async (tap) => {
          // Its row says it
          if (tap.kind === "new") return;
          const name = tap.kind === "player" ? ownersRef.current.resolve(tap.id).name : null;
          toastRef.current(followingText(name, await loadPushState().catch((): PushState => "failed")));
        },
        onFailed: () => toastRef.current("That did not work. Try again when online."),
      }),
    [],
  );
  useEffect(() => () => follows.close(), [follows]);
  // The reactions to landmark photos (rule 47), asked for after each poll that worked
  const refreshRef = useRef(world.refresh);
  refreshRef.current = world.refresh;
  const reactions = useMemo(
    () =>
      new ReactionStore(api, me.id, (e) => {
        toastRef.current(photoError(e));
        // The photo went meanwhile: the card shows it no longer
        if (e instanceof ApiError && e.code === PhotoRefusals.NO_PHOTO) void refreshRef.current();
      }),
    [me.id],
  );
  useEffect(() => () => reactions.close(), [reactions]);
  useEffect(() => {
    if (world.lastOkMs) void reactions.load();
  }, [reactions, world.lastOkMs]);

  // A recap takes Escape itself: its story ends in its overview first
  useEscape(screen.kind !== "map" && screen.kind !== "recap" && back);

  useEffect(() => {
    if (!polarReturn) return;
    setStack([MAP, { kind: "importsettings", section: "polar" }]);
    toast(polarReturnText(polarReturn));
    onPolarReturnShown();
  }, [polarReturn]);

  /** A notification tapped: its screen over the map, whatever was open. */
  const openFromNotification = (t: PushTarget) => {
    switch (t.screen) {
      case "run":
        setStack(t.runId ? [MAP, { kind: "run", runId: t.runId }] : [MAP]);
        break;
      case "leaderboard":
        setStack([MAP, t.season ? { kind: "leaderboard", season: t.season } : { kind: "leaderboard" }]);
        break;
      case "recap":
        if (t.season && isAfterSeen(t.season, loadRecapSeen())) saveRecapSeen(t.season);
        setStack([MAP, t.season ? { kind: "recap", season: t.season, story: true } : { kind: "leaderboard" }]);
        break;
      case "landmarks":
      case "import":
        setStack([MAP, { kind: t.screen }]);
        break;
      case "landmark":
        setStack([MAP]);
        if (t.landmarkId) setIntent({ kind: "landmark", id: t.landmarkId, pictureId: t.pictureId });
        break;
      default:
        setStack([MAP]);
    }
    setRunMenu(false);
    // What it tells about happened since the last poll
    void world.refresh();
  };
  const push = usePush(openFromNotification);
  // Imported in this visit: the map may ask about notifications even right after joining
  const [imported, setImported] = useState(false);

  useEffect(() => {
    if (!openTarget) return;
    openFromNotification(openTarget);
    onOpenTargetShown();
  }, [openTarget]);

  // Last month's recap opens by itself once it is final, once per device, over the plain map; not for a player who
  // joined after it ended
  const stackRef = useRef(stack);
  stackRef.current = stack;
  // Nor under the open Run menu, whose rows would replace it
  const plainMap = () => stackRef.current.length === 1 && !runMenuRef.current;
  useEffect(() => {
    const due = recapDue(Date.now(), loadRecapSeen());
    if (!due || !plainMap()) return;
    let gone = false;
    api.view<RecapDto>(paths.recap(due)).then(
      (recap) => {
        if (gone || !recap || !plainMap()) return;
        // Remembered either way: opened now, or never this player's to open by itself
        saveRecapSeen(due);
        if (existed(recap)) setStack([MAP, { kind: "recap", season: due, story: true }]);
      },
      () => {},
    );
    return () => {
      gone = true;
    };
  }, [world.version, stack.length, runMenu]);

  // The new month's card, while last month is provisional, until put away
  const [agingOn, setAgingOn] = useState(loadAgingOn);
  const [monthStartSeen, setMonthStartSeen] = useState(loadMonthStartSeen);
  const startDue = monthStartDue(Date.now(), monthStartSeen);
  const { data: start } = useView<MonthStartDto>(startDue ? paths.monthStart() : null, world.version);
  const monthStart = shownMonthStart(start, startDue);
  const openStandings = (season: string) => setStack((st) => [...st, { kind: "leaderboard", season }]);

  /** A GPX file dropped on the window or chosen in the Run menu: the Import screen reads it. */
  const importFile = (file: File) => {
    setRunMenu(false);
    setDropped({ file, n: Date.now() });
    setStack([MAP, { kind: "import" }]);
  };
  const dragging = useFileDrop(importFile);

  /** A row of the Run menu: its screen over the map, the menu closed. */
  const leaveMenu = (s: Screen) => {
    setRunMenu(false);
    setStack([MAP, s]);
  };

  /** The screen of [s] (not the map, not a run's detail). */
  const render = (s: Screen) => {
    switch (s.kind) {
      case "leaderboard":
        return (
          <Leaderboard
            current={world.standings}
            season={"season" in s ? s.season : undefined}
            owners={world.owners}
            onBack={back}
            onOpenPlayer={(id) => {
              setIntent({ kind: "player", id });
              home();
            }}
            onOpenRecap={(season) => setStack((st) => [...st, { kind: "recap", season }])}
            onHowPoints={() => setStack((st) => [...st, { kind: "howto", section: "points" }])}
          />
        );
      case "recap":
        return (
          <Recap
            season={s.season}
            owners={world.owners}
            version={world.version}
            story={s.story}
            onStory={(story) => setStack((st) => st.map((x) => (x === s ? { ...s, story } : x)))}
            onClose={back}
            onOpenStandings={(season) => {
              // From the leaderboard's month: back there, that month open; else the leaderboard over the recap, so
              // Back returns to it
              const under = stack[stack.length - 2];
              if (under?.kind === "leaderboard")
                setStack((st) => [...st.slice(0, -2), { kind: "leaderboard", season }]);
              else setStack((st) => [...st, { kind: "leaderboard", season }]);
            }}
            onShowMyLand={() => {
              setIntent({ kind: "player", id: me.id });
              home();
            }}
            onImport={() => setStack([MAP, { kind: "import" }])}
            onShowAging={(step) => {
              setIntent({ kind: "aging", step });
              home();
              // Says what the outline on the map is
              toast(agingChip(step, Date.now()));
            }}
            onHowItWorks={() => open("howto")}
            onHowAwards={() => setStack((st) => [...st, { kind: "howto", section: "awards" }])}
          />
        );
      case "you":
        return (
          <You
            world={world}
            push={push}
            active={s === screen}
            agingOn={agingOn}
            onAgingOn={(on) => {
              saveAgingOn(on);
              setAgingOn(on);
            }}
            onBack={back}
            onDevices={() => open("devices")}
            onFollowed={() => open("followed")}
            onHowItWorks={() => open("howto")}
            onWhatsNew={() => setStack((st) => [...st, { kind: "whatsnew", all: true }])}
            onAbout={() => open("about")}
            onPlayerChanged={onPlayerChanged}
            onLeft={onLeft}
          />
        );
      case "devices":
        return <Devices onBack={back} />;
      case "followed":
        return <Followed owners={world.owners} push={push} onBack={back} />;
      case "about":
        return <About onBack={back} />;
      case "importsettings":
        return <ImportSettings world={world} active={s === screen} section={s.section} onBack={back} />;
      case "howto":
        return <HowItWorks onBack={back} section={"section" in s ? s.section : undefined} colorIndex={me.colorIndex} />;
      case "whatsnew":
        return <WhatsNew entries={s.all ? ENTRIES : whatsNew} onBack={back} onTry={openFromWhatsNew} />;
      case "myruns":
        return <MyRuns owners={world.owners} version={world.version} onBack={back} onOpen={openRun} />;
      case "import":
        return (
          <ImportScreen
            owners={world.owners}
            version={world.version}
            dropped={dropped}
            onDroppedTaken={() => setDropped(null)}
            onBack={back}
            onDone={home}
            active={s === screen}
            onImported={() => {
              recordTrail({ kind: "action", what: "imported" });
              setImported(true);
              void world.refresh();
            }}
            onChanged={world.changed}
            onOpenRun={openRun}
            onConnect={(section) => setStack((st) => [...st, { kind: "importsettings", section }])}
            toast={toast}
          />
        );
      case "landmarks":
        return (
          <Landmarks
            world={world}
            votes={votes}
            onBack={back}
            toast={toast}
            onShow={(id) => {
              setIntent({ kind: "landmark", id });
              home();
            }}
            onShowProposal={(id) => setStack((st) => [...st, { kind: "proposal", id }])}
            onPropose={() => {
              setIntent({ kind: "pick" });
              home();
            }}
          />
        );
      default:
        return null;
    }
  };

  return (
    <FollowsContext.Provider value={follows}>
      <ReactionsContext.Provider value={reactions}>
        <div class={`game${panelOpen ? " panel-open" : ""}`}>
          <MapScreen
            world={world}
            visible={onMap || wide}
            wide={wide}
            panel={panelOpen ? PANEL_WIDTH : 0}
            intent={intent}
            onIntentDone={() => setIntent(null)}
            detail={screen.kind === "run" ? { runId: screen.runId, onBack: back, onHome: home } : null}
            proposal={
              screen.kind === "proposal" ? { id: screen.id, votes, onBack: () => closeProposal(screen.id) } : null
            }
            onOpenRun={openRun}
            onOpenLeaderboard={() => open("leaderboard")}
            standingsOpen={panelOpen && screen.kind === "leaderboard"}
            onCloseLeaderboard={back}
            onOpenPlayer={(id) => {
              setIntent({ kind: "player", id });
              home();
            }}
            onOpenRunMenu={() => setRunMenu(true)}
            onOpenLandmarks={() => open("landmarks")}
            monthStart={monthStart}
            onMonthStartDone={() => {
              if (monthStart) saveMonthStartSeen(monthStart.season);
              setMonthStartSeen(monthStart?.season ?? null);
            }}
            onOpenSeason={openStandings}
            whatsNew={whatsNew}
            whatsNewOpen={stack.some((s) => s.kind === "whatsnew")}
            onOpenWhatsNew={() => setStack([MAP, { kind: "whatsnew", all: false }])}
            onWhatsNewDone={seeWhatsNew}
            agingOn={agingOn}
            onShowAging={(step) => {
              // Acted on: the card is put away, the land shown
              if (monthStart) saveMonthStartSeen(monthStart.season);
              setMonthStartSeen(monthStart?.season ?? null);
              setIntent({ kind: "aging", step });
              toast(agingChip(step, Date.now()));
            }}
            // Its panel beside the map open already: nothing on top of it
            onOpenYou={() => (screen.kind === "you" ? undefined : setStack([MAP, { kind: "you" }]))}
            onHowItWorks={() => open("howto")}
            onMode={setMapMode}
            toast={toast}
            push={push}
            mayAskPush={!joinedNow || imported}
          />
          {/* Every screen of the stack stays (its place, a summary shown) while one opened from it is on top */}
          {stack.map((s, i) =>
            s.kind === "map" || s.kind === "run" || s.kind === "proposal" ? null : (
              <div
                key={`${i}-${s.kind}${"season" in s ? s.season : ""}${"section" in s ? s.section : ""}`}
                class="screen-slot"
                style={s === screen ? undefined : { display: "none" }}
              >
                {render(s)}
              </div>
            ),
          )}
          {runMenu ? (
            <RunMenu
              owners={world.owners}
              version={world.version}
              onClose={() => setRunMenu(false)}
              onFile={importFile}
              onOpenRun={(id) => leaveMenu({ kind: "run", runId: id })}
              onOpenMyRuns={() => leaveMenu({ kind: "myruns" })}
              onOpenImport={() => leaveMenu({ kind: "import" })}
              onOpenSettings={(section) => leaveMenu({ kind: "importsettings", section })}
              onChanged={world.changed}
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
      </ReactionsContext.Provider>
    </FollowsContext.Provider>
  );
}
