// What my run offers to do with it right now, the same on its summary and its detail (the app's ClaimFactsBlock):
// a dispute per partner group while it can be disputed, "Ran with someone?", "Close the loop", Delete.
import type { AskJoinDto, CloseOfferDto, DisputeDto, MyRunDto, MyUnclaimedRunDto, RunDetailDto } from "./types";

/** The disputes of a shared run still open at [now]: each disputable, within its 24 h. */
export function openDisputes(run: RunDetailDto, now: number): DisputeDto[] {
  if (!run.sharedWith?.length) return [];
  return (run.disputes ?? []).filter((d) => d.disputable && (d.untilMs == null || now < d.untilMs));
}

/** "Close the loop" on my run while the server offers it and its window (rule 21) is open at [now]. */
export function closeOffer(run: RunDetailDto, now: number): CloseOfferDto | null {
  const close = run.close;
  return run.mine && close?.possible && (close.untilMs == null || now < close.untilMs) ? close : null;
}

/** "Ran with someone?" on my run, only when there is someone to ask. */
export function askJoinOffer(run: RunDetailDto): AskJoinDto | null {
  return run.mine && run.askJoin?.candidates.length ? run.askJoin : null;
}

/** My run can still be deleted at [now] (rule 15). */
export function deletable(run: RunDetailDto, now: number): boolean {
  return run.mine === true && run.deleteUntilMs != null && now < run.deleteUntilMs;
}

/** A dispute's button: "We didn't run together" when the run has [count] 1 link, else "Not with Bob and Cleo". */
export function disputeLabel(count: number, partnerNames: string): string {
  return count === 1 ? "We didn't run together" : `Not with ${partnerNames}`;
}

/** One row of "My runs": a run with land, or one the server holds without (no loop). */
export type MyRunRow = { claimed: true; run: MyRunDto } | { claimed: false; run: MyUnclaimedRunDto };

/** My runs with land and those without in one list, newest first. */
export function myRunRows(runs: MyRunDto[], unclaimed: MyUnclaimedRunDto[] = []): MyRunRow[] {
  return [
    ...runs.map((run): MyRunRow => ({ claimed: true, run })),
    ...unclaimed.map((run): MyRunRow => ({ claimed: false, run })),
  ].sort((a, b) => b.run.startedAtMs - a.run.startedAtMs);
}
