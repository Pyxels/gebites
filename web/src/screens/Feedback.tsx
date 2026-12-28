import { createContext, type ComponentChildren } from "preact";
import { useContext, useEffect, useRef, useState } from "preact/hooks";
import { api, cachedView, paths } from "../api";
import {
  browserFacts,
  clipFeedbackText,
  feedbackQueue,
  feedbackRun,
  fitFeedback,
  runOffer,
  trail,
  trailEvents,
  webDiagnostics,
  type RunOffer,
  type TrailEvent,
  type TrailView,
} from "../feedback";
import { formatRunTime } from "../format";
import { Icon } from "../components";
import { useEscape } from "../keys";
import { loadFeedbackOn, loadPlayer, saveFeedbackOn } from "../storage";
import type { FeedbackDiagnostics, FeedbackKind, FeedbackRun, MyViewDto, RunDetailDto } from "../types";
import { uuid } from "../uuid";

/** How long the Feedback button says "Saved" after a report went into the queue. */
const SAVED_MS = 3_000;

/** What the trail and a report know of the screens: the screen, the sync and the run whose detail is open. */
export interface FeedbackWhere extends TrailView {
  failedSinceMs?: number | null;
  lastOkMs?: number | null;
  /** The run whose detail is open. */
  runId?: string | null;
}

/** The latest of [FeedbackWhere], for the report taken at a tap. */
let where: FeedbackWhere = { screen: "first-start", sync: "ok" };
let lastView: TrailView | null = null;

/** Records [e] in the trail (while feedback mode is on). */
export function recordTrail(e: TrailEvent) {
  trail.record(e);
}

/** While [view] is set, the trail records what changed of it (feedback mode [on]) and a report says where it was. */
export function useTrailWatch(view: FeedbackWhere | null, on: boolean) {
  useEffect(() => {
    trail.on(on);
    if (!view) return;
    where = view;
    if (!on) {
      lastView = null;
      return;
    }
    const next = { screen: view.screen, sync: view.sync };
    trailEvents(lastView, next).forEach((e) => trail.record(e));
    lastView = next;
  });
}

export interface FeedbackMode {
  on: boolean;
  /** A report was just saved: the button says so for a moment. */
  saved: boolean;
  /** Reports waiting for the next poll. */
  waiting: number;
  open: () => void;
  toggle: () => void;
}

const OFF: FeedbackMode = { on: false, saved: false, waiting: 0, open: () => {}, toggle: () => {} };

export const FeedbackContext = createContext<FeedbackMode>(OFF);

/** What the sheet holds from the moment of the tap, besides what it asks. */
interface Draft {
  id: string;
  createdAtMs: number;
  diagnostics: FeedbackDiagnostics;
  trail: ReturnType<typeof trail.snapshot>;
}

/**
 * Feedback mode for the whole app (rule 16): on unless switched off here, the button's state, and the sheet. Gives
 * [FeedbackContext] to [children], so every screen can place its Feedback button.
 */
export function FeedbackProvider({ children }: { children: ComponentChildren }) {
  const [on, setOn] = useState(loadFeedbackOn);
  const [draft, setDraft] = useState<Draft | null>(null);
  const [saved, setSaved] = useState(false);
  const [waiting, setWaiting] = useState(() => feedbackQueue.count());
  const savedTimer = useRef<ReturnType<typeof setTimeout> | null>(null);

  useEffect(() => feedbackQueue.subscribe((count) => setWaiting(count)), []);
  useEffect(() => {
    trail.on(on);
    if (!on) return;
    const onVisibility = () => trail.record({ kind: "shown", shown: document.visibilityState === "visible" });
    document.addEventListener("visibilitychange", onVisibility);
    return () => document.removeEventListener("visibilitychange", onVisibility);
  }, [on]);
  useEffect(
    () => () => {
      if (savedTimer.current) clearTimeout(savedTimer.current);
    },
    [],
  );

  const mode: FeedbackMode = {
    on,
    saved,
    waiting,
    open: () => {
      if (draft) return;
      trail.record({ kind: "feedback", action: "opened" });
      const player = loadPlayer();
      setDraft({
        id: uuid(),
        createdAtMs: Date.now(),
        diagnostics: webDiagnostics(
          { ...where, player: player ? { id: player.id, name: player.name } : null },
          browserFacts(),
          __APP_VERSION__,
        ),
        trail: trail.snapshot(),
      });
    },
    toggle: () => {
      const next = !on;
      saveFeedbackOn(next);
      setOn(next);
      if (!next) {
        lastView = null;
        setDraft(null);
      }
    },
  };

  return (
    <FeedbackContext.Provider value={mode}>
      {children}
      {draft ? (
        <FeedbackSheet
          key={draft.id}
          draft={draft}
          runId={where.runId ?? null}
          signedIn={!!draft.diagnostics.playerId}
          onCancel={() => {
            trail.record({ kind: "feedback", action: "cancelled" });
            setDraft(null);
          }}
          onSaved={() => {
            trail.record({ kind: "feedback", action: "sent" });
            setDraft(null);
            setSaved(true);
            if (savedTimer.current) clearTimeout(savedTimer.current);
            savedTimer.current = setTimeout(() => setSaved(false), SAVED_MS);
          }}
        />
      ) : null}
    </FeedbackContext.Provider>
  );
}

/** "Feedback" (or "Saved" right after a report was saved), in feedback mode only: opens the Feedback sheet. */
export function FeedbackButton({ extraClass = "" }: { extraClass?: string }) {
  const { on, saved, open } = useContext(FeedbackContext);
  if (!on) return null;
  return (
    <button type="button" class={`pill feedback-pill ${extraClass}`.trim()} onClick={open}>
      {saved ? "Saved" : "Feedback"}
    </button>
  );
}

