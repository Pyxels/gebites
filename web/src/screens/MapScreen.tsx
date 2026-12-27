import { useEffect, useMemo, useRef, useState } from "preact/hooks";
import { api, cachedView, paths } from "../api";
import { Icon, LandmarkBadge, RankCircle } from "../components";
import { useEscape } from "../keys";
import {
  FINAL_AFTER_MS,
  formatMonth,
  formatPointsCompact,
  formatRowPoints,
  formatShortDay,
  joinNames,
  previousSeason,
  rankText,
  seasonDaysSpoken,
  seasonEndMs,
  seasonKey,
  seasonOf,
  seasonPill,
  stripOpensPlayer,
} from "../format";
import { showsWelcome, WELCOME_TEXT, WELCOME_TITLE } from "../onboarding";
import { provisionalPill } from "../recap";
import {
  myPending,
  myVote,
  needsMyVote,
  pickRefusal,
  stateOf,
  tooManyText,
  LANDMARK_HA,
  MAX_PENDING,
} from "../landmarks";
import { PANEL_WIDTH } from "../layout";
import { shouldAsk, type Push } from "../push";
import { loadPushAsked, savePushAsked } from "../storage";
import { BoardMap, PICK_ZOOM, type Tap } from "../map/board";
import {
  approvedLandmarks,
  circles,
  landBounds,
  NO_OVERLAY,
  pendingFeatures,
  pendingLandmarks,
  renderView,
  type Bounds,
  type ImageMakers,
  type Overlay,
} from "../map/features";
import { playerColor } from "../palette";
import type {
  AgingStepDto,
  HistoryFrameDto,
  JoinRequestDto,
  LandmarkDto,
  LonLat,
  MapViewDto,
  MonthStartDto,
  MyViewDto,
  RunDetailDto,
  StandingDto,
} from "../types";
import { landTakenText, useLandTaken, LAND_OUTLINE_MS, type LandTaken } from "../taken";
import { useMapMotion } from "../motion";
import { countedRow, rowTenths, useCounted } from "../count";
import { useView } from "../view";
import type { World } from "../world";
import { FeedbackButton } from "./Feedback";
import { HistoryPanel, RecentRuns, type RunPick } from "./History";
import { useNow, type MapContext } from "./mapContext";
import { ProposeSheet } from "./ProposeSheet";
import { MonthStartCard } from "./Recap";
import { WhatsNewCard } from "./WhatsNew";
import type { WhatsNewEntry } from "../whatsNew";
import { LandmarkPhoto } from "./LandmarkPhoto";
import { Progress, type Votes } from "./Landmarks";
import { JoinRequestCard, RunDetail } from "./RunDetail";
import { LandStoryCard, PlayerViewCard } from "./Stories";

/** "My location" zooms in at least this far, to the streets around me. */
const MY_LOCATION_ZOOM = 15;
/** "My location" takes a position up to this old, and waits this long for a new one. */
const LOCATION_MAX_AGE_MS = 60_000;
const LOCATION_TIMEOUT_MS = 15_000;
/** A request still unanswered this long after its timeout no longer holds back a new tap. */
const LOCATION_GRACE_MS = 5_000;
/** How long the dot of "My location" shows. */
const MY_LOCATION_DOT_MS = 60_000;

/** Room the strip (top) and the buttons (bottom) leave for framed land. */
const INSETS = { top: 150, bottom: 200 };

/** What the map is asked to do when it comes back from another screen. */
export type MapIntent =
  | { kind: "landmark"; id: string }
  | { kind: "pick" }
  /** History, from a What's new entry. */
  | { kind: "history" }
  /** A leaderboard row: that player's view. */
  | { kind: "player"; id: string }
  /** The next aging step of my land (from the recap or the new month's card): framed and outlined for a moment. */
  | { kind: "aging"; step: AgingStepDto }
  | null;

/** The land that ages next stays outlined this long when shown from the recap or the new month's card. */
const AGING_OUTLINE_MS = 3_000;

type Card =
  /** The story of the land at [at]; in history up to claim [seq]. */
  | { kind: "land"; at: LonLat; seq?: number }
  | { kind: "player"; id: string; selected: number | null }
  | { kind: "landmark"; id: string }
  | null;

/** A pending proposal shown on the map ([id]), from its row on the Landmarks screen. */
export interface ProposalNav {
  id: string;
  /** The Landmarks screen's votes: one sent here shows there too. */
  votes: Votes;
  /** Close, Back, a vote the server took or the proposal no longer pending: back to the list. */
  onBack: () => void;
}

/** Each side of the spot a proposal on the map frames. */
const PROPOSAL_FRAME_AROUND_M = 400;

/** A run's detail over the map, opened from a story, My runs or an import's summary. */
export interface DetailNav {
  runId: string;
  /** Back to where it was opened. */
  onBack: () => void;
  /** The card's X: straight to the map. */
  onHome: () => void;
}

