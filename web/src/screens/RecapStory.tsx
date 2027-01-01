// The recap's story: a final month one screen at a time (how it opened, an award each, the podium last), then its
// overview (Recap.tsx). The app tells the same (app ui/RecapStoryScreen.kt).
import type { CSSProperties } from "preact";
import { useEffect, useLayoutEffect, useRef, useState } from "preact/hooks";
import { Icon, OwnerBadge } from "../components";
import { countedAt } from "../count";
import { formatPoints } from "../format";
import type { Owner, Owners } from "../owners";
import { PLAYER_COLORS } from "../palette";
import {
  AWARDS,
  awardAmount,
  awardAmountText,
  awardWinners,
  podiumColumns,
  recapHeadline,
  tenthsOf,
  winnerNames,
} from "../recap";
import {
  circleText,
  easeOut,
  elsewhereText,
  MINE_MS,
  openingNumbers,
  overshoot,
  placeMs,
  progress,
  REVEAL_MS,
  specialMine,
  specialPlaces,
  STILL_MS,
  storyMine,
  storyPlaces,
  storyWinner,
  TOLD_MS,
  type StoryPage,
} from "../story";
import { drawAward, drawConfetti, drawOpening } from "../storyDraw";
import type { AwardDto, RecapDto, SeasonOpeningDto, SpecialAwardDto, StandingDto } from "../types";
import { FeedbackIconButton } from "./Feedback";
import { Medal, ownerOf } from "./Recap";

const reducedMotion = () => typeof matchMedia === "function" && matchMedia("(prefers-reduced-motion: reduce)").matches;

/**
 * The time of page [page] in ms, up to [STILL_MS]; at its end at once with reduced motion and for a page gone back to
 * ([told]). [tell] skips to all told.
 */
function useStoryClock(page: number, told: boolean): { t: number; tell: () => void } {
  const still = told || reducedMotion();
  const from = still ? STILL_MS : 0;
  const [clock, setClock] = useState({ page, t: from });
  const start = useRef(0);
  useEffect(() => {
    if (still) {
      // The clock is this page's from here on, so the next one starts anew when turned to again
      setClock({ page, t: STILL_MS });
      return;
    }
    start.current = performance.now();
    let frame = 0;
    const step = () => {
      const t = Math.min(STILL_MS, performance.now() - start.current);
      setClock({ page, t });
      if (t < STILL_MS) frame = requestAnimationFrame(step);
    };
    frame = requestAnimationFrame(step);
    return () => cancelAnimationFrame(frame);
  }, [page]);
  return {
    // A page just turned to starts anew, not where the last one stood
    t: clock.page === page ? clock.t : from,
    tell: () => {
      start.current = Math.min(start.current, performance.now() - TOLD_MS);
      setClock({ page, t: Math.max(clock.page === page ? clock.t : from, TOLD_MS) });
    },
  };
}

/** A canvas as large as its box, drawn by [draw] in CSS pixels on every render. */
function Picture({
  draw,
  class: name,
}: {
  draw: (c: CanvasRenderingContext2D, w: number, h: number) => void;
  class: string;
}) {
  const ref = useRef<HTMLCanvasElement>(null);
  const [size, setSize] = useState({ w: 0, h: 0 });
  useLayoutEffect(() => {
    const el = ref.current!;
    const measure = () => setSize({ w: el.clientWidth, h: el.clientHeight });
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(el);
    return () => observer.disconnect();
  }, []);
  useLayoutEffect(() => {
    const el = ref.current!;
    const c = el.getContext("2d");
    if (!c || !size.w || !size.h) return;
    const k = Math.min(3, window.devicePixelRatio || 1);
    const [w, h] = [Math.round(size.w * k), Math.round(size.h * k)];
    if (el.width !== w || el.height !== h) {
      el.width = w;
      el.height = h;
    }
    c.setTransform(k, 0, 0, k, 0, 0);
    c.clearRect(0, 0, size.w, size.h);
    draw(c, size.w, size.h);
  });
  return <canvas ref={ref} class={name} aria-hidden="true" />;
}

/** Comes up into its place from [start] on. */
function rise(t: number, start: number): CSSProperties {
  const f = easeOut(progress(t, start, 350));
  return { opacity: f, transform: f < 1 ? `translateY(${(1 - f) * 18}px)` : undefined };
}

