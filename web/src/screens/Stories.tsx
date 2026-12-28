// The land story (tapped land) and the player view (a badge or a leaderboard row), as the app's LandStoryCard and
// PlayerViewCard, over the map: at the bottom on a phone, as a panel on a wide window.
import { useEffect, useId, useMemo, useRef } from "preact/hooks";
import { paths } from "../api";
import { entryFacts, holdsOf, landOf, playerFigures, runOf, type Hold } from "../cards";
import { EffectChips, Face, FigureText, Icon, MapPanel, OverlappingBadges, RunIcon } from "../components";
import {
  agingEffect,
  formatHa,
  formatHoldRange,
  formatRunTime,
  formatShortDay,
  groupEffect,
  joinNames,
  stealEffect,
} from "../format";
import { FollowBell } from "../follow";
import { boundsOf, boxBounds, NO_OVERLAY, outerPoints, trackLines, type Overlay } from "../map/features";
import { shapePath } from "../map/shape";
import { groupKey, type Owner } from "../owners";
import { agedPastel, lighten } from "../palette";
import type { LandStoryDto, LonLat, PlayerEntryDto, PlayerViewDto } from "../types";
import { useView } from "../view";
import { ownerOf, useOverlay, useTrack, type MapContext } from "./mapContext";

/** "You", "Lena", "You and Lena": "You" also in the middle of a sentence, as everywhere. */
const namesOf = (owners: Owner[]) => joinNames(owners.map((o) => o.name));

/**
 * The story of the land tapped at [at] ([seq]: up to that claim, in history): the land cut out as its face, who
 * holds it and since when, who held it before, the run that took it; the part of that run's land they still hold outlined, the land of others dimmed. Nobody
 * holding it closes the card.
 */
export function LandStoryCard({
  ctx,
  at,
  seq,
  atMs,
  onClose,
  onOpenRun,
}: {
  ctx: MapContext;
  at: LonLat;
  seq?: number;
  /** In history: the moment shown. */
  atMs?: number;
  onClose: () => void;
  onOpenRun: (runId: string) => void;
}) {
  const { world } = ctx;
  const { data, error } = useView<LandStoryDto>(paths.landStory(at[0], at[1], seq), seq == null ? world.version : null);
  useEffect(() => {
    if (data === null) onClose();
  }, [data]);
  const group = data ? world.owners.group(data.owners) : null;
  const overlay = useMemo<Overlay>(() => {
    if (!data || !group || !data.outline.length) return NO_OVERLAY;
    return { ...NO_OVERLAY, bright: [group.key], selected: { polygons: data.outline, color: group.members[0]!.color } };
  }, [data, group?.key]);
  useOverlay(ctx, overlay);
  // Once the card has its height, the land tapped stays in sight above it
  useEffect(() => {
    if (data) ctx.reveal(at);
  }, [!!data]);

  const now = atMs ?? Date.now();
  const members = group?.members ?? [];
  const path = data ? shapeOf(data, SHAPE) : null;
  const head = data ? (
    <>
      <strong class="card-title">{landOf(members)}</strong>
      <span class="secondary card-sub">
        since {formatRunTime(data.sinceMs)}
        {data.closedByHand ? ", loop closed by hand" : ""}
      </span>
    </>
  ) : (
    <strong class="card-title">Land</strong>
  );
  const holds = data ? holdsOf(data, world.owners, now) : [];
  return (
    <MapPanel
      wide={ctx.asPanel}
      label="Land story"
      kind="land"
      art={path ? <LandShape path={path} members={members} agingPercent={data?.agingPercent} /> : null}
      head={head}
      onClose={onClose}
      cardRef={ctx.cardRef}
    >
      {!data ? (
        <p class="secondary">{error ? "The story of this land could not be loaded." : "Loading…"}</p>
      ) : (
        <>
          {holds.length ? (
            <HoldStrip
              holds={holds}
              from={formatShortDay(Math.min(...data.previous.map((h) => h.fromMs)), now)}
              until={atMs == null ? "now" : formatShortDay(atMs, Date.now())}
            />
          ) : null}
          <EffectChips
            effects={[
              agingEffect(data),
              groupEffect(data.groupBonusPercent, data.runners),
              stealEffect(data.stealPoints),
            ]}
          />
          {data.previous.length ? (
            <div class="holders">
              {data.previous.map((h) => {
                const g = world.owners.group(h.owners);
                return (
                  <div key={`${g.key}-${h.fromMs}`} class="fact-row">
                    <OverlappingBadges owners={g.members} />
                    <span class="grow ellipsis">{namesOf(g.members)}</span>
                    <span class="secondary small nowrap">{formatHoldRange(h.fromMs, h.untilMs, Date.now())}</span>
                  </div>
                );
              })}
              {data.moreEarlier ? <p class="secondary small">and {data.moreEarlier} earlier</p> : null}
            </div>
          ) : null}
          <RunButton story={data} claimer={world.owners.resolve(data.claimer)} onOpenRun={onOpenRun} />
        </>
      )}
    </MapPanel>
  );
}