export function MapScreen({
  world,
  visible,
  wide,
  panel,
  intent,
  onIntentDone,
  detail,
  proposal = null,
  onOpenRun,
  onOpenLeaderboard,
  onCloseLeaderboard = () => {},
  standingsOpen = false,
  onOpenPlayer = () => {},
  onOpenImport,
  onOpenLandmarks,
  toast,
  push,
  mayAskPush,
  monthStart = null,
  onMonthStartDone = () => {},
  onOpenSeason = () => {},
  onShowAging = () => {},
  onHowItWorks = () => {},
  whatsNew = [],
  whatsNewOpen = false,
  onOpenWhatsNew = () => {},
  onWhatsNewDone = () => {},
  onMode = () => {},
}: {
  world: World;
  visible: boolean;
  wide: boolean;
  /** Width of a screen's panel over the map's left side (a wide window), 0 without. */
  panel: number;
  intent: MapIntent;
  onIntentDone: () => void;
  detail: DetailNav | null;
  /** A pending proposal shown on the map: taps and long presses open nothing meanwhile. */
  proposal?: ProposalNav | null;
  /** Opens a run's detail (from a land story, or land tapped in a detail). */
  onOpenRun: (runId: string) => void;
  onOpenLeaderboard: () => void;
  /** The Standings button while their panel is open: closes it. */
  onCloseLeaderboard?: () => void;
  /** The standings are open as a panel beside the map (a wide window): the strip hides, Standings shows selected. */
  standingsOpen?: boolean;
  /** A strip card of a player with land: their view on the map (my own card: my land). */
  onOpenPlayer?: (playerId: string) => void;
  onOpenImport: () => void;
  onOpenLandmarks: () => void;
  toast: (text: string) => void;
  push: Push;
  /** Not right after joining (unless an import followed): the question about notifications may show. */
  mayAskPush: boolean;
  /** The new month's card while last month is provisional, null when it does not show. */
  monthStart?: MonthStartDto | null;
  /** Got it on the new month's card. */
  onMonthStartDone?: () => void;
  /** Last month's standings, from the new month's card or the provisional pill. */
  onOpenSeason?: (season: string) => void;
  /** The aging note on the new month's card tapped: the card is put away and the land shown. */
  onShowAging?: (step: AgingStepDto) => void;
  /** "How it works", from the season pill and the newcomer's card. */
  onHowItWorks?: () => void;
  /** What changed for the player that this browser has not shown yet: a card, until seen or put away. */
  whatsNew?: WhatsNewEntry[];
  /** Its list is open beside the map: no card, and none takes its place meanwhile. */
  whatsNewOpen?: boolean;
  onOpenWhatsNew?: () => void;
  onWhatsNewDone?: () => void;
  /** What the map shows besides itself, for the feedback trail: history, pick-landmark (with its proposal) or null. */
  onMode?: (mode: string | null) => void;
}) {
  const container = useRef<HTMLDivElement>(null);
  const cardArea = useRef<HTMLDivElement>(null);
  const historyArea = useRef<HTMLDivElement>(null);
  const proposalArea = useRef<HTMLDivElement>(null);
  const detailArea = useRef<HTMLDivElement>(null);
  const board = useRef<BoardMap | null>(null);
  const [card, setCard] = useState<Card>(null);
  const [history, setHistory] = useState(false);
  const [frame, setFrame] = useState<HistoryFrameDto | null>(null);
  // History's Recent runs open, and the run last picked there
  const [runsOpen, setRunsOpen] = useState(false);
  const [runPick, setRunPick] = useState<RunPick | null>(null);
  const [overlay, setOverlay] = useState<Overlay>(NO_OVERLAY);
  const [picking, setPicking] = useState<LonLat | null>(null);
  const [placing, setPlacing] = useState<LonLat | null>(null);
  const [center, setCenter] = useState<LonLat | null>(null);
  const [pushAsked, setPushAsked] = useState(loadPushAsked);
  const mode = picking || placing ? "pick-landmark" : history ? "history" : null;
  useEffect(() => onMode(mode), [mode]);
  const { view, owners, standings } = world;
  const me = owners.me!;
  const landmarks = view?.landmarks ?? [];

  // A card of the map's own as a panel beside it: on a wide window without a screen's panel there
  const storyCard = card?.kind === "land" || card?.kind === "player";
  const asPanel = wide && panel === 0;
  // On a wide window Recent runs is the panel beside the map, giving way to a land story opened from history
  const runsPanel = history && runsOpen && asPanel && !storyCard;
  const mapPanel = asPanel && (detail !== null || storyCard || runsPanel);
  const padding = panel || (mapPanel ? PANEL_WIDTH : 0);

  // Handlers read the latest state through refs: the map is made once
  const latest = useRef({
    picking,
    card,
    history,
    frame,
    detail,
    proposal,
    startPicking: (_at: LonLat | null) => {},
    tap: (_t: Tap) => {},
  });

  const startPicking = (at: LonLat | null) => {
    const waiting = myPending(landmarks, me.id).length;
    if (waiting >= MAX_PENDING) {
      toast(tooManyText(waiting));
      return;
    }
    setCard(null);
    const spot = at ?? board.current?.center() ?? null;
    if (!spot) return;
    board.current?.flyTo(spot, Math.max(board.current.map.getZoom(), PICK_ZOOM));
    setCenter(spot);
    setPicking(spot);
  };

  /** Land tapped in a run's detail: the run that took it for its holders now (not the run shown, nor its share). */
  const tapInDetail = async (d: DetailNav, at: LonLat) => {
    try {
      const story = await api.landStory(at[0], at[1]);
      if (!story?.runId || story.runId === d.runId) return;
      const shown = cachedView<RunDetailDto>(paths.run(d.runId));
      if (shown && story.owners.includes(shown.runner) && (shown.sharedWith ?? []).includes(story.claimer)) return;
      onOpenRun(story.runId);
    } catch {
      // Nothing opens without an answer
    }
  };

  const tap = (t: Tap) => {
    if (picking || proposal) return;
    if (detail) {
      if (t.kind === "land") void tapInDetail(detail, t.lngLat);
      else if (t.kind === "badge") void tapInDetail(detail, t.at);
      return;
    }
    if (history) {
      const seq = frame?.seq ?? 0;
      if (t.kind === "land") setCard({ kind: "land", at: t.lngLat, seq });
      else if (t.kind === "badge") setCard({ kind: "land", at: t.at, seq });
      else if (t.kind === "landmark") setCard({ kind: "landmark", id: t.id });
      else setCard(null);
      return;
    }
    if (t.kind === "landmark") setCard({ kind: "landmark", id: t.id });
    else if (t.kind === "land") setCard({ kind: "land", at: t.lngLat });
    else if (t.kind === "badge") {
      // A player's own badge opens their view; a shared badge tells the land's story
      const owners = t.key.split("+");
      if (owners.length === 1) setCard({ kind: "player", id: owners[0]!, selected: null });
      else setCard({ kind: "land", at: t.at });
    } else setCard(null);
  };
  latest.current = { picking, card, history, frame, detail, proposal, startPicking, tap };

  useEffect(() => {
    if (!container.current) return;
    const b = new BoardMap(container.current, {
      onTap: (t: Tap) => latest.current.tap(t),
      onLongPress: (at) => {
        const l = latest.current;
        if (l.picking || l.card || l.history || l.detail || l.proposal) return;
        l.startPicking(at);
      },
    });
    b.map.on("move", () => {
      if (latest.current.picking) {
        const c = b.map.getCenter();
        setCenter([c.lng, c.lat]);
      }
    });
    board.current = b;
    return () => b.map.remove();
  }, []);

  // The map was hidden under another screen: it may have missed a size change
  useEffect(() => {
    if (visible) board.current?.resize();
  }, [visible]);

  // A panel beside the map: framing and flights keep out from under it
  useEffect(() => board.current?.setPanel(padding), [padding]);

  useEffect(() => void board.current?.setOverlay(overlay), [overlay]);

  // Escape closes the card (the detail is the app's to close)
  useEscape(card && !picking && !detail && !proposal ? () => setCard(null) : null);
  useEscape(history && !card && !detail && !proposal && !runsOpen ? () => setHistory(false) : null);
  useEscape(picking && !placing ? () => setPicking(null) : null);

  // History shows the world of its moment: land, badges, the landmarks approved by then with their holders then
  const shownView = useMemo<MapViewDto | null>(() => {
    if (!view) return null;
    if (!history || !frame || detail) return view;
    return {
      ...view,
      lands: frame.lands,
      badges: frame.badges,
      holders: frame.holders,
      landmarks: view.landmarks.filter(
        (l) => l.state === "approved" && l.approvedAtMs !== undefined && l.approvedAtMs <= frame.atMs,
      ),
      tracks: {},
    };
  }, [view, history, frame, detail !== null]);
  const render = useMemo(() => (shownView ? renderView(shownView, owners) : null), [shownView, owners]);
  // The map on screen with nothing over it: land not shown yet stamps in, land that reached its next aging step fades
  const home = visible && !detail && !proposal && !card && !history && !picking && !placing;
  const motion = useMapMotion(me.id, home, owners, () => board.current);

  useEffect(() => {
    const b = board.current;
    if (!b || !render || !view || !shownView) return;
    // The first time: my land, else all land; afterwards the camera stays where the player left it. Before the motion
    // plays, so what moves is judged in view by the camera the land shows in (both wait for the map in this order)
    const frame = () => {
      if (!b.hasCamera) void b.frame(landBounds(view, me.id) ?? landBounds(view), INSETS);
    };
    const draw = () => {
      void b.show(render, playerColor(owners.resolve(me.id).colorIndex).base);
      if (shownView === view) motion.drawn(view);
    };
    // A new view's land waits for what moves in it, then shows in the same task as the old look over it
    const held = shownView === view ? motion.hold(view) : null;
    if (!held) {
      frame();
      draw();
      return;
    }
    let gone = false;
    void held.then((play) => {
      if (gone) return;
      frame();
      play();
      draw();
    });
    return () => {
      gone = true;
    };
  }, [render]);

  // A proposal on the map: the pending one shown (the poll's or the vote the server took), else null
  const shownProposal = proposal
    ? (proposal.votes.landmarks.find((l) => l.id === proposal.id && stateOf(l) === "pending") ?? null)
    : null;

  // Picking: the pending proposals as hollow markers, 300 m circles around them and the approved landmarks. A
  // proposal on the map: its hollow marker alone
  useEffect(() => {
    const b = board.current;
    if (!b) return;
    const images: ImageMakers = new Map();
    if (shownProposal) {
      void b.setPicking({ pending: pendingFeatures([shownProposal], images), images, circles: circles([], 0) });
      return;
    }
    if (!picking) {
      void b.setPicking(null);
      return;
    }
    const pending = pendingLandmarks(landmarks);
    const around = [...approvedLandmarks(landmarks), ...pending].map((l) => [l.lon, l.lat] as LonLat);
    void b.setPicking({ pending: pendingFeatures(pending, images), images, circles: circles(around, 300) });
  }, [picking, view, shownProposal?.id]);

  // A proposal opened: the cards over the map close and the spot is framed above its card, each time anew
  useEffect(() => {
    if (!proposal || !shownProposal) return;
    setCard(null);
    setHistory(false);
    setPicking(null);
    const { lon, lat } = shownProposal;
    const dLat = PROPOSAL_FRAME_AROUND_M / 111_320;
    const dLon = dLat / Math.cos((lat * Math.PI) / 180);
    // Its card sits at the bottom on every window, wide ones too
    const cardHeight = proposalArea.current?.getBoundingClientRect().height ?? 0;
    void board.current?.fit(
      [
        [lon - dLon, lat - dLat],
        [lon + dLon, lat + dLat],
      ],
      { top: 80, bottom: cardHeight + 24 },
    );
  }, [proposal?.id]);

  // A proposal no longer pending (approved, expired, gone) closes the view
  useEffect(() => {
    if (proposal && view && !shownProposal) proposal.onBack();
  }, [proposal?.id, view, !!shownProposal]);

  // Back from another screen with something to show
  useEffect(() => {
    if (!intent || !visible) return;
    if (intent.kind === "pick") {
      startPicking(null);
    } else if (intent.kind === "history") {
      setCard(null);
      if (view && view.lastSeq > 0) setHistory(true);
    } else if (intent.kind === "player") {
      setHistory(false);
      setCard({ kind: "player", id: intent.id, selected: null });
    } else if (intent.kind === "aging") {
      setHistory(false);
      setCard(null);
      const b = intent.step.bounds;
      const polygons = intent.step.polygons ?? [];
      if (b && b.length === 4) {
        void board.current?.fit(
          [
            [b[0]!, b[1]!],
            [b[2]!, b[3]!],
          ],
          INSETS,
        );
      }
      if (polygons.length)
        void board.current?.flashReached(
          polygons,
          playerColor(owners.resolve(me.id).colorIndex).base,
          AGING_OUTLINE_MS,
        );
    } else {
      const l = landmarks.find((x) => x.id === intent.id);
      if (l) {
        board.current?.flyTo([l.lon, l.lat], Math.max(board.current.map.getZoom(), PICK_ZOOM));
        setCard({ kind: "landmark", id: l.id });
      }
    }
    onIntentDone();
  }, [intent, visible]);

  // Leaving history: the claim reached no longer outlined, the land of now again
  useEffect(() => {
    if (history) return;
    setFrame(null);
    setRunsOpen(false);
    setRunPick(null);
    void board.current?.clearReached();
    // A card of history's moment closes with it
    setCard((c) => ((c?.kind === "land" && c.seq != null) || c?.kind === "landmark" ? null : c));
  }, [history]);

  // The map's own cards and history stay mounted (hidden) under a run's detail, so Back finds them as they were
  const cardsCtx: MapContext = {
    world,
    active: !detail,
    asPanel,
    cardRef: cardArea,
    setOverlay,
    fit: (bounds: Bounds | null) => {
      const b = board.current;
      if (!b || latest.current.detail) return;
      if (latest.current.history) {
        // History's panel sits at the bottom of the map on every window, wide ones too
        const panelHeight = historyArea.current?.getBoundingClientRect().height ?? 0;
        void b.fit(bounds, { top: INSETS.top, bottom: panelHeight + 24 });
        return;
      }
      const phoneCard = !asPanel ? (cardArea.current?.getBoundingClientRect().height ?? 0) : 0;
      void b.fit(bounds, { top: 120, bottom: phoneCard + 24 });
    },
    flash: (polygons, color) => void board.current?.flashReached(polygons, color),
    play: (p) => void board.current?.playRun(p),
    stopPlay: () => void board.current?.stopPlay(),
    toast,
  };
  const ctx = cardsCtx;
  const detailCtx: MapContext = {
    ...cardsCtx,
    active: true,
    cardRef: detailArea,
    fit: (bounds: Bounds | null) => {
      const b = board.current;
      if (!b) return;
      const phoneCard = !asPanel ? (detailArea.current?.getBoundingClientRect().height ?? 0) : 0;
      void b.fit(bounds, { top: 80, bottom: phoneCard + 24 });
    },
  };

  // "My location": the browser's position (it asks for the permission the first time); the map goes there if it is
  // still at home when the position comes, and my position shows as a dot for a minute (a single fix, not followed)
  const canLocate = typeof navigator !== "undefined" && "geolocation" in navigator;
  const [myLocation, setMyLocation] = useState<LonLat | null>(null);
  // When the pending request started: taps meanwhile wait for it, unless it is stale (a browser may never answer when
  // its permission prompt is dismissed)
  const locating = useRef<number | null>(null);
  const locate = () => {
    const now = Date.now();
    if (locating.current !== null && now - locating.current < LOCATION_TIMEOUT_MS + LOCATION_GRACE_MS) return;
    locating.current = now;
    navigator.geolocation.getCurrentPosition(
      (p) => {
        locating.current = null;
        const at: LonLat = [p.coords.longitude, p.coords.latitude];
        setMyLocation(at);
        const l = latest.current;
        const b = board.current;
        if (b && !l.picking && !l.history && !l.detail && !l.proposal) {
          b.flyTo(at, Math.max(b.map.getZoom(), MY_LOCATION_ZOOM));
        }
      },
      (e) => {
        locating.current = null;
        toast(e.code === e.PERMISSION_DENIED ? "Location access is off." : "Your location is not known yet.");
      },
      { maximumAge: LOCATION_MAX_AGE_MS, timeout: LOCATION_TIMEOUT_MS },
    );
  };
  useEffect(() => {
    if (!myLocation) return;
    const timer = setTimeout(() => setMyLocation(null), MY_LOCATION_DOT_MS);
    return () => clearTimeout(timer);
  }, [myLocation]);
  // The dot at home only: not in history, a run's detail or while picking
  const meShown = myLocation && !history && !detail && !picking && !placing ? myLocation : null;
  useEffect(() => {
    void board.current?.showMe(meShown, playerColor(owners.resolve(me.id).colorIndex).base);
  }, [meShown, owners]);

  const nowMs = useNow();
  const votes = needsMyVote(landmarks, me.id).length;
  const refusal = picking && center ? pickRefusal(center, landmarks, me.id) : null;
  const stripRows = history ? (frame?.standings ?? []) : (standings?.rows ?? []);
  const season = seasonOf(nowMs);
  const last = previousSeason(season);
  const lastProvisional = nowMs < seasonEndMs(last) + FINAL_AFTER_MS;
  const incoming = world.joinRequests.filter(
    (r) => r.status === "open" && r.toPlayerId === me.id && nowMs < r.expiresAtMs,
  );
  // My runs, for the first card: whether any ever claimed land
  const { data: mine } = useView<MyViewDto>(render ? paths.me() : null, world.version);
  const myAreaM2 = render?.myAreaM2 ?? 0;
  const welcome = !!render && showsWelcome(mine?.runs, myAreaM2);
  // Land taken: on the map with nothing over it, until it is put away
  const taken = useLandTaken(me.id, view?.lastSeq ?? null, world.version, world.lastOkMs, owners, home);
  const showLost = (t: LandTaken) => {
    taken.dismiss();
    const b = board.current;
    if (!b || !t.bounds) return;
    void b.fit(t.bounds, INSETS);
    void b.flashReached(t.polygons, playerColor(owners.resolve(me.id).colorIndex).base, LAND_OUTLINE_MS);
  };

  return (
    <div
      class={`map-screen${mapPanel ? " map-panel-open" : ""}`}
      style={{ visibility: visible ? "visible" : "hidden" }}
    >
      <div ref={container} class="map" aria-label="Map of everyone's land" />
      {picking ? (
        <>
          <div class={`pin${refusal ? " pin-refused" : ""}`} aria-label="Pin of the new landmark">
            <svg width="40" height="52" viewBox="0 0 40 52" aria-hidden="true">
              <path d="M20 50 C20 50 4 30 4 18 A16 16 0 1 1 36 18 C36 30 20 50 20 50Z" />
              <circle cx="20" cy="18" r="6" fill="#fff" />
            </svg>
          </div>
          <div class="top-area">
            <p class="pill pick-hint">{refusal ?? "Move the map to place the pin"}</p>
            <FeedbackButton />
          </div>
          <div class="bottom-actions">
            <button class="secondary-button" onClick={() => setPicking(null)}>
              Cancel
            </button>
            <button class="primary-button" disabled={!!refusal || !center} onClick={() => setPlacing(center)}>
              Place here
            </button>
          </div>
        </>
      ) : (
        <>
          {detail || proposal ? <FeedbackButton extraClass="map-feedback" /> : null}
          {proposal && shownProposal ? (
            <div class="card-area" ref={proposalArea}>
              <ProposalCard l={shownProposal} nav={proposal} world={world} />
            </div>
          ) : null}
          {detail ? (
            <RunDetail
              key={detail.runId}
              ctx={detailCtx}
              runId={detail.runId}
              onBack={detail.onBack}
              onHome={detail.onHome}
            />
          ) : null}
          <div class="map-layer" style={{ display: detail || proposal ? "none" : "contents" }}>
            <div class="top-area">
              {/* Beside the open standings the strip would say their top rows again */}
              {standingsOpen && !history ? null : (
                <StandingsStrip
                  // Anew on going into history and back, so its numbers there and on return just show
                  key={history ? "history" : "live"}
                  rows={stripRows}
                  meId={me.id}
                  owners={owners}
                  onOpen={
                    history
                      ? undefined
                      : (row) => (stripOpensPlayer(row) ? onOpenPlayer(row.playerId) : onOpenLeaderboard())
                  }
                />
              )}
              <div class="pill-row">
                <button
                  class="pill season-pill"
                  onClick={onHowItWorks}
                  aria-label={`${formatMonth(season)} season, ${seasonDaysSpoken(season, nowMs)}. How it works`}
                >
                  {seasonPill(season, nowMs)}{" "}
                  <span class="pill-help" aria-hidden="true">
                    ?
                  </span>
                </button>
                {lastProvisional && !history ? (
                  <button class="pill season-pill" onClick={() => onOpenSeason(seasonKey(last))}>
                    <Icon name="clock" size={15} />
                    {provisionalPill(last, nowMs)}
                  </button>
                ) : null}
                {/* Beside a screen's panel that screen has its own */}
                {panel ? null : <FeedbackButton />}
                <SyncButton failed={world.failed} syncing={world.syncing} onSync={world.refresh} />
              </div>
              {/* The new month's card, under the strip as on the phone; join requests come first */}
              {!card && !history && !incoming.length && monthStart ? (
                <MonthStartCard
                  start={monthStart}
                  holdsLand={myAreaM2 > 0}
                  onDone={onMonthStartDone}
                  onOpenStandings={onOpenSeason}
                  onShowAging={onShowAging}
                  onHowItWorks={onHowItWorks}
                />
              ) : !card && !history && !incoming.length && (whatsNew.length || whatsNewOpen) ? (
                whatsNewOpen ? null : (
                  <WhatsNewCard entries={whatsNew} onShow={onOpenWhatsNew} onDone={onWhatsNewDone} />
                )
              ) : !card && !history && !incoming.length && welcome ? (
                <WelcomeCard onHowItWorks={onHowItWorks} />
              ) : null}
            </div>
            {history ? (
              <div class="history-area" ref={historyArea}>
                {card?.kind === "land" && !asPanel ? (
                  <LandStoryCard
                    key={`${card.at.join()}:${card.seq}`}
                    ctx={{ ...ctx, cardRef: { current: null } }}
                    at={card.at}
                    seq={card.seq}
                    onClose={() => setCard(null)}
                    onOpenRun={onOpenRun}
                  />
                ) : card?.kind === "landmark" && shownView ? (
                  <LandmarkCard
                    id={card.id}
                    view={shownView}
                    world={world}
                    toast={toast}
                    past
                    onClose={() => setCard(null)}
                  />
                ) : null}
                <HistoryPanel
                  ctx={ctx}
                  onFrame={setFrame}
                  onClose={() => setHistory(false)}
                  onOpenRuns={() => {
                    // Beside the map the button toggles the panel; a land story there gives way to the list
                    if (runsPanel) return setRunsOpen(false);
                    if (asPanel && storyCard) setCard(null);
                    setRunsOpen(true);
                  }}
                  pick={runPick}
                />
              </div>
            ) : null}
            {history && runsOpen && (!asPanel || runsPanel) && !detail ? (
              <RecentRuns
                ctx={ctx}
                wide={asPanel}
                onPick={(seq) => setRunPick((p) => ({ seq, n: (p?.n ?? 0) + 1 }))}
                onClose={() => setRunsOpen(false)}
              />
            ) : null}
            {card?.kind === "land" && (!history || asPanel) ? (
              <LandStoryCard
                key={`${card.at.join()}:${card.seq}`}
                ctx={ctx}
                at={card.at}
                seq={card.seq}
                onClose={() => setCard(null)}
                onOpenRun={onOpenRun}
              />
            ) : card?.kind === "player" ? (
              <PlayerViewCard
                key={card.id}
                ctx={ctx}
                id={card.id}
                selected={card.selected}
                onSelect={(selected) => setCard({ ...card, selected })}
                onClose={() => setCard(null)}
              />
            ) : card?.kind === "landmark" && !history && view ? (
              <div class="card-area" ref={cardArea}>
                <LandmarkCard
                  id={card.id}
                  view={view}
                  world={world}
                  toast={toast}
                  onClose={() => setCard(null)}
                  onPropose={() => startPicking(null)}
                />
              </div>
            ) : null}
            {!card && !history ? (
              <>
                {/* Land taken first: what a notification told is there when its tap opens the map */}
                <div class="notices">
                  {taken.message ? (
                    <LandTakenCard taken={taken.message} onShow={showLost} onDismiss={taken.dismiss} />
                  ) : null}
                  {incoming.length ? (
                    <JoinNotices requests={incoming} world={world} toast={toast} />
                  ) : monthStart || whatsNew.length || whatsNewOpen ? null : mayAskPush &&
                    shouldAsk(push.state, pushAsked, myAreaM2 > 0) ? (
                    <PushAsk
                      push={push}
                      onAnswered={(text) => {
                        savePushAsked();
                        setPushAsked(true);
                        if (text) toast(text);
                      }}
                    />
                  ) : null}
                </div>
                <BottomBar
                  onMyLocation={canLocate ? locate : null}
                  votes={votes}
                  historyEnabled={!!view && view.lastSeq > 0}
                  standingsOpen={standingsOpen}
                  onOpenLeaderboard={standingsOpen ? onCloseLeaderboard : onOpenLeaderboard}
                  onOpenImport={onOpenImport}
                  onOpenLandmarks={onOpenLandmarks}
                  onOpenHistory={() => {
                    setCard(null);
                    setHistory(true);
                  }}
                />
              </>
            ) : null}
          </div>
        </>
      )}
      {placing ? (
        <ProposeSheet
          at={placing}
          onCancel={() => setPlacing(null)}
          onProposed={(name) => {
            setPlacing(null);
            setPicking(null);
            toast(`Proposed ${name}`);
            void world.refresh();
          }}
        />
      ) : null}
    </div>
  );
}