export function RecapStory({
  recap,
  pages,
  owners,
  title,
  month,
  onDone,
}: {
  recap: RecapDto;
  pages: StoryPage[];
  owners: Owners;
  /** "December 2026" */
  title: string;
  month: string;
  /** Told to its end or skipped: the overview shows. */
  onDone: () => void;
}) {
  // A page gone back to was told before: it shows complete
  const [turned, setTurned] = useState({ to: 0, back: false });
  const index = Math.min(turned.to, pages.length - 1);
  const page = pages[index]!;
  const { t, tell } = useStoryClock(index, turned.back);
  const box = useRef<HTMLDivElement>(null);
  const last = index === pages.length - 1;
  const next = () => (last ? onDone() : setTurned({ to: index + 1, back: false }));
  const previous = () => index > 0 && setTurned({ to: index - 1, back: true });
  // A tap while the page still builds up shows all of it, the next one goes on
  const forward = () => (t < TOLD_MS ? tell() : next());
  // Each page is read out from its top, and the arrow keys work at once
  useEffect(() => box.current?.focus(), [index]);

  const heroes = heroesOf(page, recap, owners);
  const me = mineOf(page, recap, owners, month);
  const circles = page.kind === "award" ? circleText(page.award) : null;
  const mine = heroes.some((o) => o.isMe);
  const reveal = t >= REVEAL_MS && heroes.length > 0;
  useEffect(() => {
    if (!reveal || !mine || turned.back || reducedMotion()) return;
    navigator.vibrate?.([40, 60, 90]);
  }, [reveal, mine, index]);
  const wash = heroes.length ? easeOut(progress(t, REVEAL_MS, 650)) : 0;
  const colors = mine
    ? PLAYER_COLORS.map((c) => c.base)
    : heroes.flatMap((o) => [o.color.base, o.color.pastel, "#FFFFFF"]);

  return (
    <div
      ref={box}
      class="screen story"
      role="group"
      aria-label={`Season recap, ${index + 1} of ${pages.length}`}
      tabIndex={-1}
      onKeyDown={(e) => {
        // Not the browser's Alt+Left, and a key held down turns one page
        if (e.altKey || e.ctrlKey || e.metaKey || e.repeat) return;
        if (e.key === "ArrowRight") forward();
        else if (e.key === "ArrowLeft") previous();
      }}
      onClick={(e) => {
        // Nor beside the buttons: a second tap on Previous lands in its empty room on the first page
        if ((e.target as Element).closest("button, .story-turn")) return;
        forward();
      }}
    >
      {/* The winner's colour fills the page from the picture outwards */}
      <span
        class="story-wash"
        aria-hidden="true"
        style={{
          backgroundColor: heroes[0]?.color.pastel,
          clipPath: `circle(${wash * 120}% at 50% 38%)`,
        }}
      />
      <header class="story-header">
        <span class="story-steps" aria-hidden="true">
          {pages.map((_, i) => (
            <span key={i}>
              <span style={{ width: `${i < index ? 100 : i > index ? 0 : progress(t, 0, TOLD_MS) * 100}%` }} />
            </span>
          ))}
        </span>
        <FeedbackIconButton />
        <button class="text-button story-skip" onClick={onDone}>
          Skip
        </button>
      </header>
      <main class="story-body" key={index}>
        {page.kind === "opening" ? (
          <Opening opening={page.opening} owners={owners} title={title} month={month} t={t} />
        ) : page.kind === "award" ? (
          <AwardPage award={page.award} owners={owners} t={t} />
        ) : page.kind === "special" ? (
          <SpecialPage award={page.award} owners={owners} t={t} />
        ) : (
          <PodiumPage recap={recap} owners={owners} title={title} month={month} t={t} />
        )}
      </main>
      {/* How I did stays in view above the buttons, however much a short screen scrolls */}
      <footer class="story-footer">
        {me ? (
          <p class="card story-me" style={rise(t, MINE_MS)}>
            <strong>{me.title}</strong>
            {me.sub ? <span class="secondary">{me.sub}</span> : null}
            {circles ? <span class="secondary">{circles}</span> : null}
          </p>
        ) : null}
        <div class="story-turn">
          {index > 0 ? (
            <button class="story-previous" onClick={previous} aria-label="Previous">
              <Icon name="chevron_end" size={24} />
            </button>
          ) : (
            <span class="story-previous" aria-hidden="true" />
          )}
          <button class="big-button" onClick={next}>
            {last ? "See the overview" : "Next"}
          </button>
        </div>
      </footer>
      {heroes.length ? (
        <Picture class="story-confetti" draw={(c, w, h) => drawConfetti(c, w, h, t, colors, mine ? 150 : 70)} />
      ) : null}
    </div>
  );
}

/** How I did on a page: in its award, or in the season on the podium's; null on the opening. */
function mineOf(page: StoryPage, recap: RecapDto, owners: Owners, month: string) {
  if (page.kind === "award") return storyMine(page.award, owners);
  if (page.kind === "special") return specialMine(page.award, owners);
  if (page.kind === "podium" && recap.mine)
    return recapHeadline(recap.mine, recap.podium, recap.scorers ?? 0, month, (r) => ownerOf(owners, r).name);
  return null;
}