/** Feedback in the map's header: the same as an icon, a check once a report was saved. */
export function FeedbackIconButton() {
  const { on, saved, open } = useContext(FeedbackContext);
  if (!on) return null;
  return (
    <button
      type="button"
      class={`map-icon${saved ? " sync-done" : ""}`}
      onClick={open}
      aria-label={saved ? "Feedback saved" : "Feedback"}
    >
      {saved ? (
        <Icon name="check" size={22} />
      ) : (
        <svg
          width="22"
          height="22"
          viewBox="0 0 24 24"
          aria-hidden="true"
          fill="none"
          stroke="currentColor"
          stroke-width="2"
          stroke-linecap="round"
          stroke-linejoin="round"
        >
          <path d="M20 15a3 3 0 0 1-3 3h-6l-5 3.5V18a3 3 0 0 1-2-3V7a3 3 0 0 1 3-3h10a3 3 0 0 1 3 3zM8 9.5h8M8 13h5" />
        </svg>
      )}
    </button>
  );
}

const KINDS: { kind: FeedbackKind; label: string }[] = [
  { kind: "bug", label: "Bug" },
  { kind: "idea", label: "Idea" },
  { kind: "other", label: "Other" },
];

type Line = "full" | "failed";

/**
 * The Feedback sheet: kind, words and, when asked for, the run whose detail is open (when mine) or my last run. Send
 * puts the report in the queue the next poll sends; Cancel (or Escape) drops it.
 */
function FeedbackSheet({
  draft,
  runId,
  signedIn,
  onCancel,
  onSaved,
}: {
  draft: Draft;
  /** The run whose detail is open. */
  runId: string | null;
  signedIn: boolean;
  onCancel: () => void;
  onSaved: () => void;
}) {
  const [kind, setKind] = useState<FeedbackKind>("bug");
  const [text, setText] = useState("");
  const [offer, setOffer] = useState<RunOffer | null>(() =>
    runOffer(runId ? cachedView<RunDetailDto>(paths.run(runId)) : null, cachedView<MyViewDto>(paths.me())),
  );
  const [includeRun, setIncludeRun] = useState(false);
  const [sending, setSending] = useState(false);
  const [line, setLine] = useState<Line | null>(null);
  const gone = useRef(false);

  useEscape(!sending && onCancel);
  useEffect(() => {
    // My runs not asked for yet in this visit: asked now, the switch shows when they come
    if (offer || !signedIn) return;
    api.view<MyViewDto>(paths.me()).then(
      (mine) => {
        if (!gone.current) setOffer((o) => o ?? runOffer(null, mine));
      },
      () => {},
    );
    return () => {
      gone.current = true;
    };
  }, []);

  const canSend = text.trim() !== "" && !sending;

  const send = async () => {
    if (!canSend) return;
    setSending(true);
    setLine(null);
    let run: FeedbackRun | undefined;
    if (includeRun && offer) {
      try {
        run = feedbackRun(offer, await api.runTrack(offer.runId));
      } catch {
        // The track could not be fetched: the report goes without it and says so
      }
    }
    const report = fitFeedback({
      id: draft.id,
      createdAtMs: draft.createdAtMs,
      kind,
      text: text.trim(),
      diagnostics: draft.diagnostics,
      trail: draft.trail,
      ...(run ? { run } : {}),
      dropped: includeRun && offer && !run ? ["run"] : [],
    });
    let added: boolean | null;
    try {
      added = feedbackQueue.add(report);
    } catch {
      added = null;
    }
    if (added) {
      onSaved();
      return;
    }
    setSending(false);
    setLine(added === false ? "full" : "failed");
  };

  const runLabel = offer
    ? `${offer.viewed ? "Include this run" : "Include my last run"}, ${formatRunTime(offer.startedAtMs)}`
    : null;

  return (
    <div class="sheet-backdrop">
      <div class="sheet feedback-sheet" role="dialog" aria-label="Feedback">
        <h2>Feedback</h2>
        <div class="switch feedback-kinds" role="radiogroup" aria-label="Kind">
          {KINDS.map(({ kind: k, label }) => (
            <button
              key={k}
              type="button"
              role="radio"
              aria-checked={kind === k}
              class={`switch-option${kind === k ? " switch-on" : ""}`}
              disabled={sending}
              onClick={() => setKind(k)}
            >
              {label}
            </button>
          ))}
        </div>
        <label class="field">
          <span>What happened, or what would you like?</span>
          <textarea
            rows={4}
            value={text}
            disabled={sending}
            onInput={(e) => setText(clipFeedbackText(e.currentTarget.value))}
          />
        </label>
        {runLabel ? (
          <label class="list-row push-row">
            <span class="grow">{runLabel}</span>
            <input
              type="checkbox"
              role="switch"
              class="switch-input"
              checked={includeRun}
              disabled={sending}
              onChange={() => setIncludeRun(!includeRun)}
            />
          </label>
        ) : null}
        <p class="secondary small">Also sends app version, browser, recent screens and sync state.</p>
        {line ? (
          <p class="field-error" role="alert">
            {line === "full"
              ? "Too many reports are waiting to be sent. Try again after the next sync."
              : "The report could not be saved in this browser."}
          </p>
        ) : null}
        <div class="sheet-actions">
          <button class="secondary-button" disabled={sending} onClick={onCancel}>
            Cancel
          </button>
          <button class="primary-button" disabled={!canSend} onClick={() => void send()}>
            {sending ? "Saving…" : "Send"}
          </button>
        </div>
      </div>
    </div>
  );
}
