import { useEffect, useRef, useState } from "preact/hooks";
import { api, ApiError, paths } from "../api";
import { EffectChip, Icon, Screen } from "../components";
import { formatDuration, formatHa, formatKm, formatRunTime, joinNames, stealEffect } from "../format";
import type { Owners } from "../owners";
import { GpxRefusals, type GpxPreviewDto, type RunDetailDto, type UploadResult } from "../types";
import { useView } from "../view";
import { garminConnectable } from "../garmin";
import { polarConnectable } from "../polar";
import { GarminCard, useGarmin } from "./Garmin";
import { PolarCard, usePolar } from "./Polar";

/** The app's texts (strings.xml, import_error_* and stale_import) for the server's GPX refusals. */
export function gpxRefusalText(code: string): string {
  switch (code) {
    case GpxRefusals.UNREADABLE:
      return "That is not a GPX file";
    case GpxRefusals.NO_TRACK:
      return "The file holds no track";
    case GpxRefusals.NO_TIMES:
      return "The track has no times, so its date can't be checked";
    case GpxRefusals.TOO_OLD:
      return "This run ended more than 7 days ago, so it can't claim land.";
    case GpxRefusals.FROM_FUTURE:
      return "The track's times lie in the future";
    case GpxRefusals.TOO_FEW_POINTS:
      return "The track has too few points";
    case GpxRefusals.TOO_MANY_POINTS:
      return "The track has too many points (over 100,000)";
    case GpxRefusals.TOO_MANY_SEGMENTS:
      return "The track has too many segments (over 1,000)";
    case GpxRefusals.OUT_OF_RANGE:
      return "The track spans more than about 100 km, or lies too close to a pole";
    case GpxRefusals.TOO_LONG:
      return "The track lasts more than 7 days";
    default:
      return "The file could not be read";
  }
}

/** The text for a failed call of the import: a refused upload (RunRefusals), too large, or no answer. */
export function importErrorText(e: unknown, reading = false): string {
  if (!(e instanceof ApiError) || e.network || e.status >= 500) {
    return "No connection. Try again later.";
  }
  if (reading && e.status === 413) return "That file is too large";
  switch (e.code) {
    case "stale_import":
      return "This run ended more than 7 days ago, so it can't claim land.";
    case "bad_run":
      return "The server found this run implausible, so it claims no land.";
    case "too_large":
      return "This run is too large for the server, so it can't claim land.";
    case "run_conflict":
      return "Another player uploaded a run with the same id, so this one can't claim land.";
    default:
      return e.message || "The run could not be imported";
  }
}

/** A GPX file dropped on the window, for the import; [n] tells two drops of the same file apart. */
export interface DroppedFile {
  file: File;
  n: number;
}

interface Summary {
  preview: GpxPreviewDto;
  result: UploadResult;
}

/** Asked before importing a run deleted before (the app's import_deleted_confirm). */
const DELETED_CONFIRM =
  "You deleted this run before. Import it again? It counts as a new run and claims its land as of now.";

type Step =
  | { kind: "choose"; error: string | null }
  | { kind: "working" }
  /** "Import anyway?"; with [again] set, confirming reads [again] anew as a run deleted before. */
  | { kind: "confirm"; preview: GpxPreviewDto; questions: string[]; again?: File }
  | { kind: "summary"; summary: Summary };

/**
 * Import a GPX file: the server reads it, asks "Import anyway?" when it looks like a ride or a run I have, saves it.
 * A file [dropped] on the window is read at once ([onDroppedTaken] then forgets it). Garmin and Polar, where the host
 * offers them and they are not connected, as rows that open their place in the settings ([onConnect]).
 */