const SHAPE = 84;

/** The land the story outlines as a path of [size] pixels; null when none of that run's land is left. */
function shapeOf(story: LandStoryDto, size: number): string | null {
  const b = boundsOf(outerPoints(story.outline));
  return b ? shapePath(story.outline, [...b[0], ...b[1]], size, true) : null;
}

/** The tapped land itself, cut out of the map: in its owner's pastel as aged as it is, striped when shared. */
function LandShape({ path, members, agingPercent }: { path: string; members: Owner[]; agingPercent?: number }) {
  const id = useId();
  const fills = members.map((m) => agedPastel(m.color, agingPercent));
  const pad = 12;
  const side = SHAPE + 2 * pad;
  return (
    <svg class="land-shape" viewBox={`${-pad} ${-pad} ${side} ${side}`} width={side} height={side} aria-hidden="true">
      <pattern id={id} width={8 * fills.length} height="8" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
        {fills.map((f, i) => (
          <rect key={i} x={8 * i} width="8" height="8" fill={f} />
        ))}
      </pattern>
      <path d={path} fill="#fff" stroke="#fff" stroke-width="14" stroke-linejoin="round" />
      <path
        d={path}
        fill={fills.length > 1 ? `url(#${id})` : fills[0]}
        fill-rule="evenodd"
        stroke={members[0]?.color.base}
        stroke-width="3"
        stroke-linejoin="round"
      />
    </svg>
  );
}

/** Who held the land, as long as they held it, today at the right end; the rows below say it in words. */
function HoldStrip({ holds, from, until }: { holds: Hold[]; from: string; until: string }) {
  return (
    <div class="hold-strip" aria-hidden="true">
      <div>
        {holds.map((h, i) => {
          const color = h.members[0]!.color;
          const solo = h.members.length === 1;
          const last = i === holds.length - 1 && solo;
          const bands = h.members.map((m, k) => `${m.color.pastel} ${9 * k}px ${9 * (k + 1)}px`).join(", ");
          return (
            <span
              key={h.key}
              style={{
                flexGrow: h.ms,
                background: solo ? (last ? color.base : color.pastel) : `repeating-linear-gradient(135deg, ${bands})`,
                color: last ? color.badgeText : undefined,
              }}
            >
              {h.text}
            </span>
          );
        })}
      </div>
      <p class="secondary small">
        <span>{from}</span>
        <span>{until}</span>
      </p>
    </div>
  );
}

/** The run that took the land, opening it: "Your run, 30.3 ha", "Tom's run, 2.10 ha". */
function RunButton({
  story,
  claimer,
  onOpenRun,
}: {
  story: LandStoryDto;
  claimer: Owner;
  onOpenRun: (runId: string) => void;
}) {
  const text = `${runOf(claimer)}${story.claimM2 != null ? `, ${formatHa(story.claimM2)} ha` : ""}`;
  if (!story.runId) return <p class="secondary">{text}</p>;
  return (
    <button class="card-button" onClick={() => onOpenRun(story.runId!)} aria-label={`Open run: ${text}`}>
      <RunIcon size={22} />
      {text}
      <Icon name="chevron_end" size={18} />
    </button>
  );
}

/**
 * The player view: their land bright while the rest dims, the camera framing it, and a card in their colour with
 * their face, rank, points and land, their runs that claimed land and the runs of others that took land from them. A tap on
 * a row ([onSelect]) frames it: a run's land in pastel with its track, a loss outlined with the taking run's track.
 */