/** Who a page is about: the award's winners, or first on the podium. */
function heroesOf(page: StoryPage, recap: RecapDto, owners: Owners): Owner[] {
  if (page.kind === "award") return awardWinners(page.award.winners, owners).flat();
  if (page.kind === "special") return [owners.resolve(page.award.winner)];
  if (page.kind === "podium") return recap.podium.filter((r) => r.rank === 1).map((r) => ownerOf(owners, r));
  return [];
}

function Opening({
  opening,
  owners,
  title,
  month,
  t,
}: {
  opening: SeasonOpeningDto;
  owners: Owners;
  title: string;
  month: string;
  t: number;
}) {
  const elsewhere = elsewhereText(opening);
  return (
    <>
      <div class="story-title" style={rise(t, 0)}>
        <span class="secondary">Season recap</span>
        <h1 class="story-month" aria-label={title}>
          {month}
        </h1>
      </div>
      <Picture
        class="story-land"
        draw={(c, w, h) => drawOpening(c, w, h, t, opening.sketch, (id) => owners.resolve(id))}
      />
      <dl class="story-numbers">
        {openingNumbers(opening).map((n, i) => (
          <div key={n.label} style={rise(t, 300 + i * 150)}>
            <dt>{n.label}</dt>
            <dd aria-label={n.text(n.value)}>{n.text(n.value * easeOut(progress(t, 300, 2000)))}</dd>
          </div>
        ))}
      </dl>
      {elsewhere ? (
        <span class="secondary" style={rise(t, 2200)}>
          {elsewhere}
        </span>
      ) : null}
    </>
  );
}

function AwardPage({ award, owners, t }: { award: AwardDto; owners: Owners; t: number }) {
  const known = AWARDS[award.kind]!;
  const winners = awardWinners(award.winners, owners);
  const places = storyPlaces(award, owners);
  const drop = overshoot(progress(t, 0, 450));
  const scene = {
    kind: award.kind,
    winners: winners.flat(),
    from: award.from ? owners.resolve(award.from) : null,
    sketch: award.sketch ?? null,
  };
  const shown = t >= REVEAL_MS;
  const amount = awardAmount(award.kind, award.value);
  return (
    <>
      <div class="story-award">
        <span style={{ transform: `scale(${drop})` }}>
          <StoryMedal kind={award.kind} winners={winners} shown={shown} />
        </span>
        <div class="story-title">
          <h1 style={rise(t, 100)}>{known.title}</h1>
          <span style={rise(t, 200)}>{known.help}</span>
        </div>
      </div>
      <Picture class="story-picture" draw={(c, w, h) => drawAward(c, w, h, t, scene)} />
      <div class="story-winner" style={rise(t, REVEAL_MS)}>
        <strong>
          {storyWinner(winners)}
          {winners.length > 1 ? " it" : ""}
        </strong>
        <span class="story-amount">
          {amount.value} <small>{amount.unit}</small>
        </span>
      </div>
      <ol class="card story-places">
        {places.map((p, i) => {
          const at = placeMs(i, p.rank);
          const f = easeOut(progress(t, at, 600));
          return (
            <li key={p.owners.map((o) => o.id).join("+")} class={p.isMine ? "story-mine" : ""} style={rise(t, at)}>
              <span
                class="story-rank"
                // On two colours at once no digit reads: a pair's stands on the plain ground
                style={
                  p.owners.length > 1
                    ? { background: "var(--ground)", color: "var(--ink)" }
                    : { background: barFill(p.owners), color: p.owners[0]!.color.badgeText }
                }
              >
                {p.rank}
              </span>
              <span class="grow">
                <span class="award-bar-label">
                  <span>{winnerNames([p.owners])}</span>
                  <span aria-label={p.amount}>{awardAmountText(award.kind, countedValue(award.kind, p.value, f))}</span>
                </span>
                <span class="award-bar-track" aria-hidden="true">
                  <span style={{ width: `${p.share * f * 100}%`, background: barFill(p.owners, true) }} />
                </span>
              </span>
            </li>
          );
        })}
      </ol>
    </>
  );
}

/**
 * The award given by hand: its medal, its winner's badge (a question mark until they show), who won it, and the places
 * when there are runners-up. Nothing was measured, so there are no values.
 */
