// History over the map (the app's HistoryScreen): the date shown, "Back to now" ("Close" at now), Play (one day per
// second), the previous and next change and the time slider over all seasons with month marks and a bar per claim.
// The map shows the world of that moment (land, badges, landmarks, standings) from `/view/history/at`. Recent runs
// lists every run that claimed land, newest first: a sheet over the map on a phone, the panel beside it on a wide
// window; a run picked moves the slider and the map to it.
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from "preact/hooks";
import { api, paths } from "../api";
import { Icon, MapPanel } from "../components";
import {
  formatClock,
  formatDay,
  formatShortDay,
  formatWeekday,
  formatHa,
  formatRunTime,
  formatSeason,
  joinNames,
  parseSeason,
  seasonKey,
  seasonOf,
} from "../format";
import { useEscape } from "../keys";
import {
  changeAfter,
  changeBefore,
  claimReached,
  floorMinute,
  indexAt,
  nearestClaimTime,
  PLAY_FRAME_MS,
  PLAY_STEP_MS,
  playStep,
  skyline,
  type SkylineRun,
} from "../historyMath";
import { boundsOf, outerPoints } from "../map/features";
import type { Owner, Owners } from "../owners";
import { DANGER, INK } from "../palette";
import type { HistoryDto, HistoryFrameDto, RecentRunDto } from "../types";
import { useView } from "../view";
import type { MapContext } from "./mapContext";

/** The thumb's half width at both ends of the track; letting go this close to a claim lands on it. */
const THUMB_R = 11;
const SNAP_PX = 8;
const MONTH_LABEL_ROOM = 28;
/**
 * A run's bar stands on the track, BAR_W wide and as tall as its land, up to BAR_MAX_H for the largest; land taken from
 * me is a red mark LOSS_W wide above it. Bars keep BAR_GAP apart. Runs after the time shown are pale.
 */
const BAR_W = 5;
const BAR_MIN_H = 6;
const BAR_MAX_H = 42;
const LOSS_W = 10;
const LOSS_H = 6.5;
const BAR_GAP = 7;
const AHEAD_ALPHA = 0.28;
const TRACK_Y = 62;
const TRACK_H = 6;
const SLIDER_H = 92;
const AVERAGE_MONTH_MS = 30.44 * 24 * 60 * 60 * 1000;
/** Steps whose claim frames are asked for ahead while Play runs. */
const PREFETCH = 5;
/** While a drag goes on, frames are asked for at most this often; the claim reached is outlined at most this often. */
const DRAG_GAP_MS = 150;
const OUTLINE_GAP_MS = 300;
const MAX_FRAMES = 60;
/** The standings of a time between claims are asked for once it rests this long, or once a second while playing. */
const TIMED_REST_MS = 250;
const TIMED_PLAY_GAP_MS = 1000;
const DAY_MS = 24 * 60 * 60 * 1000;

const SHORT_MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];

/** A run picked in Recent runs: its first claim [seq]; [n] counts the picks, so picking it again moves there again. */
export interface RunPick {
  seq: number;
  n: number;
}

