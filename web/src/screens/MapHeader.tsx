// The map's header (concept, Look > Dock): the month as its title line with feedback and sync as bare icons, below it
// my score, large, and the two best others. Text on a white fade over the map, no cards or pills.
import { useEffect, useState } from "preact/hooks";
import { Icon, RankCircle } from "../components";
import { countedRow, rowTenths, useCounted } from "../count";
import {
  formatMonth,
  formatPointsCompact,
  formatRowPoints,
  gapText,
  hasPoints,
  rankText,
  rivalsOf,
  seasonDaysSpoken,
  stripOpensPlayer,
  type Season,
} from "../format";
import type { Owners } from "../owners";
import type { StandingDto } from "../types";
import { FeedbackIconButton } from "./Feedback";

export function MapHeader({
  season,
  nowMs,
  rows,
  meId,
  owners,
  live,
  final,
  aging,
  feedback,
  failed,
  syncing,
  onSync,
  onHowItWorks,
  onOpenRow,
}: {
  season: Season;
  /** The time shown: now, or history's moment. */
  nowMs: number;
  /** The standings then; null leaves the scores out (the open standings say them), undefined while they load. */
  rows: StandingDto[] | null | undefined;
  meId: string;
  owners: Owners;
  /** Not in history: my points count to a new value, ranks slide and a score opens something. */
  live: boolean;
  /** While last month is provisional: its line ("December final in 33 h") and what it opens. */
  final: { text: string; onOpen: () => void } | null;
  /** Land of mine that ages soon ("12.4 ha → 75 % on Jan 7"), shown on the map by a click. */
  aging: { text: string; onShow: () => void } | null;
  /** The feedback icon shows here (beside a screen's panel that screen has its own). */
  feedback: boolean;
  failed: boolean;
  syncing: boolean;
  onSync: () => Promise<void>;
  onHowItWorks: () => void;
  onOpenRow: (row: StandingDto) => void;
}) {
  const left = seasonDaysSpoken(season, nowMs);
  return (
    <header class="map-header">
      <div class="map-header-line">
        <button
          class="map-season"
          onClick={onHowItWorks}
          aria-label={`${formatMonth(season)} season, ${left}. How it works`}
        >
          <strong>{formatMonth(season)}</strong>
          <span class="secondary">{left}</span>
          <span class="map-help" aria-hidden="true">
            ?
          </span>
        </button>
        <span class="map-header-icons">
          {feedback ? <FeedbackIconButton /> : null}
          <SyncButton failed={failed} syncing={syncing} onSync={onSync} />
        </span>
      </div>
      {rows === null ? null : (
        <div class="map-scores">
          {rows ? (
            // Anew on going into history and back, so its numbers there and on return just show
            <Scores key={live ? "live" : "history"} {...{ rows, meId, owners, live, onOpenRow }} />
          ) : null}
        </div>
      )}
      {final ? (
        <button class="map-final" onClick={final.onOpen}>
          <Icon name="clock" size={17} />
          {final.text}
        </button>
      ) : null}
      {aging ? (
        <button class="map-final map-aging" onClick={aging.onShow} aria-label={`${aging.text}. Show on map`}>
          <Icon name="hourglass" size={18} />
          {aging.text}
          <Icon name="chevron_end" size={16} />
        </button>
      ) : null}
    </header>
  );
}

function Scores({
  rows,
  meId,
  owners,
  live,
  onOpenRow,
}: {
  rows: StandingDto[];
  meId: string;
  owners: Owners;
  live: boolean;
  onOpenRow: (row: StandingDto) => void;
}) {
  const named = rows.map((r) => {
    const owner = owners.resolve(r.playerId);
    return { ...r, name: owner.name === "?" ? r.name : owner.name };
  });
  const mine = named.find((r) => r.playerId === meId) ?? {
    rank: 0,
    playerId: meId,
    name: "You",
    colorIndex: 0,
    points: 0,
    areaM2: 0,
  };
  const shown = countedRow(mine, useCounted(rowTenths(mine), live));
  const gap = gapText(named, meId);
  const label = (row: StandingDto) =>
    `${row.playerId === meId ? "You" : row.name}, ${hasPoints(row) ? `rank ${row.rank}` : "no rank"}, ${formatRowPoints(row)} points`;
  const opens = (row: StandingDto) => (live ? (stripOpensPlayer(row) ? ". Show land" : ". Open standings") : "");
  const open = (row: StandingDto) => (live ? () => onOpenRow(row) : undefined);
  const compact = (row: StandingDto) => (row.points < 10 ? formatRowPoints(row) : formatPointsCompact(row.points));
  return (
    <>
      <button class="map-score-me" onClick={open(mine)} aria-label={`${label(mine)}, ${gap}${opens(mine)}`}>
        <span class="map-score-line">
          <RankCircle rank={rankText(mine)} owner={owners.resolve(meId)} slides={live} />
          <span class="map-score-name">{gap}</span>
        </span>
        <span class="map-score-big">{compact(shown)}</span>
      </button>
      {rivalsOf(named, meId).map((row) => (
        <button key={row.playerId} class="map-score" onClick={open(row)} aria-label={`${label(row)}${opens(row)}`}>
          <span class="map-score-line">
            <RankCircle rank={rankText(row)} owner={owners.resolve(row.playerId)} slides={live} />
            <span class="map-score-name">{row.name}</span>
          </span>
          <span class="map-score-points">{compact(row)}</span>
        </button>
      ))}
    </>
  );
}

/**
 * The sync button, always in the header; a click polls now. On its own a sync icon that spins while a poll runs; red
 * with a warning and "Sync failed" while polls fail. A poll started by a click that works shows a green check for a
 * moment (the automatic ones do not, to stay calm).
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
      <button class="map-icon sync-failed" onClick={sync} aria-label="Sync failed. Sync now">
        <Icon name="warning" size={18} />
        Sync failed
      </button>
    );
  }
  const spinning = syncing || asked;
  const checked = done && !spinning;
  return (
    <button
      class={`map-icon${checked ? " sync-done" : ""}`}
      onClick={sync}
      aria-label={spinning ? "Syncing" : checked ? "Synced" : "Sync now"}
    >
      <span class={spinning ? "sync-spin" : undefined}>
        <Icon name={checked ? "check" : "sync"} size={22} />
      </span>
    </button>
  );
}
