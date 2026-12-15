import { useEffect, useRef, useState } from "preact/hooks";
import { api, paths } from "../api";
import { Icon, RankCircle, Screen } from "../components";
import {
  breakdownLines,
  FINAL_AFTER_MS,
  formatHa,
  formatRunTime,
  formatSeason,
  formatRowPoints,
  parseSeason,
  previousSeason,
  seasonEndMs,
  seasonEndsIn,
  seasonKey,
  seasonOf,
  type Season,
} from "../format";
import type { Owners } from "../owners";
import type { BreakdownDto, StandingDto, StandingsDto, StandingsGraphDto } from "../types";
import { useView } from "../view";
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
        <h2>{formatSeason(season)}</h2>
        <p class="secondary">{seasonEndsIn(season, now)}</p>
        <p class="secondary small">
          1 point per hectare per day, counted every minute. Land earns less as it ages; shared land and taking land
          earn bonuses. Points reset each month, land stays.
          {current?.rows.some((r) => r.breakdown) ? " Tap a row to see where its points come from." : ""}
        </p>
        <SeasonGraph version={current} owners={owners} />
        {current ? (
          <Rows standings={current} owners={owners} onOpen={onOpenPlayer} />
        ) : (
          <p class="secondary">Loading…</p>
        )}
      </section>
      <h2 class="section-heading">Past seasons</h2>
      {past?.length === 0 && !failed ? <p class="secondary">Finished months show up here.</p> : null}
      {failed && !past?.length ? <p class="secondary">The past months could not be loaded.</p> : null}
      {past?.map((st) => {
        const s = parseSeason(st.season)!;
        const provisional = (st.ended ?? st.final) && !st.final;
        const expanded = open === st.season;
        return (
          <section key={st.season} class="card" ref={st.season === opened ? openedRef : undefined}>
            <div class="season-head">
              <button class="season-row" aria-expanded={expanded} onClick={() => setOpen(expanded ? null : st.season)}>
                <span class="grow">{formatSeason(s)}</span>
                {provisional ? <span class="tag">provisional</span> : null}
              </button>
              {st.final && onOpenRecap ? (
                <button
                  class="text-button"
                  onClick={() => onOpenRecap(st.season)}
                  aria-label={`Recap of ${formatSeason(s)}`}
                >
                  Recap
                </button>
              ) : null}
            </div>
            {expanded ? (
              <>
                {provisional ? <ProvisionalNote season={s} /> : null}
                <Rows standings={st} owners={owners} />
              </>
            ) : null}
          </section>
        );
      })}
    </Screen>
  );
}

function ProvisionalNote({ season }: { season: Season }) {
  const until = formatRunTime(seasonEndMs(season) + FINAL_AFTER_MS);
  return (
    <p class="secondary small">Provisional until {until}: disputes, joins and deleted runs can still change it.</p>
  );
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

function Rows({
  standings,
  owners,
  onOpen,
}: {
  standings: StandingsDto;
  owners: Owners;
  onOpen?: (playerId: string) => void;
}) {
  const [unfolded, setUnfolded] = useState<ReadonlySet<string>>(new Set());
  if (!anyScore(standings)) return <p class="secondary">No land yet. Close a loop to start scoring.</p>;
  const toggle = (id: string) =>
    setUnfolded((was) => {
      const next = new Set(was);
      if (!next.delete(id)) next.add(id);
      return next;
    });
  return (
    <ol class="standings">
      {standings.rows.map((r) => {
        const resolved = owners.resolve(r.playerId);
        const owner = resolved.isMe || resolved.name !== "?" ? resolved : { ...resolved, name: r.name };
        const open = unfolded.has(r.playerId);
        const points = (
          <span class="standing-points">
            {formatRowPoints(r)} <small>pts</small>
          </span>
        );
        return (
          <li key={r.playerId} class={`standing-item${r.breakdown ? " standing-foldable" : ""}`}>
            <span class={`standing-row${owner.isMe ? " standing-me" : ""}`}>
              <RankCircle rank={r.rank} owner={owner} />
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
                <LandLine areaM2={r.areaM2} bonusM2={r.bonusM2 ?? 0} />
              </span>
              {r.breakdown ? (
                <button
                  class="standing-fold"
                  aria-expanded={open}
                  aria-label={`${formatRowPoints(r)} points: where ${owner.isMe ? "your" : `${owner.name}'s`} points come from`}
                  onClick={() => toggle(r.playerId)}
                >
                  {points}
                </button>
              ) : (
                points
              )}
            </span>
            {open && r.breakdown ? <Breakdown row={r} breakdown={r.breakdown} /> : null}
          </li>
        );
      })}
    </ol>
  );
}

/** A folded open row: land (with what aging cost), the group bonus, the steal bonus and landmarks, in points. */
function Breakdown({ row, breakdown }: { row: StandingDto; breakdown: BreakdownDto }) {
  const rowTenths = row.shownTenths ?? Math.floor(row.points) * 10;
  return (
    <dl class="breakdown">
      {breakdownLines(breakdown, rowTenths).map((l) => (
        <div key={l.label} class="breakdown-line">
          <dt>{l.label}</dt>
          <dd class={`breakdown-points${l.bonus ? " bonus" : ""}`}>{l.points}</dd>
          <dd class="breakdown-note small">
            {l.note ? (
              <>
                <span class="secondary">· </span>
                <span class="aging">{l.note}</span>
              </>
            ) : null}
          </dd>
        </div>
      ))}
    </dl>
  );
}

/** A row's land, "123 ha", and with landmarks held their bonus after it, "123 ha + 20" and a landmark icon. */
function LandLine({ areaM2, bonusM2 }: { areaM2: number; bonusM2: number }) {
  const land = `${formatHa(areaM2)} ha`;
  if (bonusM2 <= 0) return <span class="secondary small">{land}</span>;
  const bonus = Math.round(bonusM2 / 10_000);
  return (
    <span class="secondary small" aria-label={`${land} plus ${bonus} ha from landmarks`}>
      {land} + {bonus} <Icon name="tower" size={12} />
    </span>
  );
}