export function PlayerViewCard({
  ctx,
  id,
  selected,
  onSelect,
  onClose,
}: {
  ctx: MapContext;
  id: string;
  selected: number | null;
  onSelect: (seq: number | null) => void;
  onClose: () => void;
}) {
  const { world } = ctx;
  const { data, error } = useView<PlayerViewDto>(paths.player(id, selected), world.version);
  // While another row loads, the card shows what it showed (of this player)
  const last = useRef<PlayerViewDto | null>(null);
  if (data) last.current = data;
  const view = data ?? (last.current?.playerId === id ? last.current : null);
  const track = useTrack(view?.track?.runId ?? null, world.version);

  const overlay = useMemo<Overlay>(() => {
    if (!view) return { ...NO_OVERLAY, hideMyRuns: true };
    const color = ownerOf(world.owners, view.playerId, view).color;
    const focus = view.focus?.length ? { polygons: view.focus, color } : null;
    const selection = view.selection?.length ? { polygons: view.selection, color } : null;
    const runner = view.track ? world.owners.resolve(view.track.playerId).color.base : color.base;
    return {
      bright: focus ? [] : view.land.map(groupKey),
      focus,
      selected: selection,
      track: track && view.track ? { ...trackLines(track), color: runner } : null,
      hideMyRuns: true,
    };
  }, [view, track, world.owners]);
  useOverlay(ctx, overlay);

  // The camera frames their land, then the row tapped; not again when the view is asked anew
  const framed = useRef<string | null>(null);
  useEffect(() => {
    if (!view) return;
    const key = `${view.playerId}:${view.selectedSeq ?? ""}`;
    if (framed.current === key) return;
    framed.current = key;
    ctx.fit(boxBounds(view.frame));
  }, [view]);

  const owner = ownerOf(world.owners, id, view ?? undefined);
  // My card says "You" with my own initial, as my badge on the map
  const name = owner.isMe ? (world.owners.me?.name ?? owner.name) : owner.name;
  const { pastel } = owner.color;
  return (
    <MapPanel
      wide={ctx.asPanel}
      label={`${owner.name}: land claimed and lost`}
      kind="person"
      tint={`linear-gradient(105deg, ${pastel}, ${lighten(pastel, 0.45)})`}
      art={<Face owner={owner} name={name} size={78} />}
      head={
        <span class="head-with-action">
          <strong class="card-title ellipsis">{owner.name}</strong>
          {owner.isMe ? null : <FollowBell id={id} name={owner.name} toast={ctx.toast} />}
        </span>
      }
      under={
        <div class="figures">
          {view ? playerFigures(view).map((f) => <FigureText key={f.label} figure={f} />) : null}
        </div>
      }
      onClose={onClose}
      cardRef={ctx.cardRef}
    >
      {!view ? (
        <p class="secondary">{error ? "This player's runs could not be loaded." : "Loading…"}</p>
      ) : view.entries.length === 0 ? (
        <p class="secondary">No land claimed or lost yet</p>
      ) : (
        <ul class="entries">
          {view.entries.map((e) => (
            <li key={e.seq}>
              <EntryRow
                entry={e}
                owners={world.owners}
                color={owner.color.base}
                selected={e.seq === view.selectedSeq}
                onClick={() => onSelect(e.seq === view.selectedSeq ? null : e.seq)}
              />
            </li>
          ))}
        </ul>
      )}
    </MapPanel>
  );
}

function EntryRow({
  entry,
  owners,
  color,
  selected,
  onClick,
}: {
  entry: PlayerEntryDto;
  owners: MapContext["world"]["owners"];
  color: string;
  selected: boolean;
  onClick: () => void;
}) {
  const loss = entry.kind === "loss";
  const facts = entryFacts(entry, owners);
  // A run of theirs is a dot in their colour, a loss a ring in the taker's
  const taker = loss && entry.takers?.length ? owners.resolve(entry.takers[0]!).color.base : null;
  return (
    <button class={`entry-row${selected ? " entry-selected" : ""}`} aria-pressed={selected} onClick={onClick}>
      <span
        class="entry-dot"
        style={loss ? { borderColor: taker ?? "var(--ink-secondary)" } : { borderColor: color, background: color }}
      />
      <span class="grow">
        <strong>{formatRunTime(entry.atMs)}</strong>
        {facts ? <span class="secondary small">{facts}</span> : null}
      </span>
      <strong class={`entry-land${loss ? " secondary" : ""}`}>
        {loss ? "−" : "+"}
        {formatHa(entry.m2)} ha
      </strong>
    </button>
  );
}
