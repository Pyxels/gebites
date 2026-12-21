import { useEffect, useRef, useState } from "preact/hooks";
import { api, paths } from "../api";
import { Icon, RankCircle, Screen } from "../components";
import {
  breakdownLines,
  FINAL_AFTER_MS,
  formatFinalDay,
  landColumn,
  formatSeason,
  formatRowPoints,
  hasPoints,
  parseSeason,
  previousSeason,
  rankText,
  seasonEndMs,
  seasonDaysChip,
  seasonDaysSpoken,
  seasonKey,
  seasonOf,
} from "../format";
import type { Owners } from "../owners";
import { didNotScore, foldedMine, provisionalNote } from "../recap";
import type { BreakdownDto, StandingDto, StandingsDto, StandingsGraphDto } from "../types";
import { useView } from "../view";
import { countedRow, rowMoves, rowTenths, useCounted } from "../count";
import { StandingsGraph } from "./StandingsGraph";

/** How far back the past months are looked for at most. */
const MAX_PAST = 60;

/** Whether anybody scored or held land in [s]: the months before the first claim have nobody. */
const anyScore = (s: StandingsDto) => s.rows.some((r) => r.points > 0 || r.areaM2 > 0);

/** This month's standings and the past months (back to the first with claims), each opened on a tap. */
export function Leaderboard({
  current,
  season: opened,
  owners,
  onBack,
  onOpenSettings,
  onOpenPlayer,
  onOpenRecap,
  onHowPoints,
}: {
  current: StandingsDto | null;
  /** A past season ("2026-11") open from the start: from its recap or the new month's card. */
  season?: string;
  owners: Owners;
  onBack: () => void;
  onOpenSettings: () => void;
  /** A row of this month: that player's view on the map. */
  onOpenPlayer: (playerId: string) => void;
  /** Recap on a final month: its recap sheet. */
  onOpenRecap?: (season: string) => void;
  /** The (i) beside the month: "How it works" at points and seasons. */
  onHowPoints?: () => void;
}) {
  const [past, setPast] = useState<StandingsDto[] | null>(null);
  const [open, setOpen] = useState<string | null>(opened ?? null);
  const [failed, setFailed] = useState(false);
  // The season opened from its recap or the new month's card: expanded, and scrolled to once it shows
  const openedRef = useRef<HTMLElement>(null);
  const scrolledTo = useRef<string | null>(null);
  useEffect(() => {
    if (opened) setOpen(opened);
    scrolledTo.current = null;
  }, [opened]);
  const openedShows = !!opened && !!past?.some((st) => st.season === opened);
  useEffect(() => {
    if (!opened || !openedShows || scrolledTo.current === opened) return;
    scrolledTo.current = opened;
    openedRef.current?.scrollIntoView?.({ block: "start" });
  }, [opened, openedShows]);

  useEffect(() => {
    let cancelled = false;
    (async () => {
      const found: StandingsDto[] = [];
      let s = previousSeason(parseSeason(current?.season ?? "") ?? seasonOf(Date.now()));
      for (let i = 0; i < MAX_PAST; i++) {
        const st = await api.standings(seasonKey(s));
        if (!anyScore(st)) break;
        found.push(st);
        if (cancelled) return;
        setPast([...found]);
        s = previousSeason(s);
      }
      if (!cancelled) setPast([...found]);
    })().catch(() => !cancelled && setFailed(true));
    return () => {
      cancelled = true;
    };
  }, []);

  const now = Date.now();
  const season = parseSeason(current?.season ?? "") ?? seasonOf(now);
  return (
    <Screen
      title="Standings"
      onBack={onBack}
      action={
        <button class="icon-button" onClick={onOpenSettings} aria-label="Settings">
          <Icon name="settings" size={24} />
        </button>
      }
    >
      <section class="card">
        <div class="season-title">
          <h2>{formatSeason(season)}</h2>
          <span class="info-chip" aria-label={seasonDaysSpoken(season, now)}>
            {seasonDaysChip(season, now)}
          </span>
          {onHowPoints ? (
            <button class="icon-button info-button" onClick={onHowPoints} aria-label="How points work">
              <Icon name="help" size={22} />
            </button>
          ) : null}
        </div>
        <SeasonGraph version={current} owners={owners} />
        {current ? (
          <Rows standings={current} owners={owners} onOpen={onOpenPlayer} live />
        ) : (
          <p class="secondary">Loading…</p>
        )}
      </section>
      {past?.length ? <h2 class="section-heading">Past seasons</h2> : null}
      {failed && !past?.length ? <p class="secondary">The past months could not be loaded.</p> : null}
      {past?.map((st) => {
        const s = parseSeason(st.season)!;
        const provisional = (st.ended ?? st.final) && !st.final;
        const expanded = open === st.season;
        const scored = { ...st, rows: st.rows.filter(hasPoints) };
        const winner = scored.rows[0];
        const mineLine = foldedMine(scored.rows.find((r) => owners.resolve(r.playerId).isMe));
        const missing = didNotScore(
          owners.players().map((p) => ({ ...p, isMe: owners.resolve(p.id).isMe })),
          new Set(scored.rows.map((r) => r.playerId)),
          s,
        );
        return (
          <section key={st.season} class="card" ref={st.season === opened ? openedRef : undefined}>
            <div class="season-head">
              <button class="season-row" aria-expanded={expanded} onClick={() => setOpen(expanded ? null : st.season)}>
                <span class="grow">
                  {formatSeason(s)}
                  {st.final ? (
                    <span class="season-final secondary small">
                      Final since {formatFinalDay(seasonEndMs(s) + FINAL_AFTER_MS, now)}
                    </span>
                  ) : null}
                </span>
              </button>
              {st.final && onOpenRecap ? (
                <button
                  class="recap-pill"
                  onClick={() => onOpenRecap(st.season)}
                  aria-label={`Recap of ${formatSeason(s)}`}
                >
                  Recap
                </button>
              ) : null}
              <button
                class="season-chevron"
                aria-hidden="true"
                tabIndex={-1}
                onClick={() => setOpen(expanded ? null : st.season)}
              >
                <Icon name="chevron_down" size={22} />
              </button>
            </div>
            {provisional ? <p class="secondary small">{provisionalNote(s, now)}</p> : null}
            {expanded ? (
              <>
                <Rows standings={scored} owners={owners} />
                {missing ? <p class="secondary small">{missing}</p> : null}
              </>
            ) : winner ? (
              <button class="season-folded" onClick={() => setOpen(st.season)} aria-label={`Show ${formatSeason(s)}`}>
                <span class="standing-row">
                  <RankCircle rank={winner.rank} owner={resolveRow(owners, winner)} />
                  <span class="grow standing-name">{resolveRow(owners, winner).name}</span>
                  <span class="standing-points" aria-label={`${formatRowPoints(winner)} points`}>
                    {formatRowPoints(winner)}
                  </span>
                </span>
                {mineLine ? <span class="secondary small">{mineLine}</span> : null}
              </button>
            ) : null}
          </section>
        );
      })}
    </Screen>
  );
}

