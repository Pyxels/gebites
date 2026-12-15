import type { MyRunDto } from "./types";

/**
 * Whether the map shows the first card ("Claim your first land"): once my runs are known ([runs] null before), none of
 * them claimed land (a run without a loop does not count; a deleted run is not listed) and I hold none ([myAreaM2]).
 * A player whose land was all taken knows the game and does not get it.
 */
export function showsWelcome(runs: MyRunDto[] | null | undefined, myAreaM2: number): boolean {
  if (!runs || myAreaM2 > 0) return false;
  return runs.every((r) => r.claimM2 + (r.closedM2 ?? 0) <= 0);
}

/** The first card's words, as the app's. */
export const WELCOME_TITLE = "Claim your first land";
export const WELCOME_TEXT = "Run a closed loop or import one. The land inside is yours.";