/**
 * Join requests addressed to me, on the map's notices above its buttons (newest first): one at a time, "+N" unfolds
 * the rest. Accept or Decline asks the server at once.
 */
function JoinNotices({
  requests,
  world,
  toast,
}: {
  requests: JoinRequestDto[];
  world: World;
  toast: (text: string) => void;
}) {
  const [all, setAll] = useState(false);
  const [busy, setBusy] = useState(false);
  // When my run was: from my runs, if the server lists it
  const { data: mine } = useView<MyViewDto>(paths.me(), world.version);
  const sorted = [...requests].sort((a, b) => b.createdAtMs - a.createdAtMs);
  const shown = all ? sorted : sorted.slice(0, 1);
  const answer = async (r: JoinRequestDto, accept: boolean) => {
    setBusy(true);
    try {
      if (accept) await api.acceptJoin(r.id);
      else await api.declineJoin(r.id);
      toast(accept ? "Accepted: the runs are shared now" : "Declined");
    } catch (e) {
      const code = (e as { code?: string }).code;
      toast(
        code === "request_closed" || code === "not_candidate"
          ? "This request is no longer open"
          : "That did not work. Try again later.",
      );
    } finally {
      setBusy(false);
      world.changed();
    }
  };
  return (
    <>
      {shown.map((r) => (
        <div key={r.id} class="card notice-card">
          <JoinRequestCard
            request={r}
            owners={world.owners}
            myRunAtMs={mine?.runs.find((x) => x.seq === r.toClaimSeq)?.startedAtMs}
            busy={busy}
            onAnswer={(yes) => void answer(r, yes)}
          />
        </div>
      ))}
      {sorted.length > 1 ? (
        <button
          class="pill more-pill"
          onClick={() => setAll(!all)}
          aria-label={all ? "Fewer" : `Show ${sorted.length - 1} more ${sorted.length === 2 ? "notice" : "notices"}`}
        >
          {all ? "Fewer" : `+${sorted.length - 1}`}
        </button>
      ) : null}
    </>
  );
}

