// Garmin on the server (concept rules 26 to 29): the settings section (where my key is, the key screen with its two
// notices, the status, the interval, Check now and Remove key) and the Garmin card of the Import screen. The key
// lives only in the key screen's state while it is typed: never stored, logged or shown again.
import type { ComponentChildren } from "preact";
import { useEffect, useRef, useState } from "preact/hooks";
import { api, ApiError } from "../api";
import { ConfirmSheet, Icon } from "../components";
import {
  canCheckNow,
  canImportAgain,
  canImportAnyway,
  checkNowAtMs,
  GARMIN_INTERVALS,
  GARMIN_KEY_URL,
  GARMIN_TERMS_URL,
  garminErrorText,
  garminImportsOpen,
  garminPollDelay,
  garminWaiting,
  garminOutcomeText,
  garminPlace,
  garminRowTitle,
  garminStatusText,
  type FetchedRow,
} from "../garmin";
import { formatClock } from "../format";
import { useEscape } from "../keys";
import {
  GarminCheckStatus,
  GarminErrors,
  GarminIntervals,
  GarminOutcomes,
  GarminPlace,
  type GarminActivityDto,
  type GarminStateDto,
  type UploadResult,
} from "../types";

/** A state the server keeps of runs it fetches for me (Garmin, Polar): asked for while a screen shows it. */
export interface Fetched<S> {
  /** null until the first answer. */
  state: S | null;
  /** The last ask failed (no answer, or the server failing): with no state yet, the screens offer Retry. */
  failed: boolean;
  /** Now, ticking while the screen shows (Check now and Import anyway come and go with time). */
  nowMs: number;
  /** Asks the server again: the state it answered, or null when it failed or a newer load or action came first. */
  load: () => Promise<S | null>;
  /** An answer of an action: newer than any load still under way. */
  set: (s: S) => void;
}

export type Garmin = Fetched<GarminStateDto>;

/**
 * The state [ask] answers while [active] (the screen shows): asked for when it comes into view (and the page with it,
 * and when back online), again after [pollDelay] (while a check runs, around the next check the server planned).
 * [onCheckDone] follows a check that ended (it may have imported runs); the clock ticks while [ticking]. A 404 (a
 * server without it) reads as not offered.
 */
export function useFetched<S extends { offered: boolean; checking?: boolean }>(
  active: boolean,
  onCheckDone: () => void,
  ask: () => Promise<S>,
  pollDelay: (s: S, polls: number, nowMs: number) => number | null,
  ticking: (s: S | null) => boolean,
): Fetched<S> {
  const [state, setState] = useState<S | null>(null);
  const [failed, setFailed] = useState(false);
  const [nowMs, setNowMs] = useState(() => Date.now());
  // Loads since the check under way was seen, for the backoff; a new answer schedules the next poll
  const polls = useRef(0);
  const [answers, setAnswers] = useState(0);
  // Every answer counts up: a load answered after an action's answer is dropped
  const seq = useRef(0);
  const set = (s: S) => {
    seq.current++;
    setState(s);
    setFailed(false);
    setAnswers((n) => n + 1);
  };
  const load = async (): Promise<S | null> => {
    const asked = ++seq.current;
    let answer: S | null = null;
    try {
      const s = await ask();
      if (asked !== seq.current) return null;
      answer = s;
      setState(s);
      setFailed(false);
    } catch (e) {
      if (asked !== seq.current) return null;
      // A server without it at all
      if (e instanceof ApiError && e.status === 404) setState({ offered: false } as S);
      else setFailed(true);
    }
    setAnswers((n) => n + 1);
    return answer;
  };

  useEffect(() => {
    if (!active) return;
    void load();
    const onVisible = () => document.visibilityState === "visible" && void load();
    const onOnline = () => void load();
    document.addEventListener("visibilitychange", onVisible);
    window.addEventListener("online", onOnline);
    return () => {
      document.removeEventListener("visibilitychange", onVisible);
      window.removeEventListener("online", onOnline);
    };
  }, [active]);

  const checking = !!state?.checking;
  if (!checking) polls.current = 0;
  useEffect(() => {
    if (!active || !state) return;
    const delay = pollDelay(state, polls.current, Date.now());
    if (delay == null) return;
    const timer = setTimeout(() => {
      if (document.visibilityState !== "visible") return;
      if (state.checking) polls.current++;
      void load();
    }, delay);
    return () => clearTimeout(timer);
  }, [active, state, answers]);

  const wasChecking = useRef(false);
  useEffect(() => {
    if (wasChecking.current && !checking) onCheckDone();
    wasChecking.current = checking;
  }, [checking]);

  const ticks = ticking(state);
  useEffect(() => {
    if (!active || !ticks) return;
    setNowMs(Date.now());
    const timer = setInterval(() => setNowMs(Date.now()), 15_000);
    return () => clearInterval(timer);
  }, [active, ticks]);

  return { state, failed, nowMs, load, set };
}

