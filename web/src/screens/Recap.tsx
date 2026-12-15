// The season recap (a final month looked back on) and the new month's card on the map (last month provisional), as
// the app's SeasonRecapScreen.kt shows them; the numbers come from the server (`/view/recap`, `/view/month-start`).
import { paths } from "../api";
import { Icon, OwnerBadge } from "../components";
import {
  formatDayTime,
  formatHa,
  formatMonth,
  formatPoints,
  formatShortDay,
  nextSeason,
  ordinal,
  parseSeason,
  seasonOf,
} from "../format";
import type { Owner, Owners } from "../owners";
import { agingLine, monthAge, monthStartText, recapParts, winnerLine } from "../recap";
import type { AgingStepDto, MonthStartDto, RecapDto, StandingDto } from "../types";
import { useView } from "../view";

/** The owner of a row: its name from the row when the player list does not know them yet. */
function ownerOf(owners: Owners, row: StandingDto): Owner {
  const o = owners.resolve(row.playerId);
  return o.isMe || o.name !== "?" ? o : { ...o, name: row.name };
}

const tenthsOf = (row: StandingDto) => row.shownTenths ?? Math.floor(row.points) * 10;

/** The recap of [season] ("2026-11"): podium, where my points came from or who won, and what ages next. */
export function Recap({
  season,
  owners,
  version,
  onClose,
  onOpenStandings,
  onShowMyLand,
  onImport,
}: {
  season: string;
  owners: Owners;
  version: unknown;
  onClose: () => void;
  onOpenStandings: (season: string) => void;
  onShowMyLand: () => void;
  onImport: () => void;
}) {
  const { data, error } = useView<RecapDto>(paths.recap(season), version);
  const s = parseSeason(season);
  const month = s ? formatMonth(s) : season;
  const now = Date.now();
  return (
    <div class="screen recap">
      <header class="recap-header">
        <div class="grow">
          <span class="secondary small recap-kicker">Season recap · final</span>
          <h1>{s ? `${month} ${s.year}` : season}</h1>
        </div>
        <button class="icon-button" onClick={onClose} aria-label="Close">
          <Icon name="close" size={24} />
        </button>
      </header>
      <main class="screen-body">
        {data ? (
          <>
            {data.podium.length ? (
              <Podium rows={data.podium} owners={owners} />
            ) : (
              <p class="secondary">Nobody scored in {month}.</p>
            )}
            {data.mine ? <MyPoints recap={data} mine={data.mine} owners={owners} now={now} /> : null}
            {!data.mine ? (
              <section class="card recap-invite">
                {data.podium[0] ? (
                  <h2>
                    {winnerLine(
                      ownerOf(owners, data.podium[0]).name,
                      ownerOf(owners, data.podium[0]).isMe,
                      data.season,
                      tenthsOf(data.podium[0]),
                    )}
                  </h2>
                ) : null}
                <p>
                  <strong>{monthAge(now)}.</strong>{" "}
                  <span class="secondary">One closed loop puts you on the board.</span>
                </p>
              </section>
            ) : null}
            {data.nextAging ? <AgingNote step={data.nextAging} now={now} /> : null}
            <div class="recap-actions">
              <button class="secondary-button" onClick={() => onOpenStandings(data.season)}>
                {month} standings
              </button>
              {data.mine ? (
                <button class="primary-button" onClick={onShowMyLand}>
                  Show my land
                </button>
              ) : (
                <button class="primary-button" onClick={onImport}>
                  Import a run
                </button>
              )}
            </div>
          </>
        ) : error ? (
          <p class="secondary">
            {error.status === 404 ? `${month} is not final yet.` : "The recap could not be loaded."}
          </p>
        ) : (
          <p class="secondary">Loading…</p>
        )}
      </main>
    </div>
  );
}

/** The top three, the first in the middle and highest; ties as the standings rank them. */
function Podium({ rows, owners }: { rows: StandingDto[]; owners: Owners }) {
  // Second, first, third from left to right
  const order = rows.length === 3 ? [rows[1]!, rows[0]!, rows[2]!] : rows.length === 2 ? [rows[1]!, rows[0]!] : rows;
  return (
    <section class="card podium" aria-label="Top three">
      {order.map((r) => {
        const owner = ownerOf(owners, r);
        const place = rows.indexOf(r);
        return (
          <div key={r.playerId} class={`podium-place podium-${place + 1}`}>
            <OwnerBadge owner={owner} size={place === 0 ? 48 : 40} />
            <span class="podium-name">{owner.name}</span>
            <span class="podium-points">{formatPoints(tenthsOf(r))}</span>
            <span class="podium-step" style={{ background: owner.color.pastel }} aria-label={`Rank ${r.rank}`}>
              {r.rank}
            </span>
          </div>
        );
      })}
    </section>
  );
}

