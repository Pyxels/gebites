// The player colours, copied from core/src/main/kotlin/de/gebites/core/PlayerPalette.kt (keep in step), and the
// Board look's colours from app/src/main/kotlin/de/gebites/app/ui/theme/Theme.kt.

export interface PlayerColor {
  index: number;
  name: string;
  /** Badges and strong accents. */
  base: string;
  /** The land fill. */
  pastel: string;
  /** Text on [base]. */
  badgeText: string;
}

const WHITE = "#FFFFFF";

export const PLAYER_COLORS: readonly PlayerColor[] = [
  { index: 0, name: "Blue", base: "#1E40AF", pastel: "#A9C0FF", badgeText: WHITE },
  { index: 1, name: "Amber", base: "#F59E0B", pastel: "#FFD48A", badgeText: "#3B2A00" },
  { index: 2, name: "Teal", base: "#0F766E", pastel: "#9FDCD0", badgeText: WHITE },
  { index: 3, name: "Rose", base: "#BE185D", pastel: "#F9A8D4", badgeText: WHITE },
  { index: 4, name: "Lime", base: "#84CC16", pastel: "#D9F99D", badgeText: "#1A2E05" },
  { index: 5, name: "Violet", base: "#6D28D9", pastel: "#B794F6", badgeText: WHITE },
  { index: 6, name: "Cyan", base: "#22D3EE", pastel: "#A5F3FC", badgeText: "#083344" },
  { index: 7, name: "Slate", base: "#334155", pastel: "#CBD5E1", badgeText: WHITE },
  { index: 8, name: "Brown", base: "#441A00", pastel: "#D6B08C", badgeText: WHITE },
  { index: 9, name: "Orchid", base: "#E879F9", pastel: "#F5C2FF", badgeText: "#3B0764" },
];

/** The colour (slate) of a player nobody knows (yet). */
export const UNKNOWN_COLOR_INDEX = 7;

/** The colour of palette index [index]; any index wraps into the palette. */
export function playerColor(index: number): PlayerColor {
  const n = PLAYER_COLORS.length;
  return PLAYER_COLORS[((index % n) + n) % n]!;
}

export const INK = "#1B2440";
export const INK_SECONDARY = "#55607A";
export const PRIMARY = "#1E40AF";
export const DANGER = "#B91C1C";
export const GROUND = "#EEF3F8";
export const LINE = "#D5DCE6";
/** The map's ground in the new look (concept, Look > Dock). */
export const MAP_GROUND = "#F3F6FA";
/** The soft glow around land, in its owner's colour. */
export const GLOW_WIDTH = 10;
export const GLOW_OPACITY = 0.2;
/** The dashed edge of land about to age. */
export const AGING_EDGE = "#B45309";

/** How much white each aging step (rule 30) mixes into the land's pastel: 100, 75, 50, 25 and 10 %. */
const AGED_WHITE: Record<number, number> = { 100: 0, 75: 0.34, 50: 0.56, 25: 0.73, 10: 0.86 };

/** What [agingPercent] (100 for fresh land) mixes into the pastel: any other percent by the step it falls in. */
export function agedWhite(agingPercent: number | undefined): number {
  const p = agingPercent ?? 100;
  const step = [100, 75, 50, 25].find((s) => p >= s) ?? 10;
  return AGED_WHITE[step]!;
}

/** [hex] ("#A9C0FF") mixed with [white] (0 to 1) of white: aged land is drawn clearly lighter at each step. */
export function lighten(hex: string, white: number): string {
  if (white <= 0) return hex;
  const n = parseInt(hex.slice(1), 16);
  const mix = (c: number) => Math.round(c + (255 - c) * white);
  const rgb = [(n >> 16) & 255, (n >> 8) & 255, n & 255].map(mix);
  return `#${rgb.map((c) => c.toString(16).padStart(2, "0").toUpperCase()).join("")}`;
}

/** The land fill of [color] for land earning [agingPercent] (rule 30): its pastel, lighter at each step. */
export function agedPastel(color: PlayerColor, agingPercent: number | undefined): string {
  return lighten(color.pastel, agedWhite(agingPercent));
}

/** A landmark nobody holds (app/.../ui/LandmarkView.kt): grey, with a white icon. */
export const UNHELD_LANDMARK_FILL = "#7B8499";