/**
 * My Garmin state while [active] (the screen shows): asked for when it comes into view (and the page with it, and when
 * back online), while a check runs every few seconds and then less often, and around the next check the server
 * planned. [onCheckDone] follows a check that ended (it may have imported runs).
 */
export function useGarmin(active: boolean, onCheckDone: () => void): Garmin {
  return useFetched(active, onCheckDone, api.garmin, garminPollDelay, (s) => garminPlace(s) === GarminPlace.SERVER);
}

/** "Could not load Garmin settings" with Retry: the first ask failed. */
function GarminLoadFailed({ garmin }: { garmin: Garmin }) {
  return (
    <section class="card list">
      <div class="list-row">
        <span class="grow secondary">Could not load Garmin settings.</span>
        <button class="text-button" onClick={() => void garmin.load()}>
          Retry
        </button>
      </div>
    </section>
  );
}

/** The interval choice: every 30 minutes, every hour, every 3 hours. */
function IntervalSwitch({
  value,
  disabled = false,
  onChange,
}: {
  value: number;
  disabled?: boolean;
  onChange: (minutes: number) => void;
}) {
  return (
    <div class="switch switch-wrap" role="radiogroup" aria-label="How often the server checks Garmin">
      {GARMIN_INTERVALS.map((i) => {
        const on = i.minutes === value;
        return (
          <button
            key={i.minutes}
            type="button"
            role="radio"
            aria-checked={on}
            disabled={disabled}
            class={`switch-option${on ? " switch-on" : ""}`}
            aria-label={i.label}
            onClick={() => !on && onChange(i.minutes)}
          >
            {i.short}
          </button>
        );
      })}
    </div>
  );
}

/**
 * The Garmin section of the settings, shown when the host offers it (or a key of mine is still on the server):
 * "Your Garmin key is on your phone", "Fetch runs from Garmin", or the status with the interval, Check now and Remove
 * key.
 */