export function HistoryPanel({
  ctx,
  onFrame,
  onClose,
  onOpenRuns,
  pick,
}: {
  ctx: MapContext;
  /** The world of the moment shown, for the map and the strip. */
  onFrame: (frame: HistoryFrameDto | null) => void;
  onClose: () => void;
  /** The button to Recent runs. */
  onOpenRuns: () => void;
  /** The run last picked in Recent runs: the slider and the map move to it. */
  pick: RunPick | null;
}) {
  const { world } = ctx;
  const { data: history, error } = useView<HistoryDto>(paths.history(), world.version);
  const [nowMs, setNowMs] = useState(() => floorMinute(Date.now()));
  const marks = history?.marks ?? [];
  const startMs = history?.startMs ?? 0;
  const endMs = Math.max(nowMs, history?.lastMs ?? 0);
  const [atMs, setAtMs] = useState<number | null>(null);
  const at = atMs ?? endMs;
  const [playing, setPlaying] = useState(false);
  const latest = useRef({ at, endMs, marks, playing });
  latest.current = { at, endMs, marks, playing };

  // Under a run's detail, Play waits
  useEffect(() => {
    if (!ctx.active) setPlaying(false);
  }, [ctx.active]);

  // The clock moves on while history is open
  useEffect(() => {
    const t = setInterval(() => setNowMs(floorMinute(Date.now())), 30_000);
    return () => clearInterval(t);
  }, []);

  // The land of a moment is the frame after its last claim: asked once per seq (the latest asked for shows, an older
  // answer never replaces a newer one). The standings and landmark holders move on between claims; those are asked
  // for the time itself only once the time rests, and at most once a second while Play runs.
  const frames = useRef(new Map<number, Promise<HistoryFrameDto>>());
  const asked = useRef(0);
  const shown = useRef(0);
  const current = useRef<HistoryFrameDto | null>(null);
  const timed = useRef<HistoryFrameDto | null>(null);
  const timedAsked = useRef(0);
  const timedAt = useRef(0);
  const timedTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const lastAt = (t: number) => {
    const m = latest.current.marks;
    const i = indexAt(m, t);
    return i > 0 ? m[i - 1]! : null;
  };
  const frameOf = (seq: number) => {
    let p = frames.current.get(seq);
    if (!p) {
      p = api.historyAt(seq);
      p.catch(() => frames.current.delete(seq));
      frames.current.set(seq, p);
      while (frames.current.size > MAX_FRAMES) frames.current.delete(frames.current.keys().next().value!);
    }
    return p;
  };
  const publish = (f: HistoryFrameDto) => {
    current.current = f;
    onFrame(f);
  };
  const askTimed = (t: number, seq: number) => {
    if (timedTimer.current) clearTimeout(timedTimer.current);
    timedTimer.current = null;
    const mark = lastAt(t);
    // At a claim (or before the first) the claim's frame is the moment itself
    if (!mark || floorMinute(mark.ms) === t) return;
    const wait = latest.current.playing ? TIMED_PLAY_GAP_MS - (performance.now() - timedAt.current) : TIMED_REST_MS;
    timedTimer.current = setTimeout(
      () => {
        timedTimer.current = null;
        timedAt.current = performance.now();
        const n = ++timedAsked.current;
        api.historyAt(seq, t).then(
          (f) => {
            if (n !== timedAsked.current) return;
            timed.current = f;
            const cur = current.current;
            if (cur && cur.seq === f.seq) publish({ ...cur, standings: f.standings, holders: f.holders });
          },
          () => undefined,
        );
      },
      Math.max(0, wait),
    );
  };
  const show = (t: number) => {
    const seq = lastAt(t)?.seq ?? 0;
    const n = ++asked.current;
    frameOf(seq).then(
      (f) => {
        if (n <= shown.current) return;
        shown.current = n;
        // Until the time's own standings come, those last had for this claim stand in
        const known = timed.current?.seq === seq ? timed.current : f;
        publish({ ...f, atMs: t, standings: known.standings, holders: known.holders });
      },
      () => undefined,
    );
    askTimed(t, seq);
  };
  useEffect(
    () => () => {
      if (timedTimer.current) clearTimeout(timedTimer.current);
    },
    [],
  );

  // The claim reached by a move, outlined on the map in its claimer's colour for a moment
  const lastOutline = useRef(0);
  const outline = (from: number, to: number, throttle: boolean) => {
    const i = claimReached(marks, from, to);
    if (i === null) return;
    const now = performance.now();
    if (throttle && now - lastOutline.current < OUTLINE_GAP_MS) return;
    lastOutline.current = now;
    const mark = marks[i]!;
    const color = world.owners.resolve(mark.playerId).color.base;
    api.claim(mark.seq).then(
      (c) => c && c.coordinates.length && ctx.flash(c.coordinates, color),
      () => undefined,
    );
  };

  // The frame of the time shown, whenever it changes
  useEffect(() => {
    if (history) show(at);
  }, [history, at]);
  useEffect(() => () => onFrame(null), []);

  // Play: a step every 100 ms to now, asking for the next frames ahead
  useEffect(() => {
    if (!playing) return;
    const timer = setInterval(() => {
      const { at: from, endMs: end } = latest.current;
      const to = playStep(from, end);
      for (let k = 1; k <= PREFETCH; k++)
        void frameOf(lastAt(Math.min(to + k * PLAY_STEP_MS, floorMinute(end)))?.seq ?? 0).catch(() => 0);
      outline(from, to, true);
      setAtMs(to);
      if (to >= floorMinute(end)) setPlaying(false);
    }, PLAY_FRAME_MS);
    return () => clearInterval(timer);
  }, [playing]);

  // Counts the moves the player makes: the answer to an older pick moves nothing any more
  const moves = useRef(0);
  const moveTo = (t: number, throttle = false) => {
    moves.current++;
    const to = Math.min(endMs, Math.max(startMs, floorMinute(t)));
    outline(at, to, throttle);
    setAtMs(to);
  };
  const stopAnd = (f: () => void) => {
    setPlaying(false);
    f();
  };
  const togglePlay = () => {
    if (playing) return setPlaying(false);
    moves.current++;
    if (at >= floorMinute(endMs)) setAtMs(startMs);
    setPlaying(true);
  };
  // A run picked in Recent runs: to the minute its claim shows from, that claim outlined and framed
  useEffect(() => {
    if (!pick || !history) return;
    const mark = history.marks.find((m) => m.seq === pick.seq);
    if (!mark) return;
    setPlaying(false);
    setAtMs(Math.min(endMs, Math.max(startMs, floorMinute(mark.ms))));
    const color = world.owners.resolve(mark.playerId).color.base;
    lastOutline.current = performance.now();
    // An answer after another move or pick, or after history closed, moves nothing
    const move = ++moves.current;
    api.claim(mark.seq).then(
      (c) => {
        if (move !== moves.current || !c?.coordinates.length) return;
        ctx.fit(boundsOf(outerPoints(c.coordinates)));
        ctx.flash(c.coordinates, color);
      },
      () => undefined,
    );
    return () => {
      moves.current++;
    };
  }, [pick?.n]);

  const atNow = at >= floorMinute(endMs);
  const before = changeBefore(marks, at);
  const after = changeAfter(marks, at);

  if (!history || !marks.length) {
    return (
      <div class="card history-panel">
        <div class="card-head">
          <strong class="card-title">History</strong>
          <button class="icon-button" onClick={onClose} aria-label="Close">
            <Icon name="close" size={22} />
          </button>
        </div>
        <p class="secondary">
          {!history ? (error ? "History could not be loaded." : "Loading…") : "No land was claimed yet."}
        </p>
      </div>
    );
  }

  return (
    <div class="card history-panel" role="region" aria-label="History">
      <span class="history-date">
        <strong class="history-day">{formatShortDay(at)}</strong>
        <span class="history-clock">
          {formatWeekday(at)}, {formatClock(at)}
        </span>
      </span>
      <button
        class="history-now"
        onClick={() => (atNow ? onClose() : stopAnd(() => moveTo(endMs)))}
        aria-label={atNow ? "Close" : "Back to now"}
      >
        {atNow ? "Close" : "Now"}
      </button>
      <Slider
        history={history}
        owners={world.owners}
        startMs={startMs}
        endMs={endMs}
        atMs={at}
        onScrub={(t) => stopAnd(() => moveTo(t, true))}
        onScrubEnd={(t, tolerance) => stopAnd(() => moveTo(nearestClaimTime(marks, t, tolerance) ?? t))}
        throttleMs={DRAG_GAP_MS}
      />
      <div class="history-steps">
        <button
          class="icon-button"
          disabled={before === null}
          onClick={() => before !== null && stopAnd(() => moveTo(before))}
          aria-label="Previous change"
        >
          <Icon name="skip_previous" size={26} />
        </button>
        <button class="play-button" onClick={togglePlay} aria-label={playing ? "Pause" : "Play"}>
          <Icon name={playing ? "pause" : "play"} size={26} />
        </button>
        <button
          class="icon-button"
          disabled={after === null}
          onClick={() => after !== null && stopAnd(() => moveTo(after))}
          aria-label="Next change"
        >
          <Icon name="skip_next" size={26} />
        </button>
      </div>
      <button class="icon-button history-runs" onClick={onOpenRuns} aria-label="Recent runs">
        <Icon name="list" size={24} />
      </button>
    </div>
  );
}

