// Polar on the server (concept rules 34 to 37): the settings section (Connect Polar with what it means, then Polar's
// own page; once connected the status, Check now and Disconnect, or Connect again when Polar stopped the checks) and
// the "From Polar" card of the Import screen. The access Polar grants stays on the server: nothing of it comes here.
import { useEffect, useState } from "preact/hooks";
import { api, ApiError } from "../api";
import { ConfirmSheet, Icon } from "../components";
import { formatClock } from "../format";
import { useEscape } from "../keys";
import {
  canPolarCheckNow,
  POLAR_PRIVACY_URL,
  polarCheckNowAtMs,
  polarErrorText,
  polarImportsOpen,
  polarPollDelay,
  polarRowTitle,
  polarStatusText,
  polarStopped,
  polarWaiting,
} from "../polar";
import { PolarErrors, type PolarExerciseDto, type PolarStateDto, type UploadResult } from "../types";
import { FetchedCard, useFetched, type Fetched } from "./Garmin";

export type Polar = Fetched<PolarStateDto>;

/**
 * My Polar state while [active] (the screen shows), asked for as Garmin's is. [onCheckDone] follows a check that
 * ended (it may have imported runs).
 */
export function usePolar(active: boolean, onCheckDone: () => void): Polar {
  return useFetched(active, onCheckDone, api.polar, polarPollDelay, (s) => !!s?.connected);
}

/**
 * The Polar section of the settings, shown when the host offers it: "Connect Polar", or once connected the status
 * with Check now and Disconnect, or Connect again and Disconnect when Polar withdrew the access or its consents are
 * not accepted.
 */
export function PolarSettings({ polar }: { polar: Polar }) {
  const { state, nowMs } = polar;
  const [connecting, setConnecting] = useState(false);
  const [disconnecting, setDisconnecting] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (!state && polar.failed) {
    return (
      <>
        <h2 class="section-heading">Polar</h2>
        <section class="card list">
          <div class="list-row">
            <span class="grow secondary">Could not load Polar settings.</span>
            <button class="text-button" onClick={() => void polar.load()}>
              Retry
            </button>
          </div>
        </section>
      </>
    );
  }
  if (!state || (!state.offered && !state.connected)) return null;

  const act = async (call: () => Promise<PolarStateDto>) => {
    setBusy(true);
    setError(null);
    try {
      polar.set(await call());
    } catch (e) {
      setError(polarErrorText(e));
      // What the server knows now (disconnected elsewhere, the host switched it off, a check under way)
      void polar.load();
    } finally {
      setBusy(false);
    }
  };

  const errorLine = error ? (
    <p class="field-error" role="alert">
      {error}
    </p>
  ) : null;
  const connectSheet = connecting ? (
    <PolarConnectSheet
      onCancel={() => setConnecting(false)}
      onStale={() => {
        setConnecting(false);
        void polar.load();
      }}
    />
  ) : null;

  if (!state.connected) {
    return (
      <>
        <h2 class="section-heading">Polar</h2>
        <section class="card">
          <p class="secondary">Import runs, walks and hikes from your Polar watch or app by themselves.</p>
          <button class="primary-button" onClick={() => setConnecting(true)}>
            Connect Polar
          </button>
          {errorLine}
        </section>
        {connectSheet}
      </>
    );
  }

  const checkable = canPolarCheckNow(state, nowMs);
  const checkAt = polarCheckNowAtMs(state);
  const checking = !!state.checking;
  const stopped = polarStopped(state);
  const recent =
    state.offered &&
    !checking &&
    !checkable &&
    checkAt != null &&
    checkAt > nowMs &&
    !stopped &&
    !polarWaiting(state, nowMs);
  return (
    <>
      <h2 class="section-heading">Polar</h2>
      <section class="card">
        <p class="garmin-status" role="status">
          {polarStatusText(state, nowMs)}
        </p>
        {!state.offered ? (
          <p class="secondary small">This server no longer fetches Polar runs. Disconnect to end it.</p>
        ) : null}
        {errorLine}
        <div class="card-actions garmin-actions">
          <button class="text-button action-danger" disabled={busy} onClick={() => setDisconnecting(true)}>
            Disconnect
          </button>
          {state.offered && stopped ? (
            <button class="primary-button" disabled={busy} onClick={() => setConnecting(true)}>
              Connect again
            </button>
          ) : null}
          {state.offered && !stopped ? (
            <button
              class="primary-button"
              disabled={busy || !checkable}
              onClick={() => void act(() => api.polarCheck())}
            >
              {checking ? "Checking…" : "Check now"}
            </button>
          ) : null}
        </div>
        {recent && checkAt != null ? (
          <p class="secondary small">Check now works again at {formatClock(checkAt)}</p>
        ) : null}
      </section>
      {connectSheet}
      {disconnecting ? (
        <ConfirmSheet
          title="Disconnect Polar?"
          confirm="Disconnect"
          danger
          busy={busy}
          onCancel={() => setDisconnecting(false)}
          onConfirm={() =>
            void act(() => api.polarDisconnect()).then(() => {
              setDisconnecting(false);
            })
          }
        >
          <p>
            The server deletes its access to your Polar account and stops importing from Polar. Runs already imported
            stay.
          </p>
        </ConfirmSheet>
      ) : null}
    </>
  );
}

