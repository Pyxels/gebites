import { useEffect, useState } from "preact/hooks";
import { api } from "../api";
import { Icon, RankCircle, Screen } from "../components";
import {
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
import type { StandingsDto } from "../types";

/** How far back the past months are looked for at most. */
const MAX_PAST = 60;

/** Whether anybody scored or held land in [s]: the months before the first claim have nobody. */
const anyScore = (s: StandingsDto) => s.rows.some((r) => r.points > 0 || r.areaM2 > 0);

/** This month's standings and the past months (back to the first with claims), each opened on a tap. */
export function Leaderboard({
  current,
  owners,
  onBack,
  onOpenSettings,
}: {
  current: StandingsDto | null;
  owners: Owners;
  onBack: () => void;
  onOpenSettings: () => void;
}) {
  const [past, setPast] = useState<StandingsDto[] | null>(null);
  const [open, setOpen] = useState<string | null>(null);
  const [failed, setFailed] = useState(false);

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
          1 point per hectare per day, counted every minute. Points reset each month, land stays.
        </p>
        {current ? <Rows standings={current} owners={owners} /> : <p class="secondary">Loading…</p>}
      </section>
      <h2 class="section-heading">Past seasons</h2>
      {past?.length === 0 && !failed ? <p class="secondary">Finished months show up here.</p> : null}
      {failed && !past?.length ? <p class="secondary">The past months could not be loaded.</p> : null}
      {past?.map((st) => {
        const s = parseSeason(st.season)!;
        const provisional = (st.ended ?? st.final) && !st.final;
        const expanded = open === st.season;
        return (
          <section key={st.season} class="card">
            <button class="season-row" aria-expanded={expanded} onClick={() => setOpen(expanded ? null : st.season)}>
              <span class="grow">{formatSeason(s)}</span>
              {provisional ? <span class="tag">provisional</span> : null}
            </button>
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

function Rows({ standings, owners }: { standings: StandingsDto; owners: Owners }) {
  if (!anyScore(standings)) return <p class="secondary">No land yet. Close a loop to start scoring.</p>;
  return (
    <ol class="standings">
      {standings.rows.map((r) => {
        const resolved = owners.resolve(r.playerId);
        const owner = resolved.isMe || resolved.name !== "?" ? resolved : { ...resolved, name: r.name };
        return (
          <li key={r.playerId} class={`standing-row${owner.isMe ? " standing-me" : ""}`}>
            <RankCircle rank={r.rank} owner={owner} />
            <span class="grow">
              <span class="standing-name">{owner.name}</span>
              <LandLine areaM2={r.areaM2} bonusM2={r.bonusM2 ?? 0} />
            </span>
            <span class="standing-points">
              {formatRowPoints(r)} <small>pts</small>
            </span>
          </li>
        );
      })}
    </ol>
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
