import { useEffect, useMemo } from "preact/hooks";
import { aroundOf, fillNow, isQuiet, outlineOf } from "../agingSoon";
import { MapPanel } from "../components";
import { formatHa, formatShortDay, formatWeekday } from "../format";
import { boxBounds, NO_OVERLAY, type Overlay } from "../map/features";
import type { AgingStepDto } from "../types";
import { useOverlay, type MapContext } from "./mapContext";

const SHAPE = 44;

/**
 * Behind the line about land that ages soon: each piece with its shape, what it drops to and when, the soonest first.
 * The map frames the first one told, or the one clicked, with my land bright. "Let it age" keeps a piece quiet until
 * it is claimed again.
 */
export function AgingCard({
  ctx,
  steps,
  quiet,
  mine,
  nowMs,
  onQuiet,
  onClose,
}: {
  ctx: MapContext;
  steps: AgingStepDto[];
  quiet: number[];
  /** The owner sets of my land. */
  mine: string[];
  nowMs: number;
  onQuiet: (step: AgingStepDto, on: boolean) => void;
  onClose: () => void;
}) {
  const overlay = useMemo<Overlay>(() => ({ ...NO_OVERLAY, bright: mine }), [mine.join()]);
  useOverlay(ctx, overlay);
  const frame = (step: AgingStepDto | undefined) => ctx.fit(boxBounds(aroundOf(step)));
  useEffect(() => frame(steps.find((s) => !isQuiet(s, quiet)) ?? steps[0]), []);
  // Aged by now, claimed again, or the reminders switched off
  useEffect(() => {
    if (!steps.length) onClose();
  }, [steps.length]);
  const color = ctx.world.owners.resolve(ctx.world.owners.me!.id).color;
  return (
    <MapPanel
      wide={ctx.asPanel}
      label="About to age"
      head={<strong class="card-title">About to age</strong>}
      onClose={onClose}
      cardRef={ctx.cardRef}
    >
      <ul class="aging-list">
        {steps.map((s) => {
          const silent = isQuiet(s, quiet);
          const name = `${formatHa(s.m2)} ha → ${s.percent} %`;
          const shape = outlineOf(s, SHAPE);
          return (
            <li key={`${s.atMs}:${s.percent}`}>
              <button class="aging-land" onClick={() => frame(s)} aria-label={`${name}. Show on map`}>
                <svg viewBox="-6 -6 56 56" width="56" height="56" aria-hidden="true">
                  {shape ? (
                    <path d={shape} fill={fillNow(color, s)} stroke={color.base} class={silent ? "" : "aging-due"} />
                  ) : null}
                </svg>
                <span>
                  <strong class={silent ? "secondary" : ""}>{name}</strong>
                  <span class="secondary small">
                    {silent
                      ? "Quiet until you claim it again"
                      : `${formatWeekday(s.atMs)}, ${formatShortDay(s.atMs, nowMs)}`}
                  </span>
                </span>
              </button>
              {s.fromMs === undefined ? null : silent ? (
                <button class="text-button" onClick={() => onQuiet(s, false)} aria-label={`Undo: tell of ${name}`}>
                  Undo
                </button>
              ) : (
                <button class="show-button" onClick={() => onQuiet(s, true)} aria-label={`Let it age: ${name}`}>
                  Let it age
                </button>
              )}
            </li>
          );
        })}
      </ul>
      <p class="secondary small aging-note">A new loop around it earns 100 % again.</p>
    </MapPanel>
  );
}