/** What connecting Polar means (rule 35), then on to Polar's own page, where the player allows it. */
function PolarConnectSheet({
  onCancel,
  onStale,
}: {
  onCancel: () => void;
  /** The server's state changed under the sheet (connected meanwhile, the host switched it off). */
  onStale: () => void;
}) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEscape(!busy && onCancel);
  // Back from Polar's page by the browser's Back: the page may come back as it was left, "Opening Polar…" for good
  useEffect(() => {
    const onShow = (e: PageTransitionEvent) => e.persisted && setBusy(false);
    window.addEventListener("pageshow", onShow);
    return () => window.removeEventListener("pageshow", onShow);
  }, []);

  const go = async () => {
    if (busy) return;
    setBusy(true);
    setError(null);
    try {
      const { authorizationUrl } = await api.polarConnect(true);
      // Polar's page; it sends the browser back to this app with how it went
      location.assign(authorizationUrl);
    } catch (e) {
      const code = e instanceof ApiError ? e.code : "";
      if (code === PolarErrors.CONNECTED || code === PolarErrors.OFF) {
        onStale();
        return;
      }
      setError(polarErrorText(e));
      setBusy(false);
    }
  };

  return (
    <div class="sheet-backdrop">
      <div class="sheet garmin-key" role="dialog" aria-label="Connect Polar">
        <div class="garmin-form">
          <h2>Connect Polar</h2>
          <p>The server fetches new Polar exercises from now on.</p>
          <p>Runs, walks and hikes become land that every player sees.</p>
          <p>Disconnect any time; imported runs stay.</p>
          <a class="link small" href={POLAR_PRIVACY_URL} target="_blank" rel="noreferrer">
            Read Polar's privacy notice
          </a>
          {error ? (
            <p class="field-error" role="alert">
              {error}
            </p>
          ) : null}
          <div class="sheet-actions">
            <button type="button" class="secondary-button" disabled={busy} onClick={onCancel}>
              Cancel
            </button>
            <button type="button" class="primary-button" disabled={busy} onClick={() => void go()}>
              {busy ? "Opening Polar…" : "Continue to Polar"}
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}

/** The "From Polar" card of the Import screen: as Garmin's, with Polar's exercises of the last 8 days. */
export function PolarCard({
  polar,
  disabled,
  onImported,
  onOpenRun,
}: {
  polar: Polar;
  disabled: boolean;
  /** An exercise imported by hand: its summary is shown and the world follows. */
  onImported: (e: PolarExerciseDto, result: UploadResult) => void;
  onOpenRun: (runId: string) => void;
}) {
  const { state, nowMs } = polar;
  if (!state?.connected) return null;
  return (
    <FetchedCard
      heading={
        <>
          <Icon name="import" size={22} /> From Polar
        </>
      }
      status={polarStatusText(state, nowMs)}
      note={
        !state.offered ? (
          <p class="secondary small">
            This server no longer fetches Polar runs. You can disconnect in Import settings.
          </p>
        ) : null
      }
      empty="Nothing from Polar in the last 8 days"
      rows={state.activities ?? []}
      rowTitle={(e, now) => polarRowTitle(e, now)}
      importsOpen={polarImportsOpen(state, nowMs)}
      checking={!!state.checking}
      disabled={disabled}
      nowMs={nowMs}
      importRow={(e, again) => api.polarImport(e.id, again)}
      reload={async () => (await polar.load())?.activities ?? null}
      errorText={polarErrorText}
      onImported={onImported}
      onOpenRun={onOpenRun}
    />
  );
}
