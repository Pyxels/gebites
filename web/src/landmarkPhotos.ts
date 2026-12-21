// Landmark photos (rules 38 to 41) in the web app: who may change one, which picture to offer again, how a picture
// is made ready to send, and the texts for the server's refusals. Which photo shows comes from the server
// (`LandmarkHolderDto.photo`).
import { ApiError } from "./api";
import { LandmarkPhotoLimits, PhotoRefusals } from "./types";
import type { LandmarkDto, LandmarkHolderDto } from "./types";

/** Whether I may change the photo of [holder]'s holding now: I am among its holders. */
export const mayChangePhoto = (meId: string, holder: LandmarkHolderDto | undefined): boolean =>
  !!holder && holder.owners.includes(meId);

/**
 * The picture I may use again on [l] (rule 40): my newest picture of it from an earlier holding (a change before the
 * holding began) that still exists, unless the holding shows it already; null for none.
 */
export function reusablePhoto(l: LandmarkDto, meId: string, holder: LandmarkHolderDto | undefined): string | null {
  const since = holder?.sinceMs ?? Infinity;
  let newest: { atMs: number; pictureId?: string } | null = null;
  for (const p of l.photos ?? []) {
    if (p.playerId !== meId || !p.pictureId || p.atMs >= since) continue;
    if (!newest || p.atMs >= newest.atMs) newest = p;
  }
  const id = newest?.pictureId ?? null;
  return id && id !== holder?.photo ? id : null;
}

/** The text for a refused photo change. */
export function photoError(e: unknown): string {
  if (e instanceof ApiError && e.code === "busy") return "Too many photos at once. Try again in a moment.";
  if (!(e instanceof ApiError) || e.network || e.status >= 500) return "No connection. Try again later.";
  switch (e.code) {
    case PhotoRefusals.NOT_HOLDER:
      return "You no longer hold this landmark.";
    case PhotoRefusals.BAD_PHOTO:
      return "That photo cannot be read. Try another one.";
    case PhotoRefusals.NO_PHOTO:
      return "That photo is gone.";
    case PhotoRefusals.TOO_MANY_PHOTOS:
      return "That's enough new photos for today. Try again tomorrow.";
    case PhotoRefusals.NO_LANDMARK:
      return "This landmark is gone.";
    default:
      return "That did not work. Try again later.";
  }
}

/** The size to draw a [w] by [h] picture at: its long side at most [longSide], never larger than it is. */
export function fitSize(w: number, h: number, longSide: number = LandmarkPhotoLimits.DEVICE_LONG_SIDE_PX) {
  const scale = Math.min(1, longSide / Math.max(w, h));
  return { width: Math.max(1, Math.round(w * scale)), height: Math.max(1, Math.round(h * scale)) };
}

/** [bytes] in base64, as the server takes a picture. */
export function toBase64(bytes: Uint8Array): string {
  let s = "";
  const chunk = 0x8000;
  for (let i = 0; i < bytes.length; i += chunk) s += String.fromCharCode(...bytes.subarray(i, i + chunk));
  return btoa(s);
}

/**
 * The picture [file] as it is sent (rule 41): turned upright as its EXIF says, shrunk to at most
 * [LandmarkPhotoLimits.DEVICE_LONG_SIDE_PX] on its long side and drawn into a new JPEG, which carries no metadata
 * (location, camera, time). Throws when the browser cannot read it.
 */
export async function preparePhoto(file: Blob): Promise<Uint8Array> {
  const bitmap = await createImageBitmap(file, { imageOrientation: "from-image" });
  try {
    const { width, height } = fitSize(bitmap.width, bitmap.height);
    const canvas = document.createElement("canvas");
    canvas.width = width;
    canvas.height = height;
    const g = canvas.getContext("2d");
    if (!g) throw new Error("no canvas");
    g.drawImage(bitmap, 0, 0, width, height);
    // Lower quality only should a picture still be too large
    for (const quality of [LandmarkPhotoLimits.DEVICE_QUALITY, 0.6, 0.4]) {
      const blob = await new Promise<Blob | null>((done) => canvas.toBlob(done, "image/jpeg", quality));
      if (!blob) throw new Error("cannot encode");
      if (blob.size <= LandmarkPhotoLimits.MAX_BYTES) return new Uint8Array(await blob.arrayBuffer());
    }
    throw new Error("too large");
  } finally {
    bitmap.close();
  }
}
