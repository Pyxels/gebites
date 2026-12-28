// A landmark's photo on its card and in a run's detail (rules 38 to 41): the holding's photo, "by" its setter on
// co-owned land, whole on a click; for a holder Add a photo, Use your last photo, Replace and Remove.
import { useEffect, useRef, useState } from "preact/hooks";
import { api, holdPicture } from "../api";
import type { ComponentChildren } from "preact";
import { ConfirmSheet, Icon, LineIcon } from "../components";
import { useEscape } from "../keys";
import { mayChangePhoto, photoError, preparePhoto, reusablePhoto, toBase64 } from "../landmarkPhotos";
import type { LandmarkDto, LandmarkHolderDto } from "../types";
import { uuid } from "../uuid";
import type { World } from "../world";

/** A picture by its id, once loaded (null while loading or when it cannot be had). */
export function usePicture(pictureId: string | undefined): string | null {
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
 * The photo of a holding ([pictureId]) as a small square thumbnail for a list row, held only while the row is in view
 * or close to it (a long list neither fetches nor keeps every picture); a soft square otherwise. Read out "With a
 * photo".
 */
export function PhotoThumb({ pictureId }: { pictureId: string }) {
  const box = useRef<HTMLSpanElement>(null);
  // In view (or close to it) now: a row scrolled away lets its picture go, so a long list holds only what shows
  const [inView, setInView] = useState(typeof IntersectionObserver === "undefined");
  useEffect(() => {
    const el = box.current;
    if (!el || typeof IntersectionObserver === "undefined") return;
    const watch = new IntersectionObserver((entries) => setInView(entries[entries.length - 1]!.isIntersecting), {
      rootMargin: "200px 0px",
    });
    watch.observe(el);
    return () => watch.disconnect();
  }, []);
  const url = usePicture(inView ? pictureId : undefined);
  return (
    <span ref={box} class="photo-thumb" role="img" aria-label="With a photo">
      {url ? <img src={url} alt="" /> : null}
    </span>
  );
}

/**
 * The photo of [holder]'s holding of [landmark] and, unless [past] (history) or I do not hold it, what I may do with
 * it, as buttons in a line or as [rows]. Nothing at all when there is no photo and nothing to do.
 */
export function LandmarkPhoto({
  landmark,
  holder,
  world,
  toast,
  past = false,
  rows,
}: {
  landmark: LandmarkDto;
  holder: LandmarkHolderDto | undefined;
  world: World;
  toast: (text: string) => void;
  past?: boolean;
  /** On the landmark's card: what I may do as rows in one block, with these after them (null: none). */
  rows?: ComponentChildren;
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

  if (!holder?.photo && !mine && !rows) return null;
  const by = holder?.photoBy && holder.owners.length > 1 ? owners.resolve(holder.photoBy).name : null;
  const description = `Photo of ${landmark.name}`;
  return (
    <div class={`landmark-photo-block${holder?.photo ? "" : " no-photo"}`}>
      {holder?.photo ? (
        <button class="landmark-photo" onClick={() => url && setWhole(true)} aria-label={description}>
          {url ? <img src={url} alt={description} /> : null}
          {by ? <span class="landmark-photo-by">by {by}</span> : null}
        </button>
      ) : null}
      {mine ? (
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
      ) : null}
      {rows !== undefined && (mine || rows) ? (
        <div class="menu-group">
          {mine ? (
            <button class="list-row" disabled={busy} onClick={() => file.current?.click()}>
              <LineIcon name="camera" />
              <strong class="grow">{holder?.photo ? "Replace photo" : "Add a photo"}</strong>
              <Icon name="chevron_end" size={18} />
            </button>
          ) : null}
          {reusable ? (
            <button class="list-row" disabled={busy} onClick={() => void send({ reuse: reusable }, "Photo added")}>
              <Icon name="history" size={22} />
              <strong class="grow">Use your last photo</strong>
              <Icon name="chevron_end" size={18} />
            </button>
          ) : null}
          {mine && holder?.photo ? (
            <button class="list-row" disabled={busy} onClick={() => setAskRemove(true)}>
              <LineIcon name="bin" />
              <strong class="grow">Remove photo</strong>
              <Icon name="chevron_end" size={18} />
            </button>
          ) : null}
          {rows}
        </div>
      ) : mine ? (
        <div class="card-actions">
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
