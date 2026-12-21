// Points counting to their new value (Look > Motion): my points count up or down when they change on screen, the
// recap counts them up once. The timing is the app's (app ui/Counting.kt).
import { useEffect, useRef, useState } from "preact/hooks";

/** A count takes this long, easing out. */
export const COUNT_MS = 600;

/** The value [f] (0 to 1) of the way from [from] to [to], easing out; whole tenths. */
export function countedAt(from: number, to: number, f: number): number {
  if (f >= 1) return to;
  if (f <= 0) return from;
  return Math.round(from + (to - from) * (1 - (1 - f) ** 3));
}

/** A standings row's points in tenths, as it shows them (whole points when the server sends no tenths). */
export function rowTenths(row: { points: number; shownTenths?: number }): number {
  return row.shownTenths ?? Math.floor(row.points) * 10;
}

/** [row] with its points at [tenths], as a count shows them on the way. */
export function countedRow<T extends { points: number; shownTenths?: number }>(row: T, tenths: number): T {
  return { ...row, points: tenths / 10, shownTenths: row.shownTenths == null ? undefined : tenths };
}

/**
 * What moves in a standings row of [mine] when it changes: only in the current season's standings ([live]) my points
 * count and every rank slides; past seasons' rows just show.
 */
export function rowMoves(mine: boolean, live: boolean): { counts: boolean; slides: boolean } {
  return { counts: live && mine, slides: live };
}

const reducedMotion = () => typeof matchMedia === "function" && matchMedia("(prefers-reduced-motion: reduce)").matches;

/**
 * [target] as it counts: a change counts from the value shown to the new one over [COUNT_MS] while [active], else
 * it shows at once (as with reduced motion). The first value shows as it is, or counts from [from] when given (the
 * recap).
 */
export function useCounted(target: number, active = true, from?: number): number {
  const [shown, setShown] = useState(from ?? target);
  const current = useRef(shown);
  current.current = shown;

  useEffect(() => {
    const start = current.current;
    if (start === target) return;
    if (!active || reducedMotion()) {
      setShown(target);
      return;
    }
    const t0 = performance.now();
    let frame = 0;
    const step = () => {
      const f = (performance.now() - t0) / COUNT_MS;
      setShown(countedAt(start, target, f));
      if (f < 1) frame = requestAnimationFrame(step);
    };
    frame = requestAnimationFrame(step);
    // A newer value counts on from where this one got to
    return () => cancelAnimationFrame(frame);
  }, [target, active]);

  return shown;
}