/** The owner of a row: its name from the row when the player list does not know them yet. */
function resolveRow(owners: Owners, r: StandingDto) {
  const resolved = owners.resolve(r.playerId);
  return resolved.isMe || resolved.name !== "?" ? resolved : { ...resolved, name: r.name };
}

/** This month's graph with its Points | Land switch; nothing while the server hides it (null). */
function SeasonGraph({ version, owners }: { version: unknown; owners: Owners }) {
  const { data } = useView<StandingsGraphDto>(paths.graph(), version);
  const [land, setLand] = useState(false);
  const graph = land ? data?.land : data?.points;
  if (!data?.points && !data?.land) return null;
  return (
    <div class="graph-block">
      <div class="switch" role="radiogroup" aria-label="Graph">
        {(["Points", "Land"] as const).map((label) => {
          const on = (label === "Land") === land;
          return (
            <button
              key={label}
              role="radio"
              aria-checked={on}
              class={`switch-option${on ? " switch-on" : ""}`}
              onClick={() => setLand(label === "Land")}
            >
              {label}
            </button>
          );
        })}
      </div>
      {graph ? <StandingsGraph graph={graph} owners={owners} land={land} /> : null}
    </div>
  );
}

/** A row's points; mine count to a new value (Look > Motion). */
function CountedPoints({ row, counts }: { row: StandingDto; counts: boolean }) {
  return <>{formatRowPoints(countedRow(row, useCounted(rowTenths(row), counts)))}</>;
}

