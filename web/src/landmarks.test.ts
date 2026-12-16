import { describe, expect, it } from "vitest";
import { endedAtMs, EXPIRES_AFTER_MS, myEnded, myPending, needsMyVote, pickRefusal } from "./landmarks";
import type { LandmarkDto } from "./types";

const DAY = 86_400_000;
const now = 100 * DAY;

/** A proposal at [lon] (about 71 m per 0.001 degree at 50° north), by [by]. */
function lm(id: string, by: string, extra: Partial<LandmarkDto> = {}, lon = 8.6): LandmarkDto {
  return { id, name: `Tower ${id}`, icon: "tower", lon, lat: 50.1, proposedBy: by, proposedAtMs: now - DAY, ...extra };
}

describe("landmark proposals", () => {
  it("lists my ended proposals, rejected like expired ones, the latest end first", () => {
    const expired = lm("expired", "me", { state: "expired", proposedAtMs: now - 10 * DAY });
    const rejected = lm("rejected", "me", { state: "rejected", rejectedAtMs: now - 2 * DAY });
    const theirs = lm("theirs", "bob", { state: "rejected", rejectedAtMs: now - DAY });
    const pending = lm("pending", "me");
    const all = [expired, rejected, theirs, pending];
    expect(endedAtMs(expired)).toBe(now - 10 * DAY + EXPIRES_AFTER_MS);
    expect(endedAtMs(pending)).toBeNull();
    expect(myEnded(all, "me").map((l) => l.id)).toEqual(["rejected", "expired"]);
    // A rejected one frees its slot and needs nobody's vote
    expect(myPending(all, "me").map((l) => l.id)).toEqual(["pending"]);
    expect(needsMyVote(all, "cleo").map((l) => l.id)).toEqual(["pending"]);
  });

  it("lets a rejected proposal keep nobody away, its proposer neither", () => {
    const rejected = lm("rejected", "me", { state: "rejected", rejectedAtMs: now - DAY });
    expect(pickRefusal([8.6, 50.1], [rejected], "me")).toBeNull();
    expect(pickRefusal([8.6, 50.1], [rejected], "bob")).toBeNull();
    // Unlike an expired one of mine, and a pending one of anybody
    const expired = lm("expired", "me", { state: "expired" });
    expect(pickRefusal([8.6, 50.1], [expired], "me")).toBe("Too close to your expired Tower expired");
    expect(pickRefusal([8.6, 50.1], [lm("open", "bob")], "me")).toBe("Too close to Tower open");
  });
});
