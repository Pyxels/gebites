// Land of mine that ages within three days (concept, Screens > Map): the line under the map's header, the land's dashed
// amber edge and the card behind the line. Land its player lets age stays quiet on this device until it is claimed
// again; the "Aging reminders" switch on You turns all of it off.
import { useState } from "preact/hooks";
import { agedPastel, type PlayerColor } from "./palette";
import { agingChip } from "./recap";
import { loadAgingQuiet, saveAgingQuiet } from "./storage";
import type { AgingStepDto, NewsDto } from "./types";

/** Land stands at its last step 120 days after its claim; nothing is told of it after. */
const LAST_STEP_MS = 120 * 86_400_000;

/** The steps still to come of the server's [news], the soonest first. */
export function stepsOf(news: NewsDto | null | undefined, nowMs: number): AgingStepDto[] {
  const steps = news?.agingSoon ?? (news?.aging ? [news.aging] : []);
  return steps.filter((s) => s.atMs > nowMs);
}

export const isQuiet = (step: AgingStepDto, quiet: number[]) =>
  step.fromMs !== undefined && quiet.includes(step.fromMs);

/** The line: the soonest step ("12.4 ha → 75 % on Jan 7") and how many follow ("and 2 more"); null without one. */
export function agingLineOf(steps: AgingStepDto[], nowMs: number): { text: string; more: string | null } | null {
  const first = steps[0];
  if (!first) return null;
  return { text: agingChip(first, nowMs), more: steps.length > 1 ? `and ${steps.length - 1} more` : null };
}

/** [quiet] with the land of [step] in it or out of it, without land that has no step left. */
export function withQuiet(quiet: number[], step: AgingStepDto, on: boolean, nowMs: number): number[] {
  if (step.fromMs === undefined) return quiet;
  const rest = quiet.filter((ms) => ms !== step.fromMs && nowMs - ms <= LAST_STEP_MS);
  return on ? [...rest, step.fromMs] : rest;
}

/** The fill of the land of [step] as it is now, before it steps down. */
export function fillNow(color: PlayerColor, step: AgingStepDto): string {
  return agedPastel(color, { 75: 100, 50: 75, 25: 50, 10: 25 }[step.percent] ?? 100);
}

/** The box of [step]'s land with half its size around it, so the map shows where it lies. */
export function aroundOf(step: AgingStepDto | undefined): number[] | null {
  const b = step?.bounds;
  if (b?.length !== 4) return null;
  const [west, south, east, north] = b as [number, number, number, number];
  const [x, y] = [(east - west) / 2, (north - south) / 2];
  return [west - x, south - y, east + x, north + y];
}

/** The outer lines of [step]'s land as a path within [size] pixels, north up; null without its land. */
export function outlineOf(step: AgingStepDto, size: number): string | null {
  const b = step.bounds;
  if (!step.polygons?.length || b?.length !== 4) return null;
  const [west, south, east, north] = b as [number, number, number, number];
  const squeeze = Math.cos((((south + north) / 2) * Math.PI) / 180);
  const [w, h] = [(east - west) * squeeze, north - south];
  const scale = size / Math.max(w, h, 1e-9);
  const x = (lon: number) => ((size - w * scale) / 2 + (lon - west) * squeeze * scale).toFixed(1);
  const y = (lat: number) => ((size - h * scale) / 2 + (north - lat) * scale).toFixed(1);
  return step.polygons.map((p) => `M${p[0]!.map(([lon, lat]) => `${x(lon!)} ${y(lat!)}`).join("L")}Z`).join("");
}

/** What the map tells of [steps]: those not [quiet] in [told], and the land let age or not. */
export function useAgingSoon(meId: string, steps: AgingStepDto[]) {
  const [quiet, setQuiet] = useState(() => loadAgingQuiet(meId));
  return {
    quiet,
    told: steps.filter((s) => !isQuiet(s, quiet)),
    setQuiet: (step: AgingStepDto, on: boolean) => {
      const next = withQuiet(quiet, step, on, Date.now());
      saveAgingQuiet(meId, next);
      setQuiet(next);
    },
  };
}
