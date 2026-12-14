// The land story (tapped land) and the player view (a badge or a leaderboard row), as the app's LandStoryCard and
// PlayerViewCard, over the map: at the bottom on a phone, as a panel on a wide window.
import { useEffect, useMemo, useRef } from "preact/hooks";
import { paths } from "../api";
import { MapPanel, OverlappingBadges, OwnerBadge } from "../components";
import {
  agingText,
  formatHa,
  formatHoldRange,
  formatPoints,
  formatRunTime,
  groupBonusText,
  joinNames,
  stealBonusText,
} from "../format";
import { boxBounds, NO_OVERLAY, trackLines, type Overlay } from "../map/features";
import { groupKey, type Owner } from "../owners";
import type { LandStoryDto, LonLat, PlayerEntryDto, PlayerViewDto } from "../types";
import { useView } from "../view";
import { ownerOf, useOverlay, useTrack, type MapContext } from "./mapContext";

/** "You", "Lena", "You and Lena". */
const namesOf = (owners: Owner[]) => joinNames(owners.map((o) => o.name));

/** "you", "Lena", "you and Lena": in the middle of a sentence. */
const sentenceNames = (owners: Owner[]) => joinNames(owners.map((o) => (o.isMe ? "you" : o.name)));

/**
 * The story of the land tapped at [at] ([seq]: up to that claim, in history): who holds it and since when, the run
 * that took it with "Open run", the earlier holders; the part of that run's land they still hold outlined. Nobody
 * holding it closes the card.
 */
export function LandStoryCard({
  ctx,
  at,
  seq,
  onClose,
  onOpenRun,
}: {
  ctx: MapContext;
  at: LonLat;
  seq?: number;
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
    return { ...NO_OVERLAY, selected: { polygons: data.outline, color: group.members[0]!.color } };
  }, [data, group?.key]);
  useOverlay(ctx, overlay);

  const head = group ? (
    <span class="owner-line">
      <OverlappingBadges owners={group.members} />
      <span class="grow">
        <strong class="card-title">{namesOf(group.members)}</strong>
        <span class="secondary small">Since {formatRunTime(data!.sinceMs)}</span>
      </span>
    </span>
  ) : (
    <strong class="card-title">Land</strong>
  );
  return (
    <MapPanel wide={ctx.asPanel} label="Land story" head={head} onClose={onClose} cardRef={ctx.cardRef}>
      {!data ? (
        <p class="secondary">{error ? "The story of this land could not be loaded." : "Loading…"}</p>
      ) : (
        <>
          <RunLine story={data} claimer={world.owners.resolve(data.claimer)} onOpenRun={onOpenRun} />
          <EarnLines story={data} owners={world.owners} />
          {data.previous.length ? (
            <>
              <h3 class="facts-heading">Before</h3>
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
            </>
          ) : null}
        </>
      )}
    </MapPanel>
  );
}

/** "Your run · 4.0 ha" or "Lena's run · 2.1 ha" with "Open run"; "Loop closed by hand" under it for a closing. */
function RunLine({
  story,
  claimer,
  onOpenRun,
}: {
  story: LandStoryDto;
  claimer: Owner;
  onOpenRun: (runId: string) => void;
}) {
  const whose = claimer.isMe ? "Your run" : `${claimer.name}'s run`;
  const text = story.claimM2 != null ? `${whose} · ${formatHa(story.claimM2)} ha` : whose;
  return (
    <div class="fact-row">
      <span class="grow">
        <span>{text}</span>
        {story.closedByHand ? <span class="secondary small">Loop closed by hand</span> : null}
      </span>
      {story.runId ? (
        <button class="text-button" onClick={() => onOpenRun(story.runId!)}>
          Open run
        </button>
      ) : null}
    </div>
  );
}

/**
 * What the land earns: its aging step and the next ("Aging: 75 % since Jan 6 · 50 % from Feb 5"), the group bonus
 * ("Group bonus +10 % · 3 runners") and the steal bonus its claim paid ("Steal bonus +12 from Ann").
 */
function EarnLines({ story, owners }: { story: LandStoryDto; owners: MapContext["world"]["owners"] }) {
  const lines = [
    agingText(story),
    groupBonusText(story.groupBonusPercent, story.runners),
    stealBonusText(
      story.stealPoints,
      (story.stealFrom ?? []).map((id) => {
        const o = owners.resolve(id);
        return o.isMe ? "you" : o.name;
      }),
    ),
  ].filter((l): l is string => l != null);
  if (!lines.length) return null;
  return (
    <p class="earn-lines secondary small">
      {lines.map((l) => (
        <span key={l}>{l}</span>
      ))}
    </p>
  );
}

/**
 * The player view: their land bright while the rest dims, the camera framing it, and a card with their badge, name,
 * rank, points and land and their runs that claimed land and the runs of others that took land from them. A tap on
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
  const head = (
    <span class="owner-line">
      <OwnerBadge owner={owner} />
      <span class="grow">
        <strong class="card-title ellipsis">{owner.name}</strong>
        {view ? (
          <span class="secondary small">
            {view.rank != null
              ? `Rank ${view.rank} · ${formatPoints(view.shownTenths ?? (view.points ?? 0) * 10)} pts · ${formatHa(view.heldM2)} ha`
              : `${formatHa(view.heldM2)} ha`}
          </span>
        ) : null}
      </span>
    </span>
  );
  return (
    <MapPanel
      wide={ctx.asPanel}
      label={`${owner.name}: land claimed and lost`}
      head={head}
      onClose={onClose}
      cardRef={ctx.cardRef}
    >
      <h3 class="facts-heading">Land claimed and lost</h3>
      {!view ? (
        <p class="secondary">{error ? "This player's runs could not be loaded." : "Loading…"}</p>
      ) : view.entries.length === 0 ? (
        <p class="secondary">No land claimed or lost yet</p>
      ) : (
        <ul class={`entries${ctx.asPanel ? "" : " entries-scroll"}`}>
          {view.entries.map((e) => (
            <li key={e.seq}>
              <EntryRow
                entry={e}
                owners={world.owners}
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
  selected,
  onClick,
}: {
  entry: PlayerEntryDto;
  owners: MapContext["world"]["owners"];
  selected: boolean;
  onClick: () => void;
}) {
  const loss = entry.kind === "loss";
  const facts = loss
    ? `Taken by ${sentenceNames((entry.takers ?? []).map((t) => owners.resolve(t)))}`
    : runFacts(entry, owners);
  return (
    <button class={`entry-row${selected ? " entry-selected" : ""}`} aria-pressed={selected} onClick={onClick}>
      <span class="grow">
        <span>{formatRunTime(entry.atMs)}</span>
        {facts ? <span class="secondary small">{facts}</span> : null}
      </span>
      <strong class={`entry-land${loss ? " secondary" : ""}`}>
        {loss ? "−" : "+"}
        {formatHa(entry.m2)} ha
      </strong>
    </button>
  );
}

/** "From you and Bob · shared with Cat", either part alone; a loop closed by hand adds "· closed by hand". */
function runFacts(entry: PlayerEntryDto, owners: MapContext["world"]["owners"]): string | null {
  const names = (ids: string[] | undefined) => (ids?.length ? sentenceNames(ids.map((i) => owners.resolve(i))) : null);
  const from = names(entry.takenFrom);
  const shared = names(entry.sharedWith);
  const facts =
    from && shared
      ? `From ${from} · shared with ${shared}`
      : from
        ? `From ${from}`
        : shared
          ? `Shared with ${shared}`
          : null;
  if (!entry.closedByHand) return facts;
  return facts ? `${facts} · closed by hand` : "Closed by hand";
}