/** "Where your 22,562 came from": the bar and its chips, then my land, runs and the season's biggest loop. */
function MyPoints({ recap, mine, owners, now }: { recap: RecapDto; mine: StandingDto; owners: Owners; now: number }) {
  const tenths = tenthsOf(mine);
  const split = mine.breakdown ? recapParts(mine.breakdown, tenths) : null;
  const total = split?.parts.reduce((sum, p) => sum + p.tenths, 0) ?? 0;
  const biggest = recap.biggest;
  const runs = recap.runsClaimed ?? 0;
  const biggestBy = biggest ? owners.resolve(biggest.playerId) : null;
  return (
    <>
      <section class="card">
        <h2>Where your {formatPoints(tenths)} came from</h2>
        {split && total > 0 ? (
          <>
            <div class="recap-bar" role="img" aria-label={split.parts.map((p) => p.text).join(", ")}>
              {split.parts
                .filter((p) => p.tenths > 0)
                .map((p) => (
                  <span key={p.kind} class={`recap-bar-${p.kind}`} style={{ flexGrow: p.tenths }} />
                ))}
            </div>
            <div class="effects">
              {split.parts.map((p) => (
                <span key={p.kind} class={`effect-chip ${p.kind === "land" ? "effect-plain" : "effect-bonus"}`}>
                  {p.text}
                </span>
              ))}
              {split.aging ? <span class="effect-chip effect-aging">{split.aging}</span> : null}
            </div>
          </>
        ) : null}
      </section>
      <div class="recap-tiles">
        <div class="card recap-tile">
          <strong>{formatHa(mine.areaM2)} ha</strong>
          <span class="secondary small">land at month end</span>
        </div>
        <div class="card recap-tile">
          <strong>{runs}</strong>
          <span class="secondary small">{runs === 1 ? "run that claimed" : "runs that claimed"}</span>
        </div>
        {biggest && biggestBy ? (
          <div class="card recap-tile">
            <strong>{formatHa(biggest.m2)} ha</strong>
            <span class="secondary small">
              biggest loop · {biggestBy.name}, {formatShortDay(biggest.acceptedAtMs, now)}
            </span>
          </div>
        ) : null}
      </div>
    </>
  );
}

/** The next aging step of my land, in the aging amber. */
function AgingNote({ step, now }: { step: AgingStepDto; now: number }) {
  const line = agingLine(step, now);
  return (
    <p class="recap-aging">
      <strong>{line.lead}</strong> {line.rest}
    </p>
  );
}

/**
 * The new month's card on the map while last month is provisional, once: points start again, when last month locks
 * and my place in it so far, and what of my land ages next. Got it puts it away; the standings open last month.
 */
export function MonthStartCard({
  start,
  holdsLand,
  onDone,
  onOpenStandings,
}: {
  start: MonthStartDto;
  /** I hold land now: the card tells that it stays mine. */
  holdsLand: boolean;
  onDone: () => void;
  onOpenStandings: (season: string) => void;
}) {
  const s = parseSeason(start.season);
  const last = s ? formatMonth(s) : start.season;
  const now = Date.now();
  const current = formatMonth(nextSeason(s ?? seasonOf(now)));
  const mine = start.mine;
  const aging = start.nextAging ? agingLine(start.nextAging, now) : null;
  return (
    <div class="notices">
      <div class="card notice-card" role="group" aria-label={`${current} has begun`}>
        <strong>{current} has begun</strong>
        <p>{monthStartText(current, holdsLand)}</p>
        <p class="secondary small">
          <strong class="ink">
            {last} locks {formatDayTime(start.finalAtMs)}.
          </strong>{" "}
          Until then deleted runs and joins can still change it.
          {mine ? ` You are ${ordinal(mine.rank)} with ${formatPoints(tenthsOf(mine))}.` : ""}
        </p>
        {aging ? (
          <p class="secondary small">
            <strong class="ink">{aging.lead}</strong> {aging.rest}
          </p>
        ) : null}
        <div class="card-actions">
          <button class="text-button" onClick={onDone}>
            Got it
          </button>
          <button class="text-button" onClick={() => onOpenStandings(start.season)}>
            {last} standings
          </button>
        </div>
      </div>
    </div>
  );
}
