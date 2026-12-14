import { useEffect, useMemo, useRef, useState } from "preact/hooks";
import { Icon, LandmarkBadge, RankCircle } from "../components";
import { useEscape } from "../keys";
import { formatHa, formatPointsCompact, formatRowPoints, formatRunTime, joinNames } from "../format";
import { myPending, needsMyVote, pickRefusal, tooManyText, LANDMARK_HA, MAX_PENDING } from "../landmarks";
import { BoardMap, PICK_ZOOM, type Tap } from "../map/board";
import {
  approvedLandmarks,
  circles,
  landBounds,
  pendingFeatures,
  pendingLandmarks,
  renderView,
  type ImageMakers,
} from "../map/features";
import type { Owner } from "../owners";
import { playerColor } from "../palette";
import type { LonLat, StandingDto } from "../types";
import type { World } from "../world";
import { ProposeSheet } from "./ProposeSheet";

/** Room the strip (top) and the buttons (bottom) leave for framed land. */
const INSETS = { top: 150, bottom: 200 };

/** What the map is asked to do when it comes back from another screen. */
export type MapIntent = { kind: "landmark"; id: string } | { kind: "pick" } | null;

type Card = { kind: "land"; key: string } | { kind: "landmark"; id: string } | null;

export function MapScreen({
  world,
  visible,
  panel,
  intent,
  onIntentDone,
  onOpenLeaderboard,
  onOpenImport,
  onOpenLandmarks,
  toast,
}: {
  world: World;
  visible: boolean;
  /** Width of a panel over the map's left side (a wide window), 0 without. */
  panel: number;
  intent: MapIntent;
  onIntentDone: () => void;
  onOpenLeaderboard: () => void;
  onOpenImport: () => void;
  onOpenLandmarks: () => void;
  toast: (text: string) => void;
}) {
  const container = useRef<HTMLDivElement>(null);
  const board = useRef<BoardMap | null>(null);
  const [card, setCard] = useState<Card>(null);
  const [picking, setPicking] = useState<LonLat | null>(null);
  const [placing, setPlacing] = useState<LonLat | null>(null);
  const [center, setCenter] = useState<LonLat | null>(null);
  const { view, owners, standings } = world;
  const me = owners.me!;
  const landmarks = view?.landmarks ?? [];

  // Handlers read the latest state through refs: the map is made once
  const latest = useRef({ picking, card, startPicking: (_at: LonLat | null) => {} });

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
  latest.current = { picking, card, startPicking };

  useEffect(() => {
    if (!container.current) return;
    const b = new BoardMap(container.current, {
      onTap: (tap: Tap) => {
        if (latest.current.picking) return;
        if (tap.kind === "landmark") setCard({ kind: "landmark", id: tap.id });
        else if (tap.kind === "land") setCard({ kind: "land", key: tap.key });
        else setCard(null);
      },
      onLongPress: (at) => {
        if (latest.current.picking || latest.current.card) return;
        latest.current.startPicking(at);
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
  useEffect(() => board.current?.setPanel(panel), [panel]);

  useEscape(card && !picking ? () => setCard(null) : null);
  useEscape(picking && !placing ? () => setPicking(null) : null);

  const render = useMemo(() => (view ? renderView(view, owners) : null), [view, owners]);

  useEffect(() => {
    const b = board.current;
    if (!b || !render || !view) return;
    void b.show(render, playerColor(owners.resolve(me.id).colorIndex).base);
    // The first time: my land, else all land; afterwards the camera stays where the player left it
    if (!b.hasCamera) void b.frame(landBounds(view, me.id) ?? landBounds(view), INSETS);
  }, [render]);

  // Picking: the pending proposals as hollow markers, 300 m circles around them and the approved landmarks
  useEffect(() => {
    const b = board.current;
    if (!b) return;
    if (!picking) {
      void b.setPicking(null);
      return;
    }
    const images: ImageMakers = new Map();
    const pending = pendingLandmarks(landmarks);
    const around = [...approvedLandmarks(landmarks), ...pending].map((l) => [l.lon, l.lat] as LonLat);
    void b.setPicking({ pending: pendingFeatures(pending, images), images, circles: circles(around, 300) });
  }, [picking, view]);

  // Back from the Landmarks screen with something to show
  useEffect(() => {
    if (!intent || !visible) return;
    if (intent.kind === "pick") {
      startPicking(null);
    } else {
      const l = landmarks.find((x) => x.id === intent.id);
      if (l) {
        board.current?.flyTo([l.lon, l.lat], Math.max(board.current.map.getZoom(), PICK_ZOOM));
        setCard({ kind: "landmark", id: l.id });
      }
    }
    onIntentDone();
  }, [intent, visible]);

  const votes = needsMyVote(landmarks, me.id).length;
  const refusal = picking && center ? pickRefusal(center, landmarks, me.id) : null;

  return (
    <div class="map-screen" style={{ visibility: visible ? "visible" : "hidden" }}>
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
            <p class="pill pick-hint">{refusal ?? "Move the map to put the pin on the spot."}</p>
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
          <div class="top-area">
            <StandingsStrip rows={standings?.rows ?? []} meId={me.id} owners={owners} onOpen={onOpenLeaderboard} />
            {world.failed ? (
              <button class="pill sync-chip" onClick={() => void world.refresh()} aria-label="Sync now">
                Sync failed · retrying
              </button>
            ) : null}
          </div>
          {card ? (
            <div class="card-area">
              {card.kind === "land" ? (
                <LandCard groupKey={card.key} world={world} onClose={() => setCard(null)} />
              ) : (
                <LandmarkCard
                  id={card.id}
                  world={world}
                  onClose={() => setCard(null)}
                  onPropose={() => startPicking(null)}
                />
              )}
            </div>
          ) : (
            <BottomBar
              myAreaM2={render?.myAreaM2 ?? 0}
              votes={votes}
              onOpenLeaderboard={onOpenLeaderboard}
              onOpenImport={onOpenImport}
              onOpenLandmarks={onOpenLandmarks}
            />
          )}
        </>
      )}
      {placing ? (
        <ProposeSheet
          at={placing}
          onCancel={() => setPlacing(null)}
          onProposed={(name) => {
            setPlacing(null);
            setPicking(null);
            toast(`Proposed ${name}. Waiting for 2 approvals.`);
            void world.refresh();
          }}
        />
      ) : null}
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

function StandingsStrip({
  rows,
  meId,
  owners,
  onOpen,
}: {
  rows: StandingDto[];
  meId: string;
  owners: World["owners"];
  onOpen: () => void;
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
            onClick={onOpen}
            aria-label={`${named.name}, rank ${row.rank}, ${row.points} points. Open standings`}
          >
            <RankCircle rank={row.rank} owner={named} />
            <span class="strip-text">
              <span class="strip-name">{named.name}</span>
              <span class="strip-points">
                {row.points < 10 ? formatRowPoints(row) : formatPointsCompact(row.points)}
              </span>
            </span>
          </button>
        );
      })}
    </div>
  );
}

function BottomBar({
  myAreaM2,
  votes,
  onOpenLeaderboard,
  onOpenImport,
  onOpenLandmarks,
}: {
  myAreaM2: number;
  votes: number;
  onOpenLeaderboard: () => void;
  onOpenImport: () => void;
  onOpenLandmarks: () => void;
}) {
  const landmarksLabel =
    votes > 0 ? `Landmarks, ${votes} ${votes === 1 ? "proposal needs" : "proposals need"} your vote` : "Landmarks";
  return (
    <div class="bottom-bar">
      <div class="bottom-pills">
        <button class="pill-button" onClick={onOpenLandmarks} aria-label={landmarksLabel}>
          <Icon name="tower" size={18} />
          Landmarks
          {votes > 0 ? <span class="count-badge">{votes > 9 ? "9+" : votes}</span> : null}
        </button>
      </div>
      <div class="bottom-row">
        <div class="land-card">
          <strong>{formatHa(myAreaM2)} ha</strong>
          <span>your land</span>
        </div>
        <button class="round-button" onClick={onOpenImport}>
          <Icon name="import" size={30} />
          <span>Import</span>
        </button>
        <button class="land-card standings-button" onClick={onOpenLeaderboard}>
          <Icon name="standings" size={22} />
          <span>Standings</span>
        </button>
      </div>
    </div>
  );
}

function ownerLine(members: Owner[]) {
  return (
    <span class="owner-line">
      {members.map((m) => (
        <span key={m.id} class="dot" style={{ background: m.color.base }} />
      ))}
      <strong>{joinNames(members.map((m) => m.name))}</strong>
    </span>
  );
}

/** Tapped land: who holds it (shared land names everyone). */
function LandCard({ groupKey, world, onClose }: { groupKey: string; world: World; onClose: () => void }) {
  const land = world.view?.lands.find((l) => world.owners.group(l.owners).key === groupKey);
  if (!land) return null;
  const group = world.owners.group(land.owners);
  const shared = group.members.length > 1;
  return (
    <div class="card map-card">
      <div class="card-head">
        {ownerLine(group.members)}
        <button class="icon-button" onClick={onClose} aria-label="Close">
          <Icon name="close" size={22} />
        </button>
      </div>
      <p class="secondary">
        {shared ? "Shared land" : group.members[0]!.isMe ? "Your land" : "Their land"} · {formatHa(land.areaM2)} ha
      </p>
    </div>
  );
}

/** A landmark's card: icon, name, who proposed it, who holds it since when, the bonus. */
function LandmarkCard({
  id,
  world,
  onClose,
  onPropose,
}: {
  id: string;
  world: World;
  onClose: () => void;
  onPropose: () => void;
}) {
  const l = world.view?.landmarks.find((x) => x.id === id);
  if (!l) return null;
  const holder = world.view?.holders.find((h) => h.landmarkId === id);
  const group = holder ? world.owners.group(holder.owners) : null;
  const proposer = world.owners.resolve(l.proposedBy);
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
      <p class="secondary">Proposed by {proposer.name}</p>
      <p>
        {group && holder
          ? `Held by ${joinNames(group.members.map((m) => m.name))} since ${formatRunTime(holder.sinceMs)}`
          : "Nobody holds it yet"}
      </p>
      <p class="secondary">+{LANDMARK_HA} ha while held</p>
      <div class="card-actions">
        <button class="text-button" onClick={onPropose}>
          Propose a landmark
        </button>
      </div>
    </div>
  );
}
