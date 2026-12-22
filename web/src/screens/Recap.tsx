// The season recap (a final month looked back on) and the new month's card on the map (last month provisional), as
// the app's SeasonRecapScreen.kt shows them; the numbers come from the server (`/view/recap`, `/view/month-start`).
import { paths } from "../api";
import { Icon, OwnerBadge } from "../components";
import {
  FINAL_AFTER_MS,
  formatFinalDay,
  formatHa,
  formatMonth,
  formatPoints,
  nextSeason,
  parseSeason,
  seasonEndMs,
  seasonOf,
} from "../format";
import type { Owner, Owners } from "../owners";
import {
  agingChip,
  agingLine,
  agingShowable,
  AWARDS,
  awardLine,
  awardWinners,
  isNewcomerStart,
  MONTH_START_NEWCOMER,
  monthStartChips,
  monthStartText,
  myBestAwardLine,
  podiumColumns,
  recapHeadline,
  recapInvite,
  recapParts,
  runsLabel,
  tenthsOf,
  winnerNames,
} from "../recap";
import type { AgingStepDto, MonthStartDto, RecapDto, StandingDto } from "../types";
import { useView } from "../view";
import { useCounted } from "../count";
import { FeedbackButton } from "./Feedback";

/** The owner of a row: its name from the row when the player list does not know them yet. */
function ownerOf(owners: Owners, row: StandingDto): Owner {
  const o = owners.resolve(row.playerId);
  return o.isMe || o.name !== "?" ? o : { ...o, name: row.name };
}

