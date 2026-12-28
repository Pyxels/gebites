// The leaderboard's graph (the app's StandingsGraph) as SVG: one line per player in their colour, mine thicker (with
// more than 6 lines the others lighter), named at its end, over a few gridlines and the days of the month. Touching
// or dragging (hovering with a mouse) shows everyone's value at that time, most first.
import { useLayoutEffect, useRef, useState } from "preact/hooks";
import { formatDayClock, formatHa, formatPoints, formatPointsCompact, shownTenths } from "../format";
import { spreadLabels, valuesAt } from "../historyMath";
import type { Owners } from "../owners";
import type { SeasonGraphDto } from "../types";

const HEIGHT = 180;
const LINE_W = 2;
const MY_LINE_W = 3;
const CROWDED_LINES = 6;
const CROWDED_ALPHA = 0.45;
const NAME_MAX = 84;
const GAP = 6;
const LABEL_H = 16;
const AXIS_H = 14;
const DAY_SPACING = 28;
const DAY_STEPS = [1, 2, 7, 14];
const DAY_MS = 24 * 60 * 60 * 1000;
const MINUTE = 60_000;

/** A gridline's value: whole (compact from 10,000) for whole steps, else one decimal. */
function formatTick(value: number, step: number): string {
  if (step >= 1) {
    const whole = Math.round(value);
    return whole < 10_000 ? String(whole) : formatPointsCompact(whole);
  }
  return value.toFixed(1);
}

/** Rough text widths for the layout (Nunito at 11 to 12 px): no measuring pass needed. */
const textWidth = (s: string, px = 12) => Math.ceil(s.length * px * 0.56);

