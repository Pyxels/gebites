// History over the map (the app's HistoryScreen): the date shown, "Back to now" ("Close" at now), Play (one day per
// second), the previous and next change and the time slider over all seasons with month marks and a dot per claim.
// The map shows the world of that moment (land, badges, landmarks, standings) from `/view/history/at`.
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from "preact/hooks";
import { api, paths } from "../api";
import { Icon } from "../components";
import { formatClock, formatDay, parseSeason } from "../format";
import {
  changeAfter,
  changeBefore,
  claimReached,
  floorMinute,
  indexAt,
  mergeChanges,
  nearestClaimTime,
  PLAY_FRAME_MS,
  PLAY_STEP_MS,
  playStep,
  type ChangeDot,
} from "../historyMath";
import type { Owners } from "../owners";
import { INK } from "../palette";
import type { HistoryDto, HistoryFrameDto } from "../types";
import { useView } from "../view";
import type { MapContext } from "./mapContext";

/** The thumb's half width at both ends of the track; letting go this close to a claim lands on it. */
const THUMB_R = 13;
const SNAP_PX = 8;
const MONTH_LABEL_ROOM = 28;
const DOT_R = 3;
const MERGED_DOT_R = 3.5;
const DOT_HALO = 1.25;
const DOT_GAP = (MERGED_DOT_R + DOT_HALO) * 2;
const TRACK_Y = 24;
const TRACK_H = 10;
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

export function HistoryPanel({
  ctx,
  onFrame,
  onClose,
}: {
  ctx: MapContext;
  /** The world of the moment shown, for the map and the strip. */
  onFrame: (frame: HistoryFrameDto | null) => void;
  onClose: () => void;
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

  const moveTo = (t: number, throttle = false) => {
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
    if (at >= floorMinute(endMs)) setAtMs(startMs);
    setPlaying(true);
  };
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
      <div class="history-head">
        <span class="grow">
          <strong class="history-day">{formatDay(at)}</strong>
          <span class="history-clock">{formatClock(at)}</span>
        </span>
        <button class="history-now" onClick={() => (atNow ? onClose() : stopAnd(() => moveTo(endMs)))}>
          {atNow ? <Icon name="close" size={16} /> : null}
          {atNow ? "Close" : "Back to now"}
        </button>
      </div>
      <div class="history-controls">
        <button class="play-button" onClick={togglePlay} aria-label={playing ? "Pause" : "Play"}>
          <Icon name={playing ? "pause" : "play"} size={22} />
        </button>
        <button
          class="step-button"
          disabled={before === null}
          onClick={() => before !== null && stopAnd(() => moveTo(before))}
          aria-label="Previous change"
        >
          <span>
            <Icon name="skip_previous" size={20} />
          </span>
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
        <button
          class="step-button"
          disabled={after === null}
          onClick={() => after !== null && stopAnd(() => moveTo(after))}
          aria-label="Next change"
        >
          <span>
            <Icon name="skip_next" size={20} />
          </span>
        </button>
      </div>
    </div>
  );
}

/**
 * The time slider: the track filled to the time shown, a tick at each season start with month names where they fit
 * (the year at January), a dot per claim in its claimer's colour (close ones merged, ink for several players, ringed
 * when it took land from me) and the thumb. A tap or a drag moves the time; letting go snaps to a claim nearby.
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
  const dots: ChangeDot[] = useMemo(
    () => mergeChanges(history.marks, startMs, endMs, track, DOT_GAP),
    [history.marks, startMs, endMs, track],
  );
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
        <svg width={width} height={56} aria-hidden="true">
          <rect x={THUMB_R} y={TRACK_Y - TRACK_H / 2} width={track} height={TRACK_H} rx={TRACK_H / 2} fill="#EEF3F8" />
          <rect
            x={THUMB_R}
            y={TRACK_Y - TRACK_H / 2}
            width={Math.max(0, fill - THUMB_R)}
            height={TRACK_H}
            rx={TRACK_H / 2}
            fill="#1E40AF"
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
                <rect x={x - 1} y={TRACK_Y - 7} width={2} height={14} fill="#55607A" />
                {label ? (
                  <text x={lx} y={TRACK_Y + THUMB_R + 14} text-anchor="middle" class="slider-label">
                    {label}
                  </text>
                ) : null}
              </g>
            );
          })}
          {dots.map((d, i) => {
            const r = d.count > 1 ? MERGED_DOT_R : DOT_R;
            const cx = THUMB_R + d.x;
            return (
              <g key={i}>
                <circle cx={cx} cy={TRACK_Y} r={r + DOT_HALO} fill="#FFFFFF" />
                <circle cx={cx} cy={TRACK_Y} r={r} fill={d.playerId ? owners.resolve(d.playerId).color.base : INK} />
                {d.ring ? (
                  <circle cx={cx} cy={TRACK_Y} r={r + DOT_HALO + 1.6} fill="none" stroke={INK} stroke-width={1.25} />
                ) : null}
              </g>
            );
          })}
          <circle cx={fill} cy={TRACK_Y + 2} r={THUMB_R} fill="rgba(27,36,64,0.12)" />
          <circle cx={fill} cy={TRACK_Y} r={THUMB_R} fill="#FFFFFF" />
          <circle cx={fill} cy={TRACK_Y} r={THUMB_R - 2} fill="none" stroke="#1E40AF" stroke-width={4} />
        </svg>
      ) : null}
    </div>
  );
}
