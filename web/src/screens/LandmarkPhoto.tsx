// A landmark's photo on its card and in a run's detail (rules 38 to 41): the holding's photo, "by" its setter on
// co-owned land, whole on a click, with its reactions (rule 47) under it; for a holder Add a photo, Use your last
// photo, Replace and Remove.
import { useEffect, useRef, useState } from "preact/hooks";
import { api, holdPicture } from "../api";
import type { ComponentChildren } from "preact";
import { ConfirmSheet, Icon, LineIcon } from "../components";
import { useEscape, useModalFocus } from "../keys";
import { mayChangePhoto, photoError, preparePhoto, reusablePhoto, toBase64 } from "../landmarkPhotos";
import type { Owners } from "../owners";
import { chipLabel, chipsOf, reactedNames, REACTIONS, useReactions, type ReactionKey } from "../reactions";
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
 * The reactions to picture [pictureId]: "React" unless it is my [own], then a chip per emoji. One line below shows
 * what was tapped last: the emojis to choose from, or who chose a chip's.
 */
function PhotoReactionRow({ pictureId, own, owners }: { pictureId: string; own: boolean; owners: Owners }) {
  const { reactions, tap } = useReactions(pictureId);
  const [open, setOpen] = useState<"choose" | ReactionKey | null>(null);
  const row = useRef<HTMLDivElement>(null);
  const react = useRef<HTMLButtonElement>(null);
  // The line that opened may be below the end of a card that scrolls
  useEffect(() => {
    if (open) row.current?.scrollIntoView({ block: "nearest" });
  }, [open]);
  if (!reactions) return null;
  const chips = chipsOf(reactions, owners.me?.id ?? "");
  if (own && !chips.length) return null;
  const mine = chips.find((c) => c.mine)?.key;
  const asked = chips.find((c) => c.key === open);
  const toggle = (what: "choose" | ReactionKey) => setOpen((o) => (o === what ? null : what));
  return (
    <div class="reactions" ref={row}>
      <div class="reaction-chips">
        {own ? null : (
          <button ref={react} class="reaction-chip" aria-expanded={open === "choose"} onClick={() => toggle("choose")}>
            <Icon name="react" size={20} />
            React
          </button>
        )}
        {chips.map((c) => (
          <button
            key={c.key}
            class={`reaction-chip${c.mine ? " mine" : ""}`}
            aria-label={chipLabel(c)}
            aria-expanded={open === c.key}
            onClick={() => toggle(c.key)}
          >
            <span class="emoji">{c.emoji}</span>
            {c.players.length}
          </button>
        ))}
      </div>
      {open === "choose" && !own ? (
        <div class="reaction-choice" role="group" aria-label="Your reaction">
          {REACTIONS.map((r) => (
            <button
              key={r.key}
              class={r.key === mine ? "mine" : undefined}
              aria-label={r.name}
              aria-pressed={r.key === mine}
              onClick={() => {
                tap(r.key);
                setOpen(null);
                // The emojis go, and the focus with them
                react.current?.focus();
              }}
            >
              <span class="emoji">{r.emoji}</span>
            </button>
          ))}
        </div>
      ) : null}
      <p class="reaction-who" aria-live="polite">
        {asked ? (
          <>
            <span class="emoji" aria-hidden="true">
              {asked.emoji}
            </span>
            {reactedNames(asked, owners)}
          </>
        ) : null}
      </p>
    </div>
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
  show,
}: {
  landmark: LandmarkDto;
  holder: LandmarkHolderDto | undefined;
  world: World;
  toast: (text: string) => void;
  past?: boolean;
  /** On the landmark's card: what I may do as rows in one block, with these after them (null: none). */
  rows?: ComponentChildren;
  /** From a notification about this photo: whole at once, while the holding still shows it. */
  show?: { pictureId?: string };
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
  useEffect(() => {
    if (show?.pictureId && show.pictureId === holder?.photo) setWhole(true);
  }, [show]);
  const dialog = useRef<HTMLDivElement>(null);
  const photo = useRef<HTMLButtonElement>(null);
  useModalFocus(whole && !!url, dialog, photo);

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
  const reactions = holder?.photo ? (
    <PhotoReactionRow key={holder.photo} pictureId={holder.photo} own={holder.photoBy === meId} owners={owners} />
  ) : null;
  return (
    <div class={`landmark-photo-block${holder?.photo ? "" : " no-photo"}`}>
      {holder?.photo ? (
        <button ref={photo} class="landmark-photo" onClick={() => url && setWhole(true)} aria-label={description}>
          {url ? <img src={url} alt={description} /> : null}
          {by ? <span class="landmark-photo-by">by {by}</span> : null}
        </button>
      ) : null}
      {rows !== undefined ? reactions : null}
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
        <div
          ref={dialog}
          class="photo-whole"
          role="dialog"
          aria-modal="true"
          aria-label={description}
          tabIndex={-1}
          onClick={() => setWhole(false)}
        >
          <button class="icon-button photo-whole-close" aria-label="Close">
            <Icon name="close" size={24} />
          </button>
          <div class="photo-whole-image">
            <img src={url} alt={description} />
          </div>
          <div class="photo-whole-reactions" onClick={(e) => e.stopPropagation()}>
            {reactions}
          </div>
        </div>
      ) : null}
    </div>
  );
}