export function StandingsGraph({
  graph,
  owners,
  land,
}: {
  graph: SeasonGraphDto;
  owners: Owners;
  /** Land in hectares, in steps; else points. */
  land: boolean;
}) {
  const box = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(0);
  const [atMs, setAtMs] = useState<number | null>(null);
  useLayoutEffect(() => {
    const el = box.current;
    if (!el) return;
    const measure = () => setWidth(el.getBoundingClientRect().width);
    measure();
    const ro = new ResizeObserver(measure);
    ro.observe(el);
    return () => ro.disconnect();
  }, []);

  const { timesMs, lines, yTicks, dayStartsMs } = graph;
  const ok = timesMs.length >= 1 && yTicks.length >= 2 && lines.length > 0;
  const names = new Map(lines.map((l) => [l.playerId, owners.resolve(l.playerId).name]));
  const short = (s: string) =>
    textWidth(s) > NAME_MAX ? s.slice(0, Math.max(1, Math.floor(NAME_MAX / 6.7) - 1)) + "…" : s;
  const step = (yTicks[1] ?? 1) - (yTicks[0] ?? 0);
  const top = yTicks[yTicks.length - 1] || 1;
  const left = Math.max(...yTicks.map((t) => textWidth(formatTick(t, step), 11))) + GAP;
  const right =
    width - Math.min(NAME_MAX, Math.max(...lines.map((l) => textWidth(short(names.get(l.playerId)!))))) - GAP;
  const plotTop = LABEL_H / 2;
  const bottom = HEIGHT - AXIS_H - GAP / 2;
  const t0 = timesMs[0] ?? 0;
  const span = Math.max(1, (timesMs[timesMs.length - 1] ?? 0) - t0);
  const x = (t: number) => left + ((right - left) * (t - t0)) / span;
  const y = (v: number) => bottom - ((bottom - plotTop) * v) / top;
  const crowded = lines.length > CROWDED_LINES;
  const colorOf = (id: string) => owners.resolve(id).color.base;

  const timeAt = (clientX: number) => {
    const l = box.current?.getBoundingClientRect().left ?? 0;
    const f = Math.min(1, Math.max(0, (clientX - l - left) / Math.max(1, right - left)));
    const t = t0 + span * f;
    return t - (t % MINUTE);
  };

  const valueText = (v: number) => (land ? `${formatHa(v * 10_000)} ha` : `${formatPoints(shownTenths(v))} pts`);

  // Days of the month as far apart as they fit
  const dayPx = x(t0 + DAY_MS) - left;
  const dayStep = DAY_STEPS.find((s) => s * dayPx >= DAY_SPACING) ?? DAY_STEPS[DAY_STEPS.length - 1]!;
  const ends = lines.map((l) => y(l.values[l.values.length - 1] ?? 0));
  const placed = spreadLabels(ends, LABEL_H, plotTop, bottom);
  const order = lines
    .map((_, i) => i)
    .sort((a, b) => Number(owners.resolve(lines[a]!.playerId).isMe) - Number(owners.resolve(lines[b]!.playerId).isMe));

  const rows = atMs != null ? valuesAt(timesMs, lines, atMs, land) : [];
  const description = land
    ? "Land this month per player, landmarks counted as 20 ha each. Touch to see everyone's land at that time."
    : "Points this month per player. Touch to see everyone's points at that time.";

  return (
    <div
      ref={box}
      class="graph"
      role="img"
      aria-label={description}
      onPointerDown={(e) => e.pointerType !== "mouse" && setAtMs(timeAt(e.clientX))}
      onPointerMove={(e) => {
        // A mouse shows it on hover; a finger while it touches
        if (e.pointerType === "mouse" || e.buttons) setAtMs(timeAt(e.clientX));
      }}
      onPointerLeave={() => setAtMs(null)}
      onPointerUp={(e) => e.pointerType !== "mouse" && setAtMs(null)}
      onPointerCancel={() => setAtMs(null)}
    >
      {width > 0 && ok ? (
        <svg width={width} height={HEIGHT} aria-hidden="true">
          {yTicks.map((t) => (
            <g key={t}>
              <line x1={left} x2={right} y1={y(t)} y2={y(t)} stroke="#E3E8EF" stroke-width={1} />
              <text x={left - GAP} y={y(t) + 4} text-anchor="end" class="graph-axis">
                {formatTick(t, step)}
              </text>
            </g>
          ))}
          {dayStartsMs.map((d, i) =>
            i % dayStep === 0 ? (
              <text key={d} x={Math.min(width - 8, x(d))} y={HEIGHT - 2} text-anchor="middle" class="graph-axis">
                {i + 1}
              </text>
            ) : null,
          )}
          {order.map((j) => {
            const l = lines[j]!;
            const me = owners.resolve(l.playerId).isMe;
            let d = "";
            timesMs.forEach((t, i) => {
              const px = x(t);
              const py = y(l.values[i] ?? 0);
              if (i === 0) d += `M${px},${py}`;
              else if (land) d += `L${px},${y(l.values[i - 1] ?? 0)}L${px},${py}`;
              else d += `L${px},${py}`;
            });
            return (
              <g key={l.playerId}>
                {/* The soft glow land has on the map */}
                <path
                  d={d}
                  fill="none"
                  stroke={colorOf(l.playerId)}
                  stroke-opacity={0.14}
                  stroke-width={me ? 11 : 8}
                  stroke-linecap="round"
                  stroke-linejoin="round"
                />
                <path
                  d={d}
                  fill="none"
                  stroke={colorOf(l.playerId)}
                  stroke-opacity={crowded && !me ? CROWDED_ALPHA : 1}
                  stroke-width={me ? MY_LINE_W : LINE_W}
                  stroke-linecap="round"
                  stroke-linejoin="round"
                />
              </g>
            );
          })}
          {lines.map((l, j) => (
            <g key={l.playerId}>
              {Math.abs(placed[j]! - ends[j]!) > 1 ? (
                <line
                  x1={right + 2}
                  y1={ends[j]}
                  x2={right + GAP - 2}
                  y2={placed[j]}
                  stroke="#55607A"
                  stroke-opacity={0.5}
                  stroke-width={1}
                />
              ) : null}
              <text x={right + GAP} y={placed[j]! + 4} class="graph-name">
                {short(names.get(l.playerId)!)}
              </text>
            </g>
          ))}
          {atMs != null ? (
            <g>
              <line x1={x(atMs)} x2={x(atMs)} y1={plotTop} y2={bottom} stroke="#55607A" stroke-width={1} />
              {rows.map((r) => (
                <g key={r.playerId}>
                  <circle cx={x(atMs)} cy={y(r.value)} r={5} fill="#FFFFFF" />
                  <circle cx={x(atMs)} cy={y(r.value)} r={3.5} fill={colorOf(r.playerId)} />
                </g>
              ))}
            </g>
          ) : null}
        </svg>
      ) : null}
      {atMs != null && width > 0 ? (
        <div
          class="graph-tip"
          style={
            x(atMs) + 10 + 200 <= width
              ? { left: `${x(atMs) + 10}px` }
              : { right: `${Math.max(0, width - x(atMs) + 10)}px` }
          }
        >
          <span class="graph-axis-text">{formatDayClock(atMs)}</span>
          {rows.map((r) => (
            <span key={r.playerId} class="graph-tip-row">
              <span class="dot" style={{ background: colorOf(r.playerId) }} />
              <span class="grow ellipsis">{names.get(r.playerId)}</span>
              <strong>{valueText(r.value)}</strong>
            </span>
          ))}
        </div>
      ) : null}
    </div>
  );
}