/**
 * Recent runs: every run that claimed land, newest first under a heading per month, a row each in its claimer's colour
 * (a bar, with the slider's red mark when it took land from me) with who ran it, when, from whom and its land. On a wide window
 * ([wide]) the panel beside the map, and a pick keeps it open; else a sheet over the map that a pick closes. Escape,
 * the X or a click beside the sheet closes it.
 */
export function RecentRuns({
  ctx,
  wide,
  atMs,
  onPick,
  onClose,
}: {
  ctx: MapContext;
  wide: boolean;
  /** The time the map shows: the last run until then is marked. */
  atMs?: number;
  onPick: (seq: number) => void;
  onClose: () => void;
}) {
  const { world } = ctx;
  const { data: history, error } = useView<HistoryDto>(paths.history(), world.version);
  useEscape(onClose);
  const runs = history?.runs ?? [];
  const shown = atMs == null ? undefined : runs.find((run) => floorMinute(run.ms) <= atMs)?.seq;
  const largest = Math.max(1, ...runs.map((run) => run.claimM2));
  // The list opens where the map stands
  const marked = useRef<HTMLLIElement>(null);
  useEffect(() => marked.current?.scrollIntoView?.({ block: "nearest" }), [!!history]);
  const months: { key: string; title: string; runs: RecentRunDto[] }[] = [];
  for (const run of runs) {
    const season = seasonOf(run.ms);
    const key = seasonKey(season);
    const last = months[months.length - 1];
    if (last?.key === key) last.runs.push(run);
    else months.push({ key, title: formatSeason(season), runs: [run] });
  }
  const body = !history ? (
    <p class="secondary">{error ? "Recent runs could not be loaded." : "Loading…"}</p>
  ) : !runs.length ? (
    <p class="secondary">No runs yet.</p>
  ) : (
    months.map((m) => (
      <section key={m.key} class="recent-month" aria-label={m.title}>
        <h3 class="recent-month-title">{m.title}</h3>
        <ul class="entries">
          {m.runs.map((run) => (
            <li key={run.seq} ref={run.seq === shown ? marked : undefined}>
              <RecentRunRow
                run={run}
                shown={run.seq === shown}
                share={run.claimM2 / largest}
                owners={world.owners}
                onClick={() => {
                  onPick(run.seq);
                  if (!wide) onClose();
                }}
              />
            </li>
          ))}
        </ul>
      </section>
    ))
  );
  if (wide) {
    return (
      <MapPanel wide label="Recent runs" head={<strong class="card-title">Recent runs</strong>} onClose={onClose}>
        {body}
      </MapPanel>
    );
  }
  return (
    <div class="sheet-backdrop" onClick={(e) => e.target === e.currentTarget && onClose()}>
      <div class="sheet recent-sheet" role="dialog" aria-label="Recent runs">
        <div class="card-head">
          <strong class="card-title grow">Recent runs</strong>
          <button class="icon-button" onClick={onClose} aria-label="Close">
            <Icon name="close" size={22} />
          </button>
        </div>
        <div>{body}</div>
      </div>
    </div>
  );
}