export function GarminSettings({ garmin }: { garmin: Garmin }) {
  const { state, nowMs } = garmin;
  const [adding, setAdding] = useState(false);
  const [removing, setRemoving] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const place = garminPlace(state);
  if (!state && garmin.failed) {
    return (
      <>
        <h2 class="section-heading">Garmin Connect</h2>
        <GarminLoadFailed garmin={garmin} />
      </>
    );
  }
  // A sheet open stays (its error says why) when the answer moves the key elsewhere
  if (!state || (!state.offered && place !== GarminPlace.SERVER && !adding)) return null;

  const act = async (call: () => Promise<GarminStateDto>) => {
    setBusy(true);
    setError(null);
    try {
      garmin.set(await call());
    } catch (e) {
      setError(garminErrorText(e));
      // What the server knows now (a key removed elsewhere, the host switched it off, a check under way)
      void garmin.load();
    } finally {
      setBusy(false);
    }
  };

  const errorLine = error ? (
    <p class="field-error" role="alert">
      {error}
    </p>
  ) : null;
  const keySheet = adding ? (
    <GarminKeySheet
      onCancel={() => setAdding(false)}
      onSaved={(s) => {
        garmin.set(s);
        setAdding(false);
        setError(null);
      }}
      onStale={() => void garmin.load()}
    />
  ) : null;

  if (place === GarminPlace.PHONE) {
    return (
      <>
        <h2 class="section-heading">Garmin Connect</h2>
        <section class="card">
          <strong>Your Garmin key is on your phone</strong>
          <p class="secondary small">
            The gebites app on your Android phone fetches your Garmin runs. To let the server fetch them instead, remove
            the key in the app under Settings, Garmin Connect. If that phone is gone, sign it out above under Devices.
          </p>
        </section>
        {keySheet}
      </>
    );
  }

  if (place !== GarminPlace.SERVER) {
    return (
      <>
        <h2 class="section-heading">Garmin Connect</h2>
        <section class="card">
          <p class="secondary">
            Import runs, walks and hikes from Garmin Connect by themselves, with your own Garmin key.
          </p>
          <button class="primary-button" onClick={() => setAdding(true)}>
            Fetch runs from Garmin
          </button>
          {errorLine}
        </section>
        {keySheet}
      </>
    );
  }

  const rejected = state.status === GarminCheckStatus.KEY_REJECTED;
  const checkable = canCheckNow(state, nowMs);
  const checkAt = checkNowAtMs(state);
  const checking = !!state.checking;
  const recent =
    !checking && !checkable && checkAt != null && checkAt > nowMs && !rejected && !garminWaiting(state, nowMs);
  return (
    <>
      <h2 class="section-heading">Garmin Connect</h2>
      <section class="card">
        <p class="garmin-status" role="status">
          {garminStatusText(state, nowMs)}
        </p>
        {!state.offered ? (
          <p class="secondary small">
            This server no longer fetches Garmin runs. Remove the key to take it off the server.
          </p>
        ) : (
          <>
            <span class="field-label">Check Garmin every</span>
            <IntervalSwitch
              value={state.intervalMinutes ?? GarminIntervals.DEFAULT}
              disabled={busy || checking}
              onChange={(m) => void act(() => api.garminInterval(m))}
            />
          </>
        )}
        {errorLine}
        <div class="card-actions garmin-actions">
          <button class="secondary-button" disabled={busy || checking} onClick={() => setRemoving(true)}>
            Remove key
          </button>
          {state.offered && rejected ? (
            <button class="primary-button" disabled={busy} onClick={() => setAdding(true)}>
              Add a new key
            </button>
          ) : null}
          {state.offered && !rejected ? (
            <button
              class="primary-button"
              disabled={busy || !checkable}
              onClick={() => void act(() => api.garminCheck())}
            >
              {checking ? "Checking…" : "Check now"}
            </button>
          ) : null}
        </div>
        {checking ? (
          <p class="secondary small">The interval and the key can be changed once this check is done.</p>
        ) : null}
        {recent ? <p class="secondary small">Check now works again at {formatClock(checkAt)}</p> : null}
      </section>
      {keySheet}
      {removing ? (
        <ConfirmSheet
          title="Remove the Garmin key?"
          confirm="Remove"
          danger
          busy={busy}
          onCancel={() => setRemoving(false)}
          onConfirm={() =>
            void act(() => api.garminRemove()).then(() => {
              setRemoving(false);
            })
          }
        >
          <p>The server deletes your key and stops importing from Garmin. Runs imported so far stay.</p>
        </ConfirmSheet>
      ) : null}
    </>
  );
}

/**
 * "Fetch runs from Garmin": the notice on Garmin's terms with its checkbox, the notice that the Android app is the
 * better choice, the key and the interval. The key stays in this sheet's state only.
 */