function Rows({
  standings,
  owners,
  onOpen,
  live = false,
}: {
  standings: StandingsDto;
  owners: Owners;
  onOpen?: (playerId: string) => void;
  /** The current season's: my points count and ranks slide (Look > Motion); past seasons just show. */
  live?: boolean;
}) {
  // My row starts folded open, the others folded; a tap anywhere on a row but its name folds it open to show where its
  // points come from: the fold button after the points is the row's one fold control, its tap area (and focus ring)
  // stretched over the row in the stylesheet, the name's button above it
  const myId = standings.rows.find((r) => resolveRow(owners, r).isMe)?.playerId;
  const [unfolded, setUnfolded] = useState<ReadonlySet<string>>(() => new Set(myId ? [myId] : []));
  // Once only: who I am may be known only after the first render
  const seeded = useRef(!!myId);
  useEffect(() => {
    if (!myId || seeded.current) return;
    seeded.current = true;
    setUnfolded((was) => new Set([...was, myId]));
  }, [myId]);
  if (!anyScore(standings)) return <p class="secondary">No land yet. Close a loop to start scoring.</p>;
  // The points end at one edge, so the land before them lines up too: as wide as the widest, a fold's chevron or its room
  const pointsWidth = `${Math.max(...standings.rows.map((r) => formatRowPoints(r).length))}ch`;
  const anyFold = standings.rows.some((r) => r.breakdown);
  const toggle = (id: string) =>
    setUnfolded((was) => {
      const next = new Set(was);
      if (!next.delete(id)) next.add(id);
      return next;
    });
  return (
    <ol class="standings">
      {standings.rows.map((r) => {
        const owner = resolveRow(owners, r);
        const open = unfolded.has(r.playerId);
        const points = (
          <span class="standing-points" style={{ minWidth: pointsWidth }} aria-label={`${formatRowPoints(r)} points`}>
            <CountedPoints row={r} counts={rowMoves(owner.isMe, live).counts} />
          </span>
        );
        return (
          <li key={r.playerId} class={`standing-item${r.breakdown ? " standing-foldable" : ""}`}>
            <span class={`standing-row${owner.isMe ? " standing-me" : ""}`}>
              <RankCircle rank={rankText(r)} owner={owner} slides={rowMoves(owner.isMe, live).slides} />
              <span class="grow">
                {onOpen ? (
                  <button
                    class="standing-name name-button"
                    onClick={() => onOpen(r.playerId)}
                    title={`Show ${owner.name}'s land`}
                  >
                    {owner.name}
                  </button>
                ) : (
                  <span class="standing-name">{owner.name}</span>
                )}
              </span>
              <LandCell row={r} />
              {r.breakdown ? (
                <button
                  class="standing-fold"
                  aria-expanded={open}
                  aria-label={`${formatRowPoints(r)} points: where ${owner.isMe ? "your" : `${owner.name}'s`} points come from`}
                  onClick={() => toggle(r.playerId)}
                >
                  {points}
                  <span class={`fold-chevron${open ? " fold-open" : ""}`} aria-hidden="true">
                    <Icon name="chevron_down" size={18} />
                  </span>
                </button>
              ) : (
                <span class="standing-fold-room">
                  {points}
                  {anyFold ? <span class="fold-chevron fold-none" aria-hidden="true" /> : null}
                </span>
              )}
            </span>
            {open && r.breakdown ? <Breakdown row={r} breakdown={r.breakdown} /> : null}
          </li>
        );
      })}
    </ol>
  );
}

/**
 * A folded open row: land (with what aging cost), the group bonus, the steal bonus and landmarks, in points, their
 * numbers right-aligned under the row's points so they add up in a column.
 */
function Breakdown({ row, breakdown }: { row: StandingDto; breakdown: BreakdownDto }) {
  const rowTenths = row.shownTenths ?? Math.floor(row.points) * 10;
  return (
    <dl class="breakdown">
      {breakdownLines(breakdown, rowTenths).map((l) => (
        <div key={l.label} class="breakdown-line">
          <dt>
            {l.label}
            {l.note ? (
              <>
                <span class="secondary"> · </span>
                <span class="breakdown-note small">{l.note}</span>
              </>
            ) : null}
          </dt>
          <dd class={`breakdown-points${l.bonus ? " bonus" : ""}`}>{l.points}</dd>
        </div>
      ))}
    </dl>
  );
}

/**
 * A row's land column, small and grey before the points: "123 ha" ("–" without land), with landmarks held a landmark
 * icon and "+20" before it, so the hectares line up.
 */
function LandCell({ row }: { row: StandingDto }) {
  const { hectares, landmarkHa, spoken } = landColumn(row);
  return (
    <span class="standing-land secondary small" aria-label={spoken}>
      {landmarkHa !== null ? (
        <span class="land-bonus" aria-hidden="true">
          <Icon name="tower" size={12} />+{landmarkHa}
        </span>
      ) : null}
      <span aria-hidden="true">{hectares ?? "–"}</span>
    </span>
  );
}