export function ImportScreen({
  owners,
  version = null,
  dropped = null,
  onDroppedTaken = () => {},
  active = true,
  onBack,
  onImported,
  onChanged = onImported,
  onOpenRun,
  onConnect = () => {},
}: {
  owners: Owners;
  /** The map's view version: the run summary's steal bonus is asked for again when it changes (a join, say). */
  version?: unknown;
  dropped?: DroppedFile | null;
  onDroppedTaken?: () => void;
  /** The screen shows (not hidden under a run's detail): the Garmin and Polar cards ask the server only then. */
  active?: boolean;
  onBack: () => void;
  onImported: () => void;
  /** Runs came in by Garmin or Polar (by hand, or a check that ended): the map and the story views follow. */
  onChanged?: () => void;
  /** The run's detail, from its summary. */
  onOpenRun: (runId: string) => void;
  /** "Connect Garmin" or "Connect Polar": the settings at that section. */
  onConnect?: (section: "garmin" | "polar") => void;
}) {
  const [step, setStep] = useState<Step>({ kind: "choose", error: null });
  const input = useRef<HTMLInputElement>(null);
  const garmin = useGarmin(active && step.kind !== "summary", onChanged);
  const polar = usePolar(active && step.kind !== "summary", onChanged);

  const upload = async (preview: GpxPreviewDto) => {
    setStep({ kind: "working" });
    try {
      const result = await api.uploadRun(preview.run!);
      if (result.deleted) {
        setStep({ kind: "choose", error: "You deleted this run, so it can't be imported again" });
        return;
      }
      onImported();
      setStep({ kind: "summary", summary: { preview, result } });
    } catch (e) {
      setStep({ kind: "choose", error: importErrorText(e) });
    }
  };

  const read = async (file: File, again = false) => {
    setStep({ kind: "working" });
    let preview: GpxPreviewDto;
    try {
      preview = await api.importGpx(file, again);
    } catch (e) {
      setStep({ kind: "choose", error: importErrorText(e, true) });
      return;
    }
    if (preview.deletedBefore && !again) {
      setStep({ kind: "confirm", preview, questions: [DELETED_CONFIRM], again: file });
      return;
    }
    if (!preview.run) {
      setStep({ kind: "choose", error: gpxRefusalText(preview.refusal ?? "") });
      return;
    }
    // On the server already: sending it again is harmless and brings its summary back
    if (preview.alreadyImported) {
      await upload(preview);
      return;
    }
    const questions: string[] = [];
    if (preview.rideKmh != null) questions.push(`This looks like a ride (${preview.rideKmh} km/h). Import anyway?`);
    if (preview.overlapsRunId) {
      // When the run I have started: from my runs, if the server lists it
      const mine = await api
        .myView()
        .then((v) => v.runs.find((r) => r.runId === preview.overlapsRunId))
        .catch(() => undefined);
      questions.push(
        mine
          ? `You already have a run at this time (${formatRunTime(mine.startedAtMs)}). Import anyway?`
          : "You already have a run at this time. Import anyway?",
      );
    }
    if (questions.length) setStep({ kind: "confirm", preview, questions });
    else await upload(preview);
  };

  useEffect(() => {
    if (!dropped) return;
    onDroppedTaken();
    // One file at a time: a drop while one is read is left out
    if (step.kind !== "working") void read(dropped.file);
  }, [dropped?.n]);

  if (step.kind === "summary") {
    return (
      <RunSummary summary={step.summary} owners={owners} version={version} onDone={onBack} onOpenRun={onOpenRun} />
    );
  }

  return (
    <Screen title="Import a run" onBack={onBack}>
      <section class="card import-card">
        <h2>
          <Icon name="file" size={22} /> GPX file
        </h2>
        <p class="secondary">Export a GPX from your watch or running app.</p>
        <input
          ref={input}
          type="file"
          accept=".gpx,application/gpx+xml,application/octet-stream,*/*"
          class="hidden-input"
          onChange={(e) => {
            const file = e.currentTarget.files?.[0];
            e.currentTarget.value = "";
            if (file) void read(file);
          }}
        />
        {step.kind === "confirm" ? (
          <div class="confirm">
            {step.questions.map((q) => (
              <p key={q}>
                <strong>{q}</strong>
              </p>
            ))}
            <div class="card-actions">
              <button class="secondary-button" onClick={() => setStep({ kind: "choose", error: null })}>
                Cancel
              </button>
              <button
                class="primary-button"
                onClick={() => void (step.again ? read(step.again, true) : upload(step.preview))}
              >
                Import
              </button>
            </div>
          </div>
        ) : (
          <div class="drop-zone">
            <button class="primary-button" disabled={step.kind === "working"} onClick={() => input.current?.click()}>
              {step.kind === "working" ? "Importing…" : "Choose a GPX file"}
            </button>
            <span class="drop-label secondary small">or drop it here</span>
          </div>
        )}
        {step.kind === "choose" && step.error ? (
          <p class="field-error" role="alert">
            {step.error}
          </p>
        ) : null}
      </section>
      <GarminCard
        garmin={garmin}
        disabled={step.kind === "working"}
        onOpenRun={onOpenRun}
        onImported={(a, result) => {
          onChanged();
          setStep({
            kind: "summary",
            summary: { preview: { distanceM: a.distanceM, durationMs: Math.max(0, a.endMs - a.startMs) }, result },
          });
        }}
      />
      <PolarCard
        polar={polar}
        disabled={step.kind === "working"}
        onOpenRun={onOpenRun}
        onImported={(e, result) => {
          onChanged();
          setStep({
            kind: "summary",
            summary: { preview: { distanceM: e.distanceM, durationMs: Math.max(0, e.endMs - e.startMs) }, result },
          });
        }}
      />
      {garminConnectable(garmin.state) || polarConnectable(polar.state) ? (
        <section class="card list">
          {garminConnectable(garmin.state) ? (
            <button class="list-row" onClick={() => onConnect("garmin")}>
              <Icon name="import" size={22} />
              <strong class="grow">Connect Garmin</strong>
              <Icon name="chevron_end" size={20} />
            </button>
          ) : null}
          {polarConnectable(polar.state) ? (
            <button class="list-row" onClick={() => onConnect("polar")}>
              <Icon name="import" size={22} />
              <strong class="grow">Connect Polar</strong>
              <Icon name="chevron_end" size={20} />
            </button>
          ) : null}
        </section>
      ) : null}
    </Screen>
  );
}

