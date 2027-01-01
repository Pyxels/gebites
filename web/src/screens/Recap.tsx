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
  awardAmount,
  awardAmountText,
  awardWinners,
  isNewcomerStart,
  MONTH_START_NEWCOMER,
  monthStartChips,
  monthStartText,
  myAwardDetail,
  myBestAward,
  podiumColumns,
  recapHeadline,
  recapInvite,
  recapParts,
  runsLabel,
  tenthsOf,
  winnerNames,
} from "../recap";
import type { AgingStepDto, AwardDto, MonthStartDto, RecapDto, SpecialAwardDto, StandingDto } from "../types";
import { useEscape } from "../keys";
import { useView } from "../view";
import { useCounted } from "../count";
import { specialPlaces, storyPages } from "../story";
import { FeedbackIconButton } from "./Feedback";
import { RecapStory } from "./RecapStory";

/** The owner of a row: its name from the row when the player list does not know them yet. */
export function ownerOf(owners: Owners, row: StandingDto): Owner {
  const o = owners.resolve(row.playerId);
  return o.isMe || o.name !== "?" ? o : { ...o, name: row.name };
}

/** The recap of [season] ("2026-11"): who I am in it (or that the month now is open), podium, my points, what ages next. */
export function Recap({
  season,
  owners,
  version,
  story = false,
  onStory,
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
  /** Its story plays, one screen at a time, before the overview shows. */
  story?: boolean;
  /** The story was told or skipped (false), or is to play again (true). */
  onStory: (play: boolean) => void;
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
  const me = owners.me ? owners.resolve(owners.me.id) : null;
  const pages = data ? storyPages(data) : [];
  const telling = story && pages.length > 0;
  // Its own Escape, not the stack's (app.tsx): from the story to the overview, from there away
  useEscape(telling ? () => onStory(false) : onClose);
  if (telling && data) {
    return (
      <RecapStory
        recap={data}
        pages={pages}
        owners={owners}
        title={s ? `${month} ${s.year}` : season}
        month={month}
        onDone={() => onStory(false)}
      />
    );
  }
  return (
    <div class="screen recap">
      {me ? (
        <span
          class="recap-glow"
          aria-hidden="true"
          style={{ background: `linear-gradient(${me.color.pastel}, transparent)` }}
        />
      ) : null}
      {/* The X stays in sight, the rest scrolls away with the title */}
      <div class="recap-close">
        <button class="map-icon" onClick={onClose} aria-label="Close">
          <Icon name="close" size={24} />
        </button>
      </div>
      <header class="recap-title">
        <h1 aria-label={`Season recap: ${month}`}>{month}</h1>
        <span>{s ? `${s.year}, final since ${formatFinalDay(seasonEndMs(s) + FINAL_AFTER_MS, now)}` : null}</span>
        <div class="recap-tools">
          <FeedbackIconButton />
          {pages.length ? (
            <button class="map-icon" onClick={() => onStory(true)} aria-label="Play the story">
              <Icon name="play" size={22} />
            </button>
          ) : null}
        </div>
      </header>
      <main class="recap-body">
        {data ? (
          <>
            {data.mine ? (
              <MyResult recap={data} mine={data.mine} owners={owners} month={month} />
            ) : (
              <Invite recap={data} month={month} now={now} onHowItWorks={onHowItWorks} />
            )}
            {data.podium.length ? <Podium rows={data.podium} owners={owners} /> : null}
            <Awards recap={data} owners={owners} now={now} onHow={onHowAwards} />
            {data.special ? <SpecialAward award={data.special} owners={owners} /> : null}
            {data.mine ? <MyPoints recap={data} mine={data.mine} owners={owners} /> : null}
            {data.nextAging ? (
              <section>
                <h2 class="recap-heading">Next for your land</h2>
                <AgingNote step={data.nextAging} now={now} onShow={onShowAging} />
              </section>
            ) : null}
            <div class="recap-actions">
              <button class="tint-button" onClick={() => onOpenStandings(data.season)}>
                Standings
              </button>
              {data.mine ? (
                <button class="big-button" onClick={onShowMyLand}>
                  Show my land
                </button>
              ) : (
                <button class="big-button" onClick={onImport}>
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
    <section class="podium" aria-label="Top three">
      {podiumColumns(rows).map((place, i) => {
        if (!place) return <div key={`empty-${i}`} class="podium-place" />;
        const r = place.row;
        const owner = ownerOf(owners, r);
        const first = r.rank === 1;
        return (
          <div key={r.playerId} class={`podium-place${first ? " podium-first" : ""}`}>
            {first ? (
              <span class="podium-crown">
                <Icon name="crown" size={26} />
              </span>
            ) : null}
            {/* The name under it says "You" already: my badge without the word */}
            <OwnerBadge owner={owner} size={first ? 68 : 52} label={false} />
            <span class="podium-name">{owner.name}</span>
            <span class="podium-points">{formatPoints(tenthsOf(r))}</span>
            <span
              class="podium-step"
              style={{
                background: `linear-gradient(${owner.color.pastel}, ${owner.color.pastel}55)`,
                height: `${place.step}px`,
              }}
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

/** The most colours a medal is split into; the names beside it say all its winners. */
const MAX_MEDAL_COLORS = 3;

/** An award's medal in its [winners]' colours, split when they share it; an award of mine ([won]) has a ring and ribbons. */
export function Medal({ kind, winners, won = false }: { kind: string; winners: Owner[][]; won?: boolean }) {
  const all = winners.flat().filter((o, i, list) => list.findIndex((x) => x.id === o.id) === i);
  const shown = all.slice(0, MAX_MEDAL_COLORS);
  const stops = shown.map(
    (o, i) => `${o.color.pastel} ${(i * 100) / shown.length}% ${((i + 1) * 100) / shown.length}%`,
  );
  const [left, right] = [shown[0]!.color.base, shown[shown.length - 1]!.color.base];
  return (
    <span class={won ? "medal medal-won" : "medal"} aria-hidden="true">
      {won ? (
        <svg class="medal-ribbons" width="48" height="33" viewBox="0 0 64 44">
          <path d="M12 0H32L24 42L15 33L3 37Z" fill={left} />
          <path d="M32 0H52L61 37L49 33L40 42Z" fill={right} />
        </svg>
      ) : null}
      <span
        class="medal-disc"
        style={{
          backgroundImage: `linear-gradient(135deg, ${stops.join(", ")})`,
          ...(won ? { borderColor: left } : {}),
        }}
      >
        <Icon name={`award_${kind}`} size={won ? 32 : 24} />
      </span>
    </span>
  );
}

/**
 * The awards (rules 42 to 44): first mine as cards on my colour, or my best place when I won none, then who won the
 * others, a row each. The (i) opens "How it works" at them. Nothing without any; an award of a newer server is left out.
 */
function Awards({ recap, owners, now, onHow }: { recap: RecapDto; owners: Owners; now: number; onHow: () => void }) {
  const awards = (recap.awards ?? [])
    .filter((a) => AWARDS[a.kind] && a.winners.length)
    .map((award) => ({ award, winners: awardWinners(award.winners, owners) }));
  if (!awards.length) return null;
  const mine = awards.filter((a) => a.winners.flat().some((o) => o.isMe));
  const rest = awards.filter((a) => !mine.includes(a));
  const best =
    !mine.length && recap.myBestAward
      ? myBestAward(
          recap.myBestAward,
          awards.map((a) => a.award),
          owners,
        )
      : null;
  const me = owners.me ? owners.resolve(owners.me.id) : null;
  const how = (
    <button class="recap-how" onClick={onHow} aria-label="How awards work">
      <span class="season-help" aria-hidden="true">
        ?
      </span>
    </button>
  );
  const first = me && (mine.length > 0 || best);
  return (
    <>
      {first ? (
        <section class="my-awards" style={{ "--mine": me.color.pastel }}>
          <div class="awards-header">
            <h2 class="recap-heading">
              {best ? "Your best place" : `You won ${mine.length} ${mine.length === 1 ? "award" : "awards"}`}
            </h2>
            {how}
          </div>
          {best ? (
            <div class="best-award">
              <div class="best-award-title">
                <Medal kind={best.kind} winners={best.winners} />
                <span class="award-text">
                  <strong>{best.title}</strong>
                  <span class="secondary small">{best.behind}</span>
                </span>
              </div>
              <AwardBar name={winnerNames(best.winners)} text={best.best} share={1} owner={best.winners[0]![0]!} />
              <AwardBar
                name={best.kind === "team" ? "Your team" : me.name}
                text={best.mine}
                share={best.share}
                owner={me}
              />
            </div>
          ) : (
            <ul>
              {mine.map((a) => (
                <MyAward key={a.award.kind} award={a.award} winners={a.winners} owners={owners} now={now} />
              ))}
            </ul>
          )}
        </section>
      ) : null}
      {rest.length ? (
        <section class="awards">
          <div class="awards-header">
            <h2 class="recap-heading">{!first ? "Awards" : best ? "Who won" : "Who won the rest"}</h2>
            {first ? null : how}
          </div>
          <ul>
            {rest.map(({ award, winners }) => (
              <li key={award.kind}>
                <Medal kind={award.kind} winners={winners} />
                <span class="award-text">
                  <span class="secondary small">{AWARDS[award.kind]!.title}</span>
                  <strong>{winnerNames(winners)}</strong>
                </span>
                <strong class="award-value">{awardAmountText(award.kind, award.value)}</strong>
              </li>
            ))}
          </ul>
        </section>
      ) : null}
    </>
  );
}

/** The award given by hand: a card in its winner's colour with what it is for, who won it and the runners-up. */
function SpecialAward({ award, owners }: { award: SpecialAwardDto; owners: Owners }) {
  const [winner, ...runnersUp] = specialPlaces(award, owners);
  return (
    <section class="my-awards" style={{ "--mine": winner!.color.pastel }}>
      <div class="awards-header">
        <h2 class="recap-heading">Special award</h2>
      </div>
      <ul>
        <li>
          <Medal kind="special" winners={[[winner!]]} won />
          <span class="award-text">
            <span class="special-title">{award.title}</span>
            <strong class="special-winner">{winner!.name}</strong>
            <span class="special-text">{award.text}</span>
            {runnersUp.length ? (
              <span class="secondary small">
                {runnersUp.length === 1 ? "Runner-up" : "Runners-up"}: {winnerNames(runnersUp.map((o) => [o]))}
              </span>
            ) : null}
          </span>
        </li>
      </ul>
    </section>
  );
}

/** An award I won: its medal, what won it large, its name and with whom or what for. */
function MyAward({
  award,
  winners,
  owners,
  now,
}: {
  award: AwardDto;
  winners: Owner[][];
  owners: Owners;
  now: number;
}) {
  const amount = awardAmount(award.kind, award.value);
  return (
    <li>
      <Medal kind={award.kind} winners={winners} won />
      <span class="award-text">
        <span class="my-award-value">
          {amount.value} <small>{amount.unit}</small>
        </span>
        <strong>{AWARDS[award.kind]!.title}</strong>
        <span class="secondary small">
          {myAwardDetail(award, winners, award.from ? owners.resolve(award.from) : null, now)}
        </span>
      </span>
    </li>
  );
}

/** A named value with a bar in [owner]'s colour, [share] of the longest. */
function AwardBar({ name, text, share, owner }: { name: string; text: string; share: number; owner: Owner }) {
  return (
    <div class="award-bar">
      <span class="award-bar-label">
        <span>{name}</span> <span>{text}</span>
      </span>
      <span class="award-bar-track" aria-hidden="true">
        <span style={{ width: `${share * 100}%`, background: owner.color.base }} />
      </span>
    </div>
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
      <section>
        {/* Read out as the whole value at once */}
        <h2 class="recap-heading" aria-label={`Where your ${formatPoints(tenths)} came from`}>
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
        <div class="recap-tile">
          <strong>{runs}</strong>
          <span class="secondary small">{runsLabel(runs)}</span>
        </div>
        <div class="recap-tile">
          <strong>
            {formatHa(mine.areaM2)} <small>ha</small>
          </strong>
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
    <button class="recap-aging" onClick={() => onShow(step)}>
      {text}
      <Icon name="chevron_end" size={20} />
      <span class="sr-only">Show on the map</span>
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
