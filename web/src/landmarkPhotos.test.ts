import { describe, expect, it, vi } from "vitest";
import { ApiError } from "./api";
import { fitSize, mayChangePhoto, photoError, reusablePhoto, toBase64 } from "./landmarkPhotos";
import type { LandmarkDto, LandmarkHolderDto } from "./types";

const l: LandmarkDto = {
  id: "l",
  name: "Mill",
  icon: "windmill",
  lon: 8.6,
  lat: 50.1,
  proposedBy: "bob",
  proposedAtMs: 0,
  photos: [
    { id: "a", playerId: "me", atMs: 1, pictureId: "a" },
    { id: "b", playerId: "bob", atMs: 2, pictureId: "b" },
    { id: "c", playerId: "me", atMs: 3, pictureId: "c" },
    { id: "d", playerId: "me", atMs: 4 },
  ],
};
const holder = (owners: string[], photo?: string, sinceMs = 0): LandmarkHolderDto => ({
  landmarkId: "l",
  owners,
  sinceMs,
  photo,
});

describe("landmark photos", () => {
  it("lets only the holders change the photo", () => {
    expect(mayChangePhoto("me", holder(["me", "bob"]))).toBe(true);
    expect(mayChangePhoto("me", holder(["bob"]))).toBe(false);
    expect(mayChangePhoto("me", undefined)).toBe(false);
  });

  it("offers my newest picture again unless it shows already", () => {
    // A removal is no picture: the newest with one counts
    expect(reusablePhoto(l, "me", holder(["me"], undefined, 10))).toBe("c");
    expect(reusablePhoto(l, "me", holder(["me"], "c", 10))).toBeNull();
    expect(reusablePhoto(l, "cat", holder(["cat"], undefined, 10))).toBeNull();
    // Only from an earlier holding: in one since 2, a is offered, c is of this holding
    expect(reusablePhoto(l, "me", holder(["me"], "c", 2))).toBe("a");
  });

  it("shrinks to the long side, never grows", () => {
    expect(fitSize(4000, 3000)).toEqual({ width: 1600, height: 1200 });
    expect(fitSize(3000, 4000)).toEqual({ width: 1200, height: 1600 });
    expect(fitSize(800, 600)).toEqual({ width: 800, height: 600 });
    expect(fitSize(10000, 1)).toEqual({ width: 1600, height: 1 });
  });

  it("encodes bytes as base64, large ones too", () => {
    expect(toBase64(new Uint8Array([255, 216, 0]))).toBe("/9gA");
    const big = new Uint8Array(100_000).map((_, i) => i % 256);
    expect(atob(toBase64(big)).length).toBe(100_000);
  });

  it("says why a change was refused", () => {
    expect(photoError(new ApiError(403, "not_holder", ""))).toBe("You no longer hold this landmark.");
    expect(photoError(new ApiError(429, "too_many_photos", ""))).toMatch(/tomorrow/);
    expect(photoError(new ApiError(0, "network", ""))).toMatch(/No connection/);
    expect(photoError(new Error("x"))).toMatch(/No connection/);
  });
});

describe("landmark pictures kept as object URLs", () => {
  it("never revokes a picture on screen, and the others oldest first", async () => {
    const { holdPicture } = await import("./api");
    const revoked: string[] = [];
    let n = 0;
    vi.stubGlobal("fetch", async () => new Response(new Blob([new Uint8Array([255, 216])]), { status: 200 }));
    vi.stubGlobal("URL", { createObjectURL: () => `blob:${n++}`, revokeObjectURL: (u: string) => revoked.push(u) });
    try {
      const shown = holdPicture("shown");
      expect(await shown.url).toBe("blob:0");
      const others = Array.from({ length: 13 }, (_, i) => holdPicture(`p${i}`));
      for (const o of others) {
        await o.url;
        o.release();
      }
      await Promise.resolve();
      // Thirteen others and the one shown: one other too many goes, the one shown stays
      expect(revoked).toEqual(["blob:1", "blob:2"]);
      // Off screen it is the oldest: the next new picture pushes it out
      shown.release();
      await holdPicture("next").url;
      await new Promise((r) => setTimeout(r, 0));
      expect(revoked).toEqual(["blob:1", "blob:2", "blob:0"]);
    } finally {
      vi.unstubAllGlobals();
    }
  });
});

describe("the photo dot on a landmark marker", () => {
  it("is drawn as its own look, only for a holding with a photo", async () => {
    const { markerImageId, markerOf, pendingMarkerOf } = await import("./map/images");
    const plain = markerOf("tower", []);
    const withPhoto = markerOf("tower", [], true);
    expect(plain.photo).toBe(false);
    expect(withPhoto.photo).toBe(true);
    expect(markerImageId(withPhoto)).not.toBe(markerImageId(plain));
    expect(pendingMarkerOf("tower").photo).toBe(false);
  });
});