function SpecialPage({ award, owners, t }: { award: SpecialAwardDto; owners: Owners; t: number }) {
  const places = specialPlaces(award, owners);
  const winner = places[0]!;
  const shown = t >= REVEAL_MS;
  return (
    <>
      <div class="story-award">
        <span style={{ transform: `scale(${overshoot(progress(t, 0, 450))})` }}>
          <StoryMedal kind="special" winners={[[winner]]} shown={shown} />
        </span>
        <div class="story-title">
          <h1 style={rise(t, 100)}>{award.title}</h1>
          <span style={rise(t, 200)}>{award.text}</span>
        </div>
      </div>
      <div class="story-picture story-special" aria-hidden="true">
        {shown ? (
          <span style={{ transform: `scale(${overshoot(progress(t, REVEAL_MS, 450))})` }}>
            <Icon name="crown" size={30} />
            <OwnerBadge owner={winner} size={96} label={false} />
          </span>
        ) : (
          <span style={rise(t, 300)}>
            <span class="story-unknown">?</span>
          </span>
        )}
      </div>
      <div class="story-winner" style={rise(t, REVEAL_MS)}>
        <strong>{storyWinner([[winner]])}</strong>
      </div>
      {places.length > 1 ? (
        <ol class="card story-places">
          {places.map((o, i) => (
            <li key={o.id} class={o.isMe ? "story-mine" : ""} style={rise(t, placeMs(i, i + 1))}>
              <span class="story-rank" style={{ background: o.color.base, color: o.color.badgeText }}>
                {i + 1}
              </span>
              <span class="grow award-bar-label">
                <span>{o.name}</span>
              </span>
            </li>
          ))}
        </ol>
      ) : null}
    </>
  );
}

/** The medal, grey with the award's icon until its winner is [shown]. */
function StoryMedal({ kind, winners, shown }: { kind: string; winners: Owner[][]; shown: boolean }) {
  if (shown) return <Medal kind={kind} winners={winners} won />;
  return (
    <span class="medal medal-won" aria-hidden="true">
      <span class="medal-disc story-medal-hidden">
        <Icon name={`award_${kind}`} size={32} />
      </span>
    </span>
  );
}

/** [value] on its way ([f] of it): whole days for the landmark keeper. */
function countedValue(kind: string, value: number, f: number): number {
  return kind === "landmarks" ? Math.round(value * f) : value * f;
}

/** The colours of [owners] side by side; a [soft] bar of one player starts in their pastel. */
function barFill(owners: Owner[], soft = false): string {
  const [first, second] = owners;
  if (!second) return soft ? `linear-gradient(90deg, ${first!.color.pastel}, ${first!.color.base})` : first!.color.base;
  return `linear-gradient(90deg, ${first!.color.base} 50%, ${second.color.base} 50%)`;
}

/** When a podium's step for [row] rises: third, second, then the winner. */
const stepMs = (row: StandingDto) => placeMs(Math.min(row.rank, 3) - 1, row.rank);

function PodiumPage({
  recap,
  owners,
  title,
  month,
  t,
}: {
  recap: RecapDto;
  owners: Owners;
  title: string;
  month: string;
  t: number;
}) {
  const firsts = recap.podium.filter((r) => r.rank === 1).map((r) => [ownerOf(owners, r)]);
  return (
    <>
      <div class="story-title" style={rise(t, 0)}>
        <span>{title}</span>
        <h1>{t < REVEAL_MS ? "And the winner is…" : `${storyWinner(firsts)} ${month}`}</h1>
      </div>
      <section class="podium story-podium" aria-label="Top three">
        {podiumColumns(recap.podium).map((place, i) => {
          if (!place) return <div key={`empty-${i}`} class="podium-place" />;
          const r = place.row;
          const owner = ownerOf(owners, r);
          const first = r.rank === 1;
          const at = stepMs(r);
          const up = easeOut(progress(t, at, 500));
          const crown = progress(t, at + 350, 450);
          return (
            <div key={r.playerId} class={`podium-place${first ? " podium-first" : ""}`}>
              <div class="story-stand" style={{ opacity: progress(t, at, 200) }}>
                {first ? (
                  <span
                    class="podium-crown"
                    style={{ opacity: crown, transform: `translateY(${(overshoot(crown) - 1) * 40}px)` }}
                  >
                    <Icon name="crown" size={30} />
                  </span>
                ) : null}
                <OwnerBadge owner={owner} size={first ? 72 : 54} label={false} />
                <span class="podium-name">{owner.name}</span>
                <span class="podium-points" aria-label={formatPoints(tenthsOf(r))}>
                  {formatPoints(countedAt(0, tenthsOf(r), progress(t, at, 700)))}
                </span>
              </div>
              <span
                class="podium-step"
                style={{
                  // On the winner's own colour theirs would not show
                  background: first ? "rgba(255, 255, 255, 0.72)" : owner.color.pastel,
                  height: `calc(${place.step * up}px * var(--step))`,
                }}
                aria-label={`Rank ${r.rank}`}
              >
                {r.rank}
              </span>
            </div>
          );
        })}
      </section>
    </>
  );
}