/** "Bob took 1.20 ha from you" on the map's notices, until Show (the map goes to the land lost) or its X. */
function LandTakenCard({
  taken,
  onShow,
  onDismiss,
}: {
  taken: LandTaken;
  onShow: (t: LandTaken) => void;
  onDismiss: () => void;
}) {
  return (
    <div class="card notice-card taken-card" role="status">
      <strong class="grow">{landTakenText(taken)}</strong>
      {taken.bounds ? (
        <button class="link" onClick={() => onShow(taken)}>
          Show
        </button>
      ) : null}
      <button class="icon-button" onClick={onDismiss} aria-label="Close">
        <Icon name="close" size={22} />
      </button>
    </div>
  );
}

/**
 * The one-time question about notifications (as the Android app asks once), when land of mine first shows: Turn on
 * asks the browser, Not now hides it. Either answer is kept, so it does not come back; the settings turn them on later.
 */
function PushAsk({ push, onAnswered }: { push: Push; onAnswered: (toast: string | null) => void }) {
  const turnOn = async () => {
    const state = await push.turnOn();
    // It did not work: the card stays with the error, to try again or say Not now
    if (state === null) return;
    onAnswered(
      state === "on"
        ? "Notifications are on"
        : state === "blocked"
          ? "Notifications are blocked. Settings tells how to allow them."
          : null,
    );
  };
  return (
    <>
      <div class="card notice-card" role="group" aria-label="Notifications">
        <div class="fact-row">
          <span class="grow">
            <strong>Notify me when my land is taken?</strong>
          </span>
        </div>
        {push.error ? (
          <p class="field-error" role="alert">
            {push.error}
          </p>
        ) : null}
        <div class="card-actions">
          <button class="text-button" disabled={push.busy} onClick={() => onAnswered(null)}>
            Not now
          </button>
          <button class="text-button" disabled={push.busy} onClick={() => void turnOn()}>
            {push.busy ? "Turning on…" : "Turn on"}
          </button>
        </div>
      </div>
    </>
  );
}

