// A landmark's photo on its card and in a run's detail (rules 38 to 41): the holding's photo, "by" its setter on
// co-owned land, whole on a click; for a holder Add a photo, Use your last photo, Replace and Remove.
import { useEffect, useRef, useState } from "preact/hooks";
import { api, holdPicture } from "../api";
import { ConfirmSheet } from "../components";
import { useEscape } from "../keys";
import { mayChangePhoto, photoError, preparePhoto, reusablePhoto, toBase64 } from "../landmarkPhotos";
import type { LandmarkDto, LandmarkHolderDto } from "../types";
import { uuid } from "../uuid";
import type { World } from "../world";

/** A picture by its id, once loaded (null while loading or when it cannot be had). */
function usePicture(pictureId: string | undefined): string | null {
  const [url, setUrl] = useState<string | null>(null);
  useEffect(() => {
    setUrl(null);
    if (!pictureId) return;
    let live = true;
    const held = holdPicture(pictureId);
    held.url.then(
      (u) => live && setUrl(u),
      () => {},
    );
    return () => {
      live = false;
      held.release();
    };
  }, [pictureId]);
  return url;
}

/**
 * The photo of [holder]'s holding of [landmark] and, unless [past] (history) or I do not hold it, what I may do with
 * it. Nothing at all when there is no photo and nothing to do.
 */
export function LandmarkPhoto({
  landmark,
  holder,
  world,
  toast,
  past = false,
}: {
  landmark: LandmarkDto;
  holder: LandmarkHolderDto | undefined;
  world: World;
  toast: (text: string) => void;
  past?: boolean;
}) {
  const { owners } = world;
  const meId = owners.me?.id ?? "";
  const mine = !past && mayChangePhoto(meId, holder);
  const reusable = mine ? reusablePhoto(landmark, meId, holder) : null;
  const url = usePicture(holder?.photo);
  const [whole, setWhole] = useState(false);
  const [busy, setBusy] = useState(false);
  const [askRemove, setAskRemove] = useState(false);
  const file = useRef<HTMLInputElement>(null);
  useEscape(whole ? () => setWhole(false) : null);

  const send = async (change: { jpeg?: string; reuse?: string; removes?: string }, done: string) => {
    setBusy(true);
    try {
      await api.setLandmarkPhoto(landmark.id, { id: uuid(), ...change });
      await world.refresh();
      toast(done);
    } catch (e) {
      toast(photoError(e));
    } finally {
      setBusy(false);
      setAskRemove(false);
    }
  };

  const picked = async (f: File | undefined) => {
    if (!f) return;
    let bytes: Uint8Array;
    try {
      bytes = await preparePhoto(f);
    } catch {
      toast("That photo cannot be read. Try another one.");
      return;
    }
    await send({ jpeg: toBase64(bytes) }, holder?.photo ? "Photo replaced" : "Photo added");
  };

  if (!holder?.photo && !mine) return null;
  const by = holder?.photoBy && holder.owners.length > 1 ? owners.resolve(holder.photoBy).name : null;
  const description = `Photo of ${landmark.name}`;
  return (
    <div class="landmark-photo-block">
      {holder?.photo ? (
        <button class="landmark-photo" onClick={() => url && setWhole(true)} aria-label={description}>
          {url ? <img src={url} alt={description} /> : null}
          {by ? <span class="landmark-photo-by">by {by}</span> : null}
        </button>
      ) : null}
      {mine ? (
        <div class="card-actions">
          <input
            ref={file}
            type="file"
            accept="image/*"
            hidden
            onChange={(e) => {
              const input = e.currentTarget;
              void picked(input.files?.[0]);
              input.value = "";
            }}
          />
          <button class="text-button" disabled={busy} onClick={() => file.current?.click()}>
            {holder?.photo ? "Replace photo" : "Add a photo"}
          </button>
          {reusable ? (
            <button class="text-button" disabled={busy} onClick={() => void send({ reuse: reusable }, "Photo added")}>
              Use your last photo
            </button>
          ) : null}
          {holder?.photo ? (
            <button class="text-button" disabled={busy} onClick={() => setAskRemove(true)}>
              Remove photo
            </button>
          ) : null}
        </div>
      ) : null}
      {askRemove ? (
        <ConfirmSheet
          title={`Remove the photo of ${landmark.name}?`}
          confirm="Remove"
          danger
          busy={busy}
          onConfirm={() => void send({ removes: holder?.photo }, "Photo removed")}
          onCancel={() => setAskRemove(false)}
        >
          <p>It is deleted for everyone. This can't be undone.</p>
        </ConfirmSheet>
      ) : null}
      {whole && url ? (
        <div class="photo-whole" role="dialog" aria-label={description} onClick={() => setWhole(false)}>
          <img src={url} alt={description} />
        </div>
      ) : null}
    </div>
  );
}