/**
 * A run of Recent runs: "Ann and Bob", "Dec 20, 08:10, from You, closed by hand", "+12.4 ha"; its bar in its runners'
 * colours, as tall as its [share] of the largest run's land.
 */
function RecentRunRow({
  run,
  shown,
  share,
  owners,
  onClick,
}: {
  run: RecentRunDto;
  shown: boolean;
  share: number;
  owners: Owners;
  onClick: () => void;
}) {
  // Me as "You" at the start, "you" in the middle of the line, as on the phone
  const runners = run.runners.map((id) => owners.resolve(id));
  const nameOf = (o: Owner, first: boolean) => (o.isMe && !first ? "you" : o.name);
  const from = (run.takenFrom ?? []).map((id) => nameOf(owners.resolve(id), false));
  const facts = [formatRunTime(run.ms)];
  if (from.length) facts.push(`from ${joinNames(from)}`);
  if (run.closedByHand) facts.push("closed by hand");
  const n = Math.max(1, runners.length);
  const stops = runners.map((o, i) => `${o.color.base} ${(i * 100) / n}% ${((i + 1) * 100) / n}%`);
  return (
    <button class={`entry-row${shown ? " entry-selected" : ""}`} aria-current={shown || undefined} onClick={onClick}>
      <span
        class="recent-bar"
        aria-hidden="true"
        style={{ height: `${10 + 30 * share}px`, background: `linear-gradient(${stops.join(", ") || INK})` }}
      />
      <span class="grow">
        <strong class="ellipsis">{joinNames(runners.map((o, i) => nameOf(o, i === 0)))}</strong>
        <span class="secondary small">{facts.join(", ")}</span>
      </span>
      {run.takesFromMe ? (
        <svg width={12} height={9} role="img" aria-label="Took land from you">
          <path d="M0,0h12l-6,8z" fill={DANGER} />
        </svg>
      ) : null}
      <strong class="entry-land">+{formatHa(run.claimM2)} ha</strong>
    </button>
  );
}