/** Below this the "already yours" line would read 0.00 ha. */
const ALREADY_OWNED_MIN_M2 = 50;

/**
 * "Run imported": the land claimed, from whom (with a "+12 steal" chip for the steal bonus it paid), shared with whom, the loops; or that no
 * loop closed.
 */
function RunSummary({
  summary,
  owners,
  version,
  onDone,
  onOpenRun,
}: {
  summary: Summary;
  owners: Owners;
  version: unknown;
  onDone: () => void;
  onOpenRun: (runId: string) => void;
}) {
  const { preview, result } = summary;
  const loops = result.loops;
  const gained = result.gainedM2 ?? 0;
  const already = Math.max(0, (result.claimM2 ?? 0) - gained);
  const claimed = loops > 0;
  const allYours = claimed && gained < ALREADY_OWNED_MIN_M2 && already >= ALREADY_OWNED_MIN_M2;
  const taken = Object.entries(result.takenFrom ?? {}).sort((a, b) => b[1] - a[1]);
  const shared = result.sharedWith ?? [];
  // The upload's answer carries no steal bonus: the run's detail does
  const { data: detail } = useView<RunDetailDto>(claimed && taken.length ? paths.run(result.runId) : null, version);
  const steal = stealEffect(detail?.stealPoints);
  const stats = [
    preview.distanceM != null ? `${formatKm(preview.distanceM)} km` : null,
    formatDuration(preview.durationMs ?? 0),
    `${loops} ${loops === 1 ? "loop" : "loops"}`,
  ]
    .filter((x) => x != null)
    .join(" · ");
  return (
    <Screen title="Run imported" onBack={onDone}>
      <section class="summary">
        {preview.alreadyImported ? <span class="tag already">Already imported</span> : null}
        {!claimed ? (
          <h2 class="summary-headline">No loop closed</h2>
        ) : allYours ? (
          <h2 class="summary-big">All yours already</h2>
        ) : (
          <h2 class="summary-big">+{formatHa(gained)} ha</h2>
        )}
        <p>{stats}</p>
        {!claimed ? <p class="secondary">Come back within 50 m of your track to claim the land inside.</p> : null}
        {claimed && already >= ALREADY_OWNED_MIN_M2 && !allYours ? (
          <p class="secondary">Already yours: {formatHa(already)} ha</p>
        ) : null}
        {taken.length ? (
          <>
            <h3 class="facts-heading facts-heading-row">
              Taken from
              {steal ? <EffectChip effect={steal} /> : null}
            </h3>
            {taken.map(([id, m2]) => {
              const o = owners.resolve(id);
              return (
                <p key={id} class="fact-row">
                  <span class="dot" style={{ background: o.color.base }} />
                  <span class="grow">{o.name}</span>
                  <strong>{formatHa(m2)} ha</strong>
                </p>
              );
            })}
          </>
        ) : null}
        {shared.length ? (
          <>
            <h3 class="facts-heading">Shared with</h3>
            <p class="fact-row">
              {shared.map((id) => (
                <span key={id} class="dot" style={{ background: owners.resolve(id).color.base }} />
              ))}
              <span class="grow">{joinNames(shared.map((id) => owners.resolve(id).name))}</span>
              <strong>{formatHa(result.sharedM2 ?? 0)} ha</strong>
            </p>
          </>
        ) : null}
        {claimed ? (
          <button class="secondary-button" onClick={() => onOpenRun(result.runId)}>
            Show run
          </button>
        ) : null}
        <button class="primary-button" onClick={onDone}>
          Done
        </button>
      </section>
    </Screen>
  );
}