/** The first card for a player who never claimed land: what to do, and "How it works". */
function WelcomeCard({ onHowItWorks }: { onHowItWorks: () => void }) {
  return (
    <div class="card notice-card month-card" role="group" aria-label={WELCOME_TITLE}>
      <strong class="month-card-title">{WELCOME_TITLE}</strong>
      <p class="month-card-lead">{WELCOME_TEXT}</p>
      <div class="card-actions">
        <button class="text-button" onClick={onHowItWorks}>
          How it works
        </button>
      </div>
    </div>
  );
}

/** The first three; when I am not among them, the third is my row with my real rank (app's `stripOf`). */
export function stripOf(rows: StandingDto[], meId: string): StandingDto[] {
  const top = rows.slice(0, 3);
  if (top.some((r) => r.playerId === meId)) return top;
  const mine = rows.find((r) => r.playerId === meId);
  return mine ? [...rows.slice(0, 2), mine] : top;
}

/** A strip card's points, compact; mine count to a new value on the map (Look > Motion), not in history. */
function StripPoints({ row, counts }: { row: StandingDto; counts: boolean }) {
  const shown = countedRow(row, useCounted(rowTenths(row), counts));
  return (
    <span class="strip-points">{shown.points < 10 ? formatRowPoints(shown) : formatPointsCompact(shown.points)}</span>
  );
}