/**
 * The time slider: the track lightly filled to the time shown, a notch below it at each season start with month names
 * where they fit (the year at January), a bar per run as tall as the land it claimed, in its runners' colours (close
 * ones merged; pale after the time shown, a red mark above when it took land from me) and the thumb. A tap or a drag moves the time; letting go snaps to a claim nearby.
 */
function Slider({
  history,
  owners,
  startMs,
  endMs,
  atMs,
  onScrub,
  onScrubEnd,
  throttleMs,
}: {
  history: HistoryDto;
  owners: Owners;
  startMs: number;
  endMs: number;
  atMs: number;
  onScrub: (t: number) => void;
  onScrubEnd: (t: number, toleranceMs: number) => void;
  throttleMs: number;
}) {
  const box = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(0);
  useLayoutEffect(() => {
    const el = box.current;
    if (!el) return;
    const measure = () => setWidth(el.getBoundingClientRect().width);
    measure();
    const ro = new ResizeObserver(measure);
    ro.observe(el);
    return () => ro.disconnect();
  }, []);
  const track = Math.max(1, width - 2 * THUMB_R);
  const span = Math.max(1, endMs - startMs);
  const xOf = (t: number) => THUMB_R + (track * Math.min(span, Math.max(0, t - startMs))) / span;
  const timeAt = (clientX: number) => {
    const left = box.current?.getBoundingClientRect().left ?? 0;
    const f = Math.min(1, Math.max(0, (clientX - left - THUMB_R) / track));
    return startMs + span * f;
  };
  const tolerance = (span * SNAP_PX) / track;
  const bars = useMemo(() => {
    // An older server sends no runs: its claims, all of one height
    const runs: SkylineRun[] = history.runs?.length
      ? history.runs.map((r) => ({ ms: r.ms, m2: r.claimM2, runners: r.runners, takesFromMe: r.takesFromMe }))
      : history.marks.map((m) => ({ ms: m.ms, m2: 1, runners: [m.playerId], takesFromMe: m.takesFromMe }));
    runs.sort((a, b) => a.ms - b.ms);
    return skyline(runs, startMs, endMs, track, BAR_GAP);
  }, [history, startMs, endMs, track]);
  const tallest = Math.max(1, ...bars.map((b) => b.m2));
  const monthPx = track / (span / AVERAGE_MONTH_MS);

  const dragging = useRef(false);
  const lastScrub = useRef(0);
  const pending = useRef<ReturnType<typeof setTimeout> | null>(null);
  useEffect(
    () => () => {
      if (pending.current) clearTimeout(pending.current);
    },
    [],
  );
  const scrub = (t: number) => {
    if (pending.current) clearTimeout(pending.current);
    const wait = throttleMs - (performance.now() - lastScrub.current);
    if (wait <= 0) {
      lastScrub.current = performance.now();
      onScrub(t);
    } else {
      pending.current = setTimeout(() => {
        lastScrub.current = performance.now();
        onScrub(t);
      }, wait);
    }
  };
  const end = (t: number) => {
    if (pending.current) clearTimeout(pending.current);
    onScrubEnd(t, tolerance);
  };

  const fill = xOf(atMs);
  return (
    <div
      ref={box}
      class="history-slider"
      role="slider"
      tabIndex={0}
      aria-label="Time shown"
      aria-valuemin={startMs}
      aria-valuemax={endMs}
      aria-valuenow={atMs}
      aria-valuetext={`${formatDay(atMs)}, ${formatClock(atMs)}`}
      onPointerDown={(e) => {
        dragging.current = true;
        e.currentTarget.setPointerCapture(e.pointerId);
        scrub(timeAt(e.clientX));
      }}
      onPointerMove={(e) => dragging.current && scrub(timeAt(e.clientX))}
      onPointerUp={(e) => {
        if (!dragging.current) return;
        dragging.current = false;
        end(timeAt(e.clientX));
      }}
      onPointerCancel={() => (dragging.current = false)}
      onKeyDown={(e) => {
        const step = e.key === "ArrowLeft" ? -DAY_MS : e.key === "ArrowRight" ? DAY_MS : 0;
        if (step) onScrubEnd(atMs + step, 0);
        else if (e.key === "Home") onScrubEnd(startMs, 0);
        else if (e.key === "End") onScrubEnd(endMs, 0);
        else return;
        e.preventDefault();
      }}
    >
      {width > 0 ? (
        <svg width={width} height={SLIDER_H} aria-hidden="true">
          <rect x={THUMB_R} y={TRACK_Y - TRACK_H / 2} width={track} height={TRACK_H} rx={TRACK_H / 2} fill="#E3E9F3" />
          <rect
            x={THUMB_R}
            y={TRACK_Y - TRACK_H / 2}
            width={Math.max(0, fill - THUMB_R)}
            height={TRACK_H}
            rx={TRACK_H / 2}
            fill={owners.me ? owners.resolve(owners.me.id).color.pastel : "#A9BFFE"}
          />
          {history.seasons.map((s) => {
            const x = xOf(s.startMs);
            if (s.startMs < startMs || s.startMs > endMs) return null;
            const season = parseSeason(s.season);
            const label = !season
              ? null
              : season.month === 1
                ? String(season.year)
                : monthPx >= MONTH_LABEL_ROOM
                  ? SHORT_MONTHS[season.month - 1]
                  : null;
            const lx = Math.min(width - 14, Math.max(14, x));
            return (
              <g key={s.season}>
                <rect x={x - 0.75} y={TRACK_Y + TRACK_H / 2 + 2} width={1.5} height={5} fill="#55607A" />
                {label ? (
                  <text x={lx} y={SLIDER_H - 5} text-anchor="middle" class="slider-label">
                    {label}
                  </text>
                ) : null}
              </g>
            );
          })}
          {bars.map((b, i) => {
            const h = BAR_MIN_H + ((BAR_MAX_H - BAR_MIN_H) * b.m2) / tallest;
            const x = THUMB_R + b.x;
            const top = TRACK_Y - TRACK_H / 2 - 2 - h;
            const part = h / b.players.length;
            return (
              <g key={i} opacity={x <= fill + 1 ? 1 : AHEAD_ALPHA}>
                {b.players.map((id, k) => (
                  <rect
                    key={id}
                    x={x - BAR_W / 2}
                    y={top + k * part}
                    width={BAR_W}
                    height={part}
                    rx={b.players.length > 1 ? 0 : BAR_W / 2}
                    fill={owners.resolve(id).color.base}
                  />
                ))}
                {b.lost ? (
                  <path
                    d={`M${x - LOSS_W / 2},${top - LOSS_H - 2.5}h${LOSS_W}l${-LOSS_W / 2},${LOSS_H}Z`}
                    fill={DANGER}
                  />
                ) : null}
              </g>
            );
          })}
          <circle cx={fill} cy={TRACK_Y} r={THUMB_R + 4} fill="#1E40AF" fill-opacity={0.14} />
          <circle cx={fill} cy={TRACK_Y} r={THUMB_R} fill="#FFFFFF" />
          <circle cx={fill} cy={TRACK_Y} r={THUMB_R - 2} fill="none" stroke="#1E40AF" stroke-width={4} />
        </svg>
      ) : null}
    </div>
  );
}