function GarminKeySheet({
  onCancel,
  onSaved,
  onStale,
}: {
  onCancel: () => void;
  onSaved: (s: GarminStateDto) => void;
  /** The server's state changed under the sheet (a phone holds a key, the host switched it off). */
  onStale: () => void;
}) {
  const [key, setKey] = useState("");
  const [accepted, setAccepted] = useState(false);
  const [minutes, setMinutes] = useState<number>(GarminIntervals.DEFAULT);
  const [shown, setShown] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<{ text: string; onKey: boolean } | null>(null);
  useEscape(!busy && onCancel);

  const save = async () => {
    if (busy || !accepted || !key.trim()) return;
    setBusy(true);
    setError(null);
    try {
      const s = await api.garminAddKey({ key: key.trim(), acceptedTerms: true, intervalMinutes: minutes });
      setKey("");
      onSaved(s);
    } catch (e) {
      const code = e instanceof ApiError ? e.code : "";
      setError({
        text: garminErrorText(e),
        onKey: code === GarminErrors.BAD_KEY || code === GarminErrors.KEY_REJECTED,
      });
      if (code === GarminErrors.ON_PHONE || code === GarminErrors.OFF) onStale();
      setBusy(false);
    }
  };

  return (
    <div class="sheet-backdrop">
      <div class="sheet garmin-key" role="dialog" aria-label="Fetch runs from Garmin">
        {/* No form and no password field, so browsers do not offer to save the key as a login */}
        <div class="garmin-form">
          <h2>Fetch runs from Garmin</h2>
          <p>
            The server checks Garmin Connect for your runs, walks and hikes and imports them as the phone app does.
            Garmin does not let a web app ask it directly, so the server needs your Garmin key.
          </p>
          <section class="notice-box">
            <strong>Garmin's terms</strong>
            <p>
              Garmin's terms say the key is for your own use and may not be shared. Giving it to this server shares it
              with the host and lets the server use it. Garmin may revoke the key or suspend your API access.
            </p>
            <a class="link small" href={GARMIN_TERMS_URL} target="_blank" rel="noreferrer">
              Read Garmin's terms
            </a>
            <label class="check-row">
              <input
                type="checkbox"
                checked={accepted}
                disabled={busy}
                onChange={(e) => setAccepted(e.currentTarget.checked)}
              />
              <span>I have read this and want the server to use my key</span>
            </label>
          </section>
          <section class="notice-box">
            <strong>The Android app is the better choice</strong>
            <p>
              The gebites app for Android keeps the key on the phone and shares it with nobody. If you can use it, add
              your key there instead.
            </p>
          </section>
          <p>Create a Personal API key in Garmin Connect under Settings, Personal API Key, and paste it here.</p>
          <a class="link small" href={GARMIN_KEY_URL} target="_blank" rel="noreferrer">
            Open Garmin Connect
          </a>
          <label class="field">
            <span>Key</span>
            <span class="key-row">
              <input
                type="text"
                class={shown ? "garmin-key-input" : "garmin-key-input key-hidden"}
                autocomplete="off"
                autocapitalize="off"
                autocorrect="off"
                spellcheck={false}
                data-1p-ignore
                data-lpignore="true"
                data-form-type="other"
                value={key}
                disabled={busy}
                aria-invalid={error?.onKey ? "true" : undefined}
                onInput={(e) => setKey(e.currentTarget.value)}
                onKeyDown={(e) => {
                  if (e.key === "Enter") void save();
                }}
              />
              <button type="button" class="text-button" onClick={() => setShown(!shown)}>
                {shown ? "Hide" : "Show"}
              </button>
            </span>
          </label>
          <span class="field-label">Check Garmin every</span>
          <IntervalSwitch value={minutes} disabled={busy} onChange={setMinutes} />
          {error ? (
            <p class="field-error" role="alert">
              {error.text}
            </p>
          ) : null}
          <div class="sheet-actions">
            <button type="button" class="secondary-button" disabled={busy} onClick={onCancel}>
              Cancel
            </button>
            <button
              type="button"
              class="primary-button"
              disabled={busy || !accepted || !key.trim()}
              onClick={() => void save()}
            >
              {busy ? "Checking…" : "Save"}
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}

/** A row the server fetched, as the Import screen lists it. */
export type FetchedListRow = FetchedRow & { id: string | number; runId?: string; overlapRunId?: string };

/**
 * A card of the Import screen with what the server fetched in the last two days (Garmin, Polar), as the app shows it:
 * the status line, and the rows, imported (opens the run), skipped with Import anyway, deleted with Import again, or
 * why not imported.
 */
export function FetchedCard<R extends FetchedListRow>({
  heading,
  status,
  note,
  empty,
  rows,
  rowTitle,
  importsOpen,
  checking,
  disabled,
  nowMs,
  importRow,
  reload,
  errorText,
  onImported,
  onOpenRun,
}: {
  heading: ComponentChildren;
  status: string;
  note?: ComponentChildren;
  /** Said without rows. */
  empty: string;
  rows: R[];
  rowTitle: (r: R, nowMs: number) => string;
  importsOpen: boolean;
  checking: boolean;
  disabled: boolean;
  nowMs: number;
  importRow: (r: R, again: boolean) => Promise<UploadResult>;
  /** The rows asked for again, or null when that failed. */
  reload: () => Promise<R[] | null>;
  errorText: (e: unknown) => string;
  /** A row imported by hand: its summary is shown and the world follows. */
  onImported: (r: R, result: UploadResult) => void;
  onOpenRun: (runId: string) => void;
}) {
  const [busy, setBusy] = useState<string | number | null>(null);
  // Set at once (the state only on the next render), so a second tap never imports twice
  const importing = useRef(false);
  const [again, setAgain] = useState<R | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [overlaps, setOverlaps] = useState<Record<string, number>>({});

  const overlapIds = rows.map((a) => a.overlapRunId).filter((id): id is string => !!id);
  const wanted = overlapIds.filter((id) => !(id in overlaps)).join(",");
  // When my runs a skipped row covers started: from my runs, if the server lists them
  useEffect(() => {
    if (!wanted) return;
    let gone = false;
    api.myView().then(
      (v) => {
        if (gone) return;
        const found: Record<string, number> = {};
        for (const id of wanted.split(",")) {
          const run = v.runs.find((r) => r.runId === id);
          found[id] = run ? run.startedAtMs : NaN;
        }
        setOverlaps((o) => ({ ...o, ...found }));
      },
      () => undefined,
    );
    return () => {
      gone = true;
    };
  }, [wanted]);

  const importIt = async (a: R, isAgain: boolean) => {
    if (importing.current) return;
    importing.current = true;
    setBusy(a.id);
    setError(null);
    try {
      const result = await importRow(a, isAgain);
      // The row as imported, with the run's distance (without it when the state does not come)
      const now = await reload();
      onImported(now?.find((x) => x.id === a.id) ?? a, result);
    } catch (e) {
      setError(errorText(e));
      // The row's outcome may say why now
      void reload();
    } finally {
      importing.current = false;
      setBusy(null);
      setAgain(null);
    }
  };

  const locked = disabled || busy !== null || checking;
  return (
    <section class="card import-card">
      <h2>{heading}</h2>
      <p class="secondary" role="status">
        {status}
      </p>
      {note}
      {rows.length === 0 ? (
        <p class="secondary">{empty}</p>
      ) : (
        <ul class="garmin-rows">
          {rows.map((a) => {
            const open = a.outcome === GarminOutcomes.IMPORTED && a.runId ? a.runId : null;
            const overlap = a.overlapRunId ? overlaps[a.overlapRunId] : undefined;
            const text = (
              <span class="grow">
                <strong>{rowTitle(a, nowMs)}</strong>
                <span class="secondary small garmin-outcome">
                  {garminOutcomeText(a, overlap != null && !Number.isNaN(overlap) ? overlap : null, nowMs)}
                </span>
              </span>
            );
            const anyway = importsOpen && canImportAnyway(a, nowMs);
            const againOk = importsOpen && canImportAgain(a, nowMs);
            return (
              <li key={a.id} class="garmin-row">
                {open ? (
                  <button class="garmin-row-main" disabled={locked} onClick={() => onOpenRun(open)}>
                    {text}
                    <Icon name="chevron_end" size={20} />
                  </button>
                ) : (
                  <div class="garmin-row-main">{text}</div>
                )}
                {anyway || againOk ? (
                  <button
                    class="primary-button compact-button"
                    disabled={locked}
                    onClick={() => (againOk ? setAgain(a) : void importIt(a, false))}
                  >
                    {busy === a.id ? "Importing…" : againOk ? "Import again" : "Import anyway"}
                  </button>
                ) : null}
              </li>
            );
          })}
        </ul>
      )}
      {error ? (
        <p class="field-error" role="alert">
          {error}
        </p>
      ) : null}
      {again ? (
        <ConfirmSheet
          title="Import again?"
          confirm={busy !== null ? "Importing…" : "Import"}
          busy={busy !== null}
          onCancel={() => setAgain(null)}
          onConfirm={() => void importIt(again, true)}
        >
          <p>You deleted this run before. Import it again? It counts as a new run and claims its land as of now.</p>
        </ConfirmSheet>
      ) : null}
    </section>
  );
}

/**
 * The Garmin card of the Import screen, as the app shows it: the status line, and what the server found in the last
 * two days, imported (opens the run), skipped with Import anyway, deleted with Import again, or why not imported.
 */
export function GarminCard({
  garmin,
  disabled,
  onImported,
  onOpenRun,
}: {
  garmin: Garmin;
  disabled: boolean;
  /** An activity imported by hand: its summary is shown and the world follows. */
  onImported: (a: GarminActivityDto, result: UploadResult) => void;
  onOpenRun: (runId: string) => void;
}) {
  const { state, nowMs } = garmin;
  if (!state || garminPlace(state) !== GarminPlace.SERVER) return null;
  return (
    <FetchedCard
      heading={
        <>
          <Icon name="import" size={22} /> Garmin Connect
        </>
      }
      status={garminStatusText(state, nowMs)}
      note={
        !state.offered ? (
          <p class="secondary small">
            This server no longer fetches Garmin runs. You can remove the key in the settings.
          </p>
        ) : null
      }
      empty="No runs, walks or hikes from Garmin in the last 2 days"
      rows={state.activities ?? []}
      rowTitle={(a, now) => garminRowTitle(a, now)}
      importsOpen={garminImportsOpen(state, nowMs)}
      checking={!!state.checking}
      disabled={disabled}
      nowMs={nowMs}
      importRow={(a, again) => api.garminImport(a.id, again)}
      reload={async () => (await garmin.load())?.activities ?? null}
      errorText={garminErrorText}
      onImported={onImported}
      onOpenRun={onOpenRun}
    />
  );
}