function StandingsStrip({
  rows,
  meId,
  owners,
  onOpen,
}: {
  rows: StandingDto[];
  meId: string;
  owners: World["owners"];
  /** A tap on a card, with its row; none in history. */
  onOpen?: (row: StandingDto) => void;
}) {
  const strip = stripOf(rows, meId);
  return (
    <div class="strip">
      {[0, 1, 2].map((i) => {
        const row = strip[i];
        if (!row) return <div key={i} class="strip-slot" />;
        const owner = owners.resolve(row.playerId);
        const named = owner.name === "?" ? { ...owner, name: row.name } : owner;
        return (
          <button
            key={row.playerId}
            class={`strip-card${owner.isMe ? " strip-me" : ""}`}
            style={owner.isMe ? { borderColor: owner.color.base } : undefined}
            onClick={onOpen ? () => onOpen(row) : undefined}
            aria-label={`${named.name}, ${rankText(row) === "–" ? "no rank" : `rank ${row.rank}`}, ${formatRowPoints(row)} points${onOpen ? (stripOpensPlayer(row) ? ". Show land" : ". Open standings") : ""}`}
          >
            <RankCircle rank={rankText(row)} owner={named} slides={!!onOpen} />
            <span class="strip-text">
              <span class="strip-name">{named.name}</span>
              <StripPoints row={row} counts={owner.isMe && !!onOpen} />
            </span>
          </button>
        );
      })}
    </div>
  );
}