/** The recap of [season] ("2026-11"): who I am in it (or that the month now is open), podium, my points, what ages next. */
export function Recap({
  season,
  owners,
  version,
  onClose,
  onOpenStandings,
  onShowMyLand,
  onImport,
  onShowAging,
  onHowItWorks,
  onHowAwards,
}: {
  season: string;
  owners: Owners;
  version: unknown;
  onClose: () => void;
  onOpenStandings: (season: string) => void;
  onShowMyLand: () => void;
  onImport: () => void;
  /** The aging note tapped: the recap closes and the map shows that land. */
  onShowAging: (step: AgingStepDto) => void;
  onHowItWorks: () => void;
  /** The awards' (i): "How it works" at them. */
  onHowAwards: () => void;
}) {
  const { data, error } = useView<RecapDto>(paths.recap(season), version);
  const s = parseSeason(season);
  const month = s ? formatMonth(s) : season;
  const now = Date.now();
  const finalSince = s ? ` since ${formatFinalDay(seasonEndMs(s) + FINAL_AFTER_MS, now)}` : "";
  return (
    <div class="screen recap">
      <header class="recap-header">
        <div class="grow">
          <span class="secondary small recap-kicker">Season recap · final{finalSince}</span>
          <h1>{s ? `${month} ${s.year}` : season}</h1>
        </div>
        <FeedbackButton />
        <button class="icon-button recap-close" onClick={onClose} aria-label="Close">
          <Icon name="close" size={24} />
        </button>
      </header>
      <main class="screen-body">
        {data ? (
          <>
            {data.mine ? (
              <MyResult recap={data} mine={data.mine} owners={owners} month={month} />
            ) : (
              <Invite recap={data} month={month} now={now} onHowItWorks={onHowItWorks} />
            )}
            {data.podium.length ? <Podium rows={data.podium} owners={owners} /> : null}
            <Awards recap={data} owners={owners} now={now} onHow={onHowAwards} />
            {data.mine ? <MyPoints recap={data} mine={data.mine} owners={owners} /> : null}
            {data.nextAging ? (
              <div class="recap-next">
                <span class="secondary small recap-next-label">Next for your land</span>
                <AgingNote step={data.nextAging} now={now} onShow={onShowAging} />
              </div>
            ) : null}
            <div class="recap-actions">
              <button class="secondary-button" onClick={() => onOpenStandings(data.season)}>
                Standings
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

/** The first line about me: "You won December" with the lead, "You finished 4th of 6" with the gap. */
function MyResult({
  recap,
  mine,
  owners,
  month,
}: {
  recap: RecapDto;
  mine: StandingDto;
  owners: Owners;
  month: string;
}) {
  const line = recapHeadline(mine, recap.podium, recap.scorers ?? 0, month, (r) => ownerOf(owners, r).name);
  return (
    <section class="recap-result">
      <h2 class="recap-headline">{line.title}</h2>
      {line.sub ? <p class="recap-sub">{line.sub}</p> : null}
    </section>
  );
}

/** For a player who did not score: the month now is wide open (who won shows on the podium). */
function Invite({
  recap,
  month,
  now,
  onHowItWorks,
}: {
  recap: RecapDto;
  month: string;
  now: number;
  onHowItWorks: () => void;
}) {
  const invite = recapInvite(now);
  return (
    <section class="recap-result">
      <h2 class="recap-headline">{invite.title}</h2>
      <p class="recap-invite-body">{invite.body}</p>
      {/* Who won shows on the podium below */}
      {recap.podium.length ? null : <p class="secondary small">Nobody scored in {month}.</p>}
      <button class="link small recap-howto" onClick={onHowItWorks}>
        How it works
      </button>
    </section>
  );
}

/** The top three in three columns, the first in the middle; steps by rank (ties stand equally high), a crown on first. */
function Podium({ rows, owners }: { rows: StandingDto[]; owners: Owners }) {
  return (
    <section class="card podium" aria-label="Top three">
      {podiumColumns(rows).map((place, i) => {
        if (!place) return <div key={`empty-${i}`} class="podium-place" />;
        const r = place.row;
        const owner = ownerOf(owners, r);
        const first = r.rank === 1;
        return (
          <div key={r.playerId} class={`podium-place${first ? " podium-first" : ""}`}>
            {first ? (
              <span class="podium-crown">
                <Icon name="crown" size={22} />
              </span>
            ) : null}
            {/* The name under it says "You" already: my badge without the word */}
            <OwnerBadge owner={owner} size={first ? 48 : 40} label={false} />
            <span class="podium-name">{owner.name}</span>
            <span class="podium-points">{formatPoints(tenthsOf(r))}</span>
            <span
              class="podium-step"
              style={{ background: owner.color.pastel, height: `${place.step}px` }}
              aria-label={`Rank ${r.rank}`}
            >
              {r.rank}
            </span>
          </div>
        );
      })}
    </section>
  );
}

/** The most badges an award's row shows; its names say them all. */
const MAX_AWARD_BADGES = 3;

/**
 * The awards (rules 42 to 44), a row each, mine on my colour, with an (i) to "How it works"; below them my best place
 * when I won none. Nothing without any; an award of a newer server is left out.
 */
function Awards({ recap, owners, now, onHow }: { recap: RecapDto; owners: Owners; now: number; onHow: () => void }) {
  const awards = (recap.awards ?? []).filter((a) => AWARDS[a.kind]);
  if (!awards.length) return null;
  const best = recap.myBestAward ? myBestAwardLine(recap.myBestAward, owners) : null;
  return (
    <section class="card awards">
      <div class="awards-header">
        <h2>Awards</h2>
        <button class="icon-button info-button" onClick={onHow} aria-label="How awards work">
          <Icon name="help" size={22} />
        </button>
      </div>
      <ul>
        {awards.map((a) => {
          const winners = awardWinners(a.winners, owners);
          const all = winners.flat().filter((o, i, list) => list.findIndex((x) => x.id === o.id) === i);
          const me = all.find((o) => o.isMe);
          return (
            <li key={a.kind}>
              <span class="award-icon" style={me ? { background: me.color.pastel } : undefined}>
                <Icon name={`award_${a.kind}`} size={24} />
              </span>
              <span class="award-text">
                <span class="secondary small">{AWARDS[a.kind]!.title}</span>
                <strong>{winnerNames(winners)}</strong>
                <span class="secondary small">{awardLine(a, a.from ? owners.resolve(a.from) : null, now)}</span>
              </span>
              <span class="badges-row">
                {/* The names say "You" already: my badge without the word */}
                {all.slice(0, MAX_AWARD_BADGES).map((o) => (
                  <OwnerBadge key={o.id} owner={o} label={false} />
                ))}
              </span>
            </li>
          );
        })}
      </ul>
      {best ? <p class="secondary small award-best">{best}</p> : null}
    </section>
  );
}

/** "Where your 22,562 came from": the bar and its chips, then my runs and my land. */
function MyPoints({ recap, mine, owners }: { recap: RecapDto; mine: StandingDto; owners: Owners }) {
  const tenths = tenthsOf(mine);
  // Counts up once as the recap opens (Look > Motion)
  const counted = useCounted(tenths, true, 0);
  const split = mine.breakdown ? recapParts(mine.breakdown, tenths) : null;
  const total = split?.parts.reduce((sum, p) => sum + p.tenths, 0) ?? 0;
  const runs = recap.runsClaimed ?? 0;
  const myColor = owners.resolve(mine.playerId).color.base;
  return (
    <>
      <section class="card">
        {/* Read out as the whole value at once */}
        <h2 aria-label={`Where your ${formatPoints(tenths)} came from`}>
          Where your {formatPoints(counted)} came from
        </h2>
        {split && total > 0 ? (
          <>
            <div class="recap-bar" role="img" aria-label={split.parts.map((p) => p.text).join(", ")}>
              {split.parts
                .filter((p) => p.tenths > 0)
                .map((p) => (
                  <span
                    key={p.kind}
                    class={`recap-bar-${p.kind}`}
                    style={{ flexGrow: p.tenths, ...(p.kind === "land" ? { background: myColor } : {}) }}
                  />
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
          <strong>{runs}</strong>
          <span class="secondary small">{runsLabel(runs)}</span>
        </div>
        <div class="card recap-tile">
          <strong>{formatHa(mine.areaM2)} ha</strong>
          <span class="secondary small">land at month end</span>
        </div>
      </div>
    </>
  );
}

/**
 * The next aging step of my land, in the aging amber; with its shape known a button that shows that land on the map
 * ([onShow]).
 */
function AgingNote({ step, now, onShow }: { step: AgingStepDto; now: number; onShow: (step: AgingStepDto) => void }) {
  const line = agingLine(step, now);
  const text = (
    <span>
      <strong>{line.lead}</strong> {line.rest}
    </span>
  );
  if (!agingShowable(step)) return <p class="recap-aging">{text}</p>;
  return (
    <button class="recap-aging aging-button" onClick={() => onShow(step)}>
      {text}
      <span class="aging-show">
        Show on map <Icon name="chevron_end" size={16} />
      </span>
    </button>
  );
}

/** The new month's aging chip in amber, "115 ha → 75 % on Jan 7"; with its shape known a button showing that land. */
function AgingChip({ step, now, onShow }: { step: AgingStepDto; now: number; onShow: (step: AgingStepDto) => void }) {
  const text = agingChip(step, now);
  if (!agingShowable(step))
    return (
      <span class="effect-chip effect-aging chip-icon">
        <Icon name="hourglass" size={14} />
        {text}
      </span>
    );
  return (
    <button class="chip-target" onClick={() => onShow(step)} aria-label={`${text}. Show on map`}>
      <span class="effect-chip effect-aging chip-icon">
        <Icon name="hourglass" size={14} />
        {text}
        <Icon name="chevron_end" size={14} />
      </span>
    </button>
  );
}

/**
 * The new month's card on the map while last month is provisional, once: points are back to 0, a chip for my place in
 * last month so far (when it is final the pill next to the season says), and what of my land ages next (tapped: shown on the map). Got it puts it
 * away; the standings open last month and leave the card. A player with no land and no points last month gets one
 * card on how to start instead.
 */
export function MonthStartCard({
  start,
  holdsLand,
  onDone,
  onOpenStandings,
  onShowAging,
  onHowItWorks,
}: {
  start: MonthStartDto;
  /** I hold land now: the card tells that it stays mine. */
  holdsLand: boolean;
  onDone: () => void;
  onOpenStandings: (season: string) => void;
  onShowAging: (step: AgingStepDto) => void;
  onHowItWorks: () => void;
}) {
  const s = parseSeason(start.season);
  const last = s ? formatMonth(s) : start.season;
  const now = Date.now();
  const current = formatMonth(nextSeason(s ?? seasonOf(now)));
  const title = `${current} has begun`;
  if (isNewcomerStart(start, holdsLand)) {
    return (
      <div class="card notice-card month-card" role="group" aria-label={title}>
        <strong class="month-card-title">{title}</strong>
        <p class="month-card-lead">{MONTH_START_NEWCOMER}</p>
        <div class="card-actions">
          <button class="text-button" onClick={onHowItWorks}>
            How it works
          </button>
          <button class="text-button" onClick={onDone}>
            Got it
          </button>
        </div>
      </div>
    );
  }
  const mine = start.mine;
  const chips = monthStartChips(mine ? { rank: mine.rank, tenths: tenthsOf(mine) } : null);
  const aging = start.nextAging;
  return (
    <div class="card notice-card month-card" role="group" aria-label={title}>
      <strong class="month-card-title">{title}</strong>
      <p class="month-card-lead">{monthStartText(holdsLand)}</p>
      {chips.mine || aging ? (
        <div class="chip-row">
          {chips.mine ? (
            <span class="info-chip" aria-label={chips.mineSpoken ?? undefined}>
              {mine?.rank === 1 ? <Icon name="crown" size={14} /> : null}
              {chips.mine}
            </span>
          ) : null}
          {aging ? <AgingChip step={aging} now={now} onShow={onShowAging} /> : null}
        </div>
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
  );
}
