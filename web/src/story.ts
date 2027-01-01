// The recap's story (a final month told one screen at a time before its overview): its pages, what each says about me
// and when what moves (Look > Motion). The timing is the app's (app ui/RecapStory.kt). Pure.
import { formatHa, ordinal } from "./format";
import type { Owner, Owners } from "./owners";
import { AWARDS, awardAmountText, awardWinners, winnerNames } from "./recap";
import type { AwardDto, AwardStandDto, RecapDto, SeasonOpeningDto, SpecialAwardDto } from "./types";

/** One screen of the story: how the month opens, an award each, the one given by hand, and the podium last. */
export type StoryPage =
  | { kind: "opening"; opening: SeasonOpeningDto }
  | { kind: "award"; award: AwardDto }
  | { kind: "special"; award: SpecialAwardDto }
  | { kind: "podium" };

/** The story of [recap]; empty when nobody scored or won anything (then only its overview shows). */
export function storyPages(recap: RecapDto): StoryPage[] {
  const pages: StoryPage[] = (recap.awards ?? [])
    .filter((a) => AWARDS[a.kind] && a.winners.length)
    .map((award) => ({ kind: "award", award }));
  if (recap.special) pages.push({ kind: "special", award: recap.special });
  if (recap.podium.length) pages.push({ kind: "podium" });
  if (pages.length && recap.opening) pages.unshift({ kind: "opening", opening: recap.opening });
  return pages;
}

/** When a page shows what (ms after it opens): third and second place, then who won, then how I did. */
export const THIRD_MS = 600;
export const SECOND_MS = 1100;
export const REVEAL_MS = 1700;
export const MINE_MS = 2400;
/** From here on a page says all it has to say: a tap before shows it at once, a tap after goes on. */
export const TOLD_MS = 2800;
/** From here on nothing moves (the confetti is down). */
export const STILL_MS = 4300;

/** When the place at [index] of a page's list with [rank] shows; every winner of a tie only at the reveal. */
export function placeMs(index: number, rank: number): number {
  if (rank === 1) return REVEAL_MS;
  return [REVEAL_MS, SECOND_MS, THIRD_MS][index] ?? MINE_MS;
}

/** How far [t] is through what starts at [start] and takes [length] ms: 0 to 1. */
export function progress(t: number, start: number, length: number): number {
  return Math.min(1, Math.max(0, (t - start) / length));
}

export const easeOut = (f: number) => 1 - (1 - f) ** 3;

/** Eases out a little past the end and back. */
export const overshoot = (f: number) => 1 + 2.7 * (f - 1) ** 3 + 1.7 * (f - 1) ** 2;

/** A place in an award as shown. */
export interface StoryPlace {
  rank: number;
  owners: Owner[];
  /** "340 ha" */
  amount: string;
  value: number;
  /** The bar's share of the winner's. */
  share: number;
  isMine: boolean;
}

/** The first three places of [award], best first, and mine below them when it is not among them. */
export function storyPlaces(award: AwardDto, owners: Owners): StoryPlace[] {
  // An older server sends only who won
  const top = award.top?.length
    ? award.top
    : award.winners.slice(0, 3).map((who): AwardStandDto => ({ rank: 1, who, value: award.value }));
  const mine = award.mine;
  const same = (s: AwardStandDto) => s.who.join("+") === mine?.who.join("+");
  return (mine && !top.some(same) ? [...top, mine] : top).map((s) => ({
    rank: s.rank,
    owners: owners.group(s.who).members,
    amount: awardAmountText(award.kind, s.value),
    value: s.value,
    share: award.value > 0 ? Math.min(1, s.value / award.value) : 0,
    isMine: s.who.some((id) => id === owners.me?.id),
  }));
}

/** What an award of [kind] takes to get in (rule 44). */
function takes(kind: string): string {
  switch (kind) {
    case "landmarks":
      return "It takes 1 landmark day.";
    case "circle":
      return "It takes 10 km and a closed loop.";
    case "team":
      return "It takes 1 ha run together.";
    default:
      return "It takes 1 ha.";
  }
}

/** My runs for Full circle: "Your runs: 2,186 ha · as circles: 6,103 ha"; null for another award or without a run. */
export function circleText(award: AwardDto): string | null {
  const c = award.circles;
  return c ? `Your runs: ${formatHa(c.claimedM2)} ha · as circles: ${formatHa(c.circleM2)} ha` : null;
}

/** How I did in [award]: "You came 3rd of 3" over "6.0 ha behind Lena on 2nd", or what it takes; null when the server does not say. */
export function storyMine(award: AwardDto, owners: Owners): { title: string; sub: string } | null {
  const mine = award.mine;
  const team = award.kind === "team";
  if (!mine) {
    if (!award.reached) return null;
    return { title: "You did not get in", sub: takes(award.kind) };
  }
  const rival = award.rival ? winnerNames([owners.group(award.rival.who).members]) : null;
  const gap = awardAmountText(award.kind, award.gap ?? 0);
  if (mine.rank === 1) {
    const others = awardWinners(award.winners, owners).filter((w) => !w.some((o) => o.isMe));
    return {
      title: team ? "Your team won it" : "You won it",
      sub: rival
        ? `${gap} ahead of ${rival}`
        : others.length
          ? `Shared with ${winnerNames(others)}`
          : award.reached === 1
            ? "Nobody else got in."
            : "",
    };
  }
  return {
    title: `${team ? "Your team" : "You"} came ${ordinal(mine.rank)} of ${award.reached ?? mine.rank}`,
    sub:
      rival && award.rival
        ? `${gap} behind ${rival}${award.rival.rank > 1 ? ` on ${ordinal(award.rival.rank)}` : ""}`
        : "",
  };
}

/** Who is on which place of the award given by hand, the winner first. */
export function specialPlaces(award: SpecialAwardDto, owners: Owners): Owner[] {
  return [award.winner, ...(award.runnersUp ?? [])].map((id) => owners.resolve(id));
}

/** "You won it" or "You came 2nd" in the award given by hand; null when I am not in it. */
export function specialMine(award: SpecialAwardDto, owners: Owners): { title: string; sub: string } | null {
  const i = specialPlaces(award, owners).findIndex((o) => o.isMe);
  if (i < 0) return null;
  return { title: i === 0 ? "You won it" : `You came ${ordinal(i + 1)}`, sub: "" };
}

/** "Tom wins", "You win", "Lena and Mia share": who won, in large. */
export function storyWinner(winners: Owner[][]): string {
  const names = winnerNames(winners);
  if (winners.length > 1) return `${names} share`;
  const w = winners[0]!;
  return w.length > 1 || w[0]!.isMe ? `${names} win` : `${names} wins`;
}

/** The numbers under the month's picture, each with its label. */
export function openingNumbers(
  o: SeasonOpeningDto,
): { value: number; text: (shown: number) => string; label: string }[] {
  const whole = (n: number) => Math.round(n).toLocaleString("en-US");
  return [
    { value: o.runs, text: whole, label: o.runs === 1 ? "run" : "runs" },
    { value: o.claimedM2, text: formatHa, label: "ha claimed" },
    { value: o.players, text: whole, label: o.players === 1 ? "player" : "players" },
  ];
}

/** "2 more runs elsewhere" under the picture, null when it shows them all. */
export function elsewhereText(o: SeasonOpeningDto): string | null {
  const n = o.elsewhere ?? 0;
  return n > 0 ? `${n} more ${n === 1 ? "run" : "runs"} elsewhere` : null;
}