/**
 * Landmarks (its badge counting the proposals that need my vote), the round Import, and History (greyed out while there
 * is no claim to look back on) above Standings, and "My location" ([onMyLocation], where the browser can locate) just
 * above Import; each keeps its side as in the app. While the standings are open as a
 * panel ([standingsOpen]) Standings shows selected and a click closes them.
 */
function BottomBar({
  onMyLocation,
  votes,
  historyEnabled,
  standingsOpen,
  onOpenLeaderboard,
  onOpenImport,
  onOpenLandmarks,
  onOpenHistory,
}: {
  onMyLocation: (() => void) | null;
  votes: number;
  historyEnabled: boolean;
  standingsOpen: boolean;
  onOpenLeaderboard: () => void;
  onOpenImport: () => void;
  onOpenLandmarks: () => void;
  onOpenHistory: () => void;
}) {
  const landmarksLabel =
    votes > 0 ? `Landmarks, ${votes} ${votes === 1 ? "proposal needs" : "proposals need"} your vote` : "Landmarks";
  return (
    <div class="bottom-bar">
      <div class="bottom-pills">
        {onMyLocation ? (
          <button class="my-location-button" onClick={onMyLocation} aria-label="My location" title="My location">
            <Icon name="recenter" size={22} />
          </button>
        ) : null}
        <button class="pill-button" disabled={!historyEnabled} onClick={onOpenHistory}>
          <Icon name="history" size={18} />
          History
        </button>
      </div>
      <div class="bottom-row">
        <button class="bar-button" onClick={onOpenLandmarks} aria-label={landmarksLabel}>
          <Icon name="tower" size={22} />
          <span>Landmarks</span>
          {votes > 0 ? <span class="count-badge">{votes > 9 ? "9+" : votes}</span> : null}
        </button>
        <button class="round-button" onClick={onOpenImport}>
          <Icon name="import" size={30} />
          <span>Import</span>
        </button>
        <button
          class={`bar-button${standingsOpen ? " bar-button-on" : ""}`}
          aria-pressed={standingsOpen}
          onClick={onOpenLeaderboard}
        >
          <Icon name="standings" size={22} />
          <span>Standings</span>
        </button>
      </div>
    </div>
  );
}

/**
 * A pending proposal's card on the map: hollow marker, name, who proposed it, its approvals and time left; for one of
 * others also the vote. A vote the server took returns to the list; a refusal or no answer says why here.
 */
function ProposalCard({ l, nav, world }: { l: LandmarkDto; nav: ProposalNav; world: World }) {
  const me = world.owners.me!;
  const { sending, errors, vote } = nav.votes;
  const mine = l.proposedBy === me.id;
  const mineVote = myVote(l, me.id);
  const busy = sending === l.id;
  const send = async (yes: boolean) => {
    if (await vote(l, yes)) nav.onBack();
  };
  return (
    <div class="card map-card">
      <div class="card-head">
        <span class="owner-line">
          <LandmarkBadge icon={l.icon} pending size={40} />
          <strong class="landmark-name">{l.name}</strong>
        </span>
        <button class="icon-button" onClick={nav.onBack} aria-label="Close">
          <Icon name="close" size={22} />
        </button>
      </div>
      <p class="secondary small">Proposed by {world.owners.resolve(l.proposedBy).name}</p>
      <Progress l={l} now={Date.now()} vote={mineVote ? mineVote.yes : null} />
      {busy ? <p class="secondary small">Sending your vote…</p> : null}
      {errors[l.id] ? (
        <p class="field-error" role="alert">
          {errors[l.id]}
        </p>
      ) : null}
      {mine ? null : (
        <div class="card-actions">
          {mineVote ? (
            <button class="text-button" disabled={busy} onClick={() => void send(!mineVote.yes)}>
              {mineVote.yes ? "Reject instead" : "Approve instead"}
            </button>
          ) : (
            <>
              <button class="secondary-button" disabled={busy} onClick={() => void send(false)}>
                Reject
              </button>
              <button class="primary-button" disabled={busy} onClick={() => void send(true)}>
                Approve
              </button>
            </>
          )}
        </div>
      )}
    </div>
  );
}

/**
 * A landmark's card: icon, name, who holds it since when, the bonus as a green chip, and the holding's photo. [view]
 * is the world shown: now, or a moment of history ([past]: the photo of then, nothing to change or propose).
 */
function LandmarkCard({
  id,
  view,
  world,
  toast,
  past = false,
  onClose,
  onPropose,
}: {
  id: string;
  view: MapViewDto;
  world: World;
  toast: (text: string) => void;
  past?: boolean;
  onClose: () => void;
  onPropose?: () => void;
}) {
  const l = view.landmarks.find((x) => x.id === id);
  if (!l) return null;
  const holder = view.holders.find((h) => h.landmarkId === id);
  const group = holder ? world.owners.group(holder.owners) : null;
  return (
    <div class="card map-card">
      <div class="card-head">
        <span class="owner-line">
          <LandmarkBadge icon={l.icon} holders={group?.members ?? []} size={40} />
          <strong class="landmark-name">{l.name}</strong>
        </span>
        <button class="icon-button" onClick={onClose} aria-label="Close">
          <Icon name="close" size={22} />
        </button>
      </div>
      <div class="chip-row">
        <span class={group && holder ? "holder-line" : "secondary"}>
          {group && holder
            ? `${joinNames(group.members.map((m) => m.name))} · since ${formatShortDay(holder.sinceMs)}`
            : "Nobody yet"}
        </span>
        <span class="effect-chip effect-bonus">+{LANDMARK_HA} ha</span>
      </div>
      <LandmarkPhoto key={l.id} landmark={l} holder={holder} world={world} toast={toast} past={past} />
      {onPropose ? (
        <div class="card-actions">
          <button class="text-button" onClick={onPropose}>
            Propose a landmark
          </button>
        </div>
      ) : null}
    </div>
  );
}

/**
 * The sync button, always in the pills; a click polls now. On its own a round sync icon that spins while a poll
 * runs; red with a warning and "Sync failed" while polls fail. A poll started by a click that works shows a green
 * check for a moment (the automatic ones do not, to stay calm).
 */
function SyncButton({ failed, syncing, onSync }: { failed: boolean; syncing: boolean; onSync: () => Promise<void> }) {
  const [done, setDone] = useState(false);
  const [asked, setAsked] = useState(false);
  useEffect(() => {
    if (!done) return;
    const t = setTimeout(() => setDone(false), 2000);
    return () => clearTimeout(t);
  }, [done]);
  const sync = () => {
    setDone(false);
    setAsked(true);
    void onSync().finally(() => {
      setAsked(false);
      setDone(true);
    });
  };
  if (failed) {
    return (
      <button class="pill sync-chip sync-failed" onClick={sync} aria-label="Sync now">
        <Icon name="warning" size={16} />
        Sync failed
      </button>
    );
  }
  const spinning = syncing || asked;
  const checked = done && !spinning;
  return (
    <button
      class={`pill sync-chip sync-icon${checked ? " sync-done" : ""}`}
      onClick={sync}
      aria-label={spinning ? "Syncing" : checked ? "Synced" : "Sync now"}
    >
      <span class={spinning ? "sync-spin" : undefined}>
        <Icon name={checked ? "check" : "sync"} size={16} />
      </span>
    </button>
  );
}
