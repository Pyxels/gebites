import { useEffect, useLayoutEffect, useRef, useState } from "preact/hooks";
import { api, ApiError, CLAIM_FAILED_TEXT, isClaimFailed, paths } from "../api";
import { FigureText, Icon, OverlappingBadges, OwnerBadge, Screen } from "../components";
import { formatDistance, formatDuration, formatHa, formatKm, formatRunTime, joinNames, stealEffect } from "../format";
import type { Owners } from "../owners";
import { GpxRefusals, type GpxPreviewDto, type RunDetailDto, type UploadResult } from "../types";
import { useView } from "../view";
import { garminConnectable } from "../garmin";
import { nextAfterPreview, type GpxAnswers } from "../gpxImport";
import { polarConnectable } from "../polar";
import { GarminCard, useGarmin } from "./Garmin";
import { PolarCard, usePolar } from "./Polar";
import { RunActionButtons, RunActionSheets, useRunActions } from "./RunDetail";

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
  if (isClaimFailed(e)) return CLAIM_FAILED_TEXT;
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
  /** The [questions] on [file]; Import reads it anew with [answers]: the same run may have come in meanwhile. */
  | { kind: "confirm"; file: File; answers: GpxAnswers; questions: string[] }
  | { kind: "summary"; summary: Summary };

/**
 * Import a GPX file: the server reads it, asks "Import anyway?" when it looks like a ride or a run I have, saves it.
 * One I imported another way already opens that run instead.
 * A file [dropped] on the window is read at once ([onDroppedTaken] then forgets it). Garmin and Polar, where the host
 * offers them and they are not connected, as rows that open their place in Import settings ([onConnect]).
 */
export function ImportScreen({
  owners,
  version = null,
  dropped = null,
  onDroppedTaken = () => {},
  active = true,
  onBack,
  onDone,
  onImported,
  onChanged = onImported,
  onOpenRun,
  onConnect = () => {},
  toast = () => {},
}: {
  owners: Owners;
  /** The map's view version: the run summary's steal bonus is asked for again when it changes (a join, say). */
  version?: unknown;
  dropped?: DroppedFile | null;
  onDroppedTaken?: () => void;
  /** The screen shows (not hidden under a run's detail): the Garmin and Polar cards ask the server only then. */
  active?: boolean;
  onBack: () => void;
  /** Done with an imported run: the map, which shows its land. */
  onDone: () => void;
  onImported: () => void;
  /** Runs came in by Garmin or Polar (by hand, or a check that ended): the map and the story views follow. */
  onChanged?: () => void;
  /** The run's detail, from its summary or when I imported it already. */
  onOpenRun: (runId: string) => void;
  /** "Connect Garmin" or "Connect Polar": Import settings at that section. */
  onConnect?: (section: "garmin" | "polar") => void;
  /** How an action on the run's summary went ("Loop closed: +0.62 ha"), or that I imported the run already. */
  toast?: (text: string) => void;
}) {
  const [step, setStep] = useState<Step>({ kind: "choose", error: null });
  const input = useRef<HTMLInputElement>(null);
  const garmin = useGarmin(active && step.kind !== "summary", onChanged);
  const polar = usePolar(active && step.kind !== "summary", onChanged);

  // Whether the screen shows right now, for an answer that comes after it was left
  const shown = useRef(false);
  useLayoutEffect(() => {
    shown.current = active;
    return () => {
      shown.current = false;
    };
  }, [active]);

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

  const read = async (file: File, answers: GpxAnswers = {}) => {
    setStep({ kind: "working" });
    let preview: GpxPreviewDto;
    try {
      preview = await api.importGpx(file, answers.again);
    } catch (e) {
      setStep({ kind: "choose", error: importErrorText(e, true) });
      return;
    }
    const next = nextAfterPreview(preview, answers);
    switch (next.kind) {
      case "askAgain":
        setStep({ kind: "confirm", file, answers: { ...answers, again: true }, questions: [DELETED_CONFIRM] });
        return;
      case "refused":
        setStep({ kind: "choose", error: gpxRefusalText(preview.refusal ?? "") });
        return;
      case "open":
        setStep({ kind: "choose", error: null });
        toast("You already imported this run");
        // Import was left meanwhile: nothing opens over what is there now
        if (shown.current) onOpenRun(next.runId);
        return;
      case "upload":
        await upload(preview);
        return;
    }
    const questions: string[] = [];
    if (preview.rideKmh != null) questions.push(`This looks like a ride (${preview.rideKmh} km/h). Import anyway?`);
    if (preview.overlapsRunId) {
      // When the run I have started: from my runs, if the server lists it
      const mine = await api
        .myView()
        .then((v) => [...v.runs, ...(v.unclaimed ?? [])].find((r) => r.runId === preview.overlapsRunId))
        .catch(() => undefined);
      questions.push(
        mine
          ? `You already have a run at this time (${formatRunTime(mine.startedAtMs)}). Import anyway?`
          : "You already have a run at this time. Import anyway?",
      );
    }
    setStep({ kind: "confirm", file, answers: { ...answers, confirmed: true }, questions });
  };

  useEffect(() => {
    if (!dropped) return;
    onDroppedTaken();
    // One file at a time: a drop while one is read is left out
    if (step.kind !== "working") void read(dropped.file);
  }, [dropped?.n]);

  if (step.kind === "summary") {
    return (
      <RunSummary
        summary={step.summary}
        owners={owners}
        version={version}
        toast={toast}
        onChanged={onChanged}
        onDone={onDone}
        onOpenRun={onOpenRun}
      />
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
            <div class="button-pair">
              <button class="tint-button" onClick={() => setStep({ kind: "choose", error: null })}>
                Cancel
              </button>
              <button class="big-button" onClick={() => void read(step.file, step.answers)}>
                Import
              </button>
            </div>
          </div>
        ) : (
          <div class="drop-zone">
            <button class="big-button" disabled={step.kind === "working"} onClick={() => input.current?.click()}>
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
        <section class="menu-group">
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

/** The numbers a run's summary shows. */
interface SummaryFacts {
  loops: number;
  claim: number;
  gained: number;
  /** Player id and hectares, most first. */
  taken: [string, number][];
  shared: string[];
  sharedM2: number;
}

function factsOfUpload(r: UploadResult): SummaryFacts {
  return {
    loops: r.loops,
    claim: r.claimM2 ?? 0,
    gained: r.gainedM2 ?? 0,
    taken: Object.entries(r.takenFrom ?? {}).sort((a, b) => b[1] - a[1]),
    shared: r.sharedWith ?? [],
    sharedM2: r.sharedM2 ?? 0,
  };
}

function factsOfDetail(d: RunDetailDto): SummaryFacts {
  return {
    loops: d.loops ?? 0,
    claim: d.claimM2 ?? 0,
    gained: d.gainedM2 ?? 0,
    taken: (d.takenFrom ?? []).map((t): [string, number] => [t.playerId, t.m2]),
    shared: d.sharedWith ?? [],
    sharedM2: d.sharedM2 ?? 0,
  };
}

/**
 * "Run imported": the land claimed, from whom (with a "+12 steal" chip for the steal bonus it paid), shared with whom
 * (a dispute per partner group), the loops; or that no loop closed. Then the run's actions as on its detail ("Ran with
 * someone?", "Close the loop" while offered), Show run and Done. Once its loop is closed here, it shows the run's
 * detail's numbers, which count the land the line back added.
 */
function RunSummary({
  summary,
  owners,
  version,
  toast,
  onChanged,
  onDone,
  onOpenRun,
}: {
  summary: Summary;
  owners: Owners;
  version: unknown;
  toast: (text: string) => void;
  onChanged: () => void;
  onDone: () => void;
  onOpenRun: (runId: string) => void;
}) {
  const { preview, result } = summary;
  // Its steal bonus, disputes and close offer come from the run's detail, not the upload's answer
  const { data: cached, error, reload } = useView<RunDetailDto>(paths.run(result.runId), version);
  // Deleted from its detail meanwhile: nothing more to do with it here
  const deleted = error?.status === 404;
  const detail = deleted ? undefined : cached;
  const actions = useRunActions(result.runId, { toast, changed: onChanged, reload, onDeleted: onDone });
  const closed = detail?.closed;
  // Closed or disputed since: the detail's numbers (with the line back's land, or run alone), else the upload's
  const facts = detail && (closed || detail.disputedKeeper) ? factsOfDetail(detail) : factsOfUpload(result);
  const { loops, gained, taken, shared } = facts;
  const already = Math.max(0, facts.claim - gained);
  const claimed = loops > 0 || !!closed;
  const allYours = claimed && gained < ALREADY_OWNED_MIN_M2 && already >= ALREADY_OWNED_MIN_M2;
  const steal = stealEffect(detail?.stealPoints);
  const figures = [
    ...(preview.distanceM != null ? [{ value: formatKm(preview.distanceM), label: "km" }] : []),
    { value: formatDuration(preview.durationMs ?? 0), label: "time" },
    { value: String(loops), label: loops === 1 ? "loop" : "loops" },
  ];
  return (
    <Screen title="Run imported" onBack={onDone}>
      <section class="summary">
        {preview.alreadyImported ? <span class="tag already">Already imported</span> : null}
        {!claimed ? (
          <h2 class="run-claimed">No loop closed</h2>
        ) : allYours ? (
          <h2 class="run-claimed">All yours already</h2>
        ) : (
          <h2 class="run-claimed">
            <span>+{formatHa(gained)}</span> ha
          </h2>
        )}
        <div class="figures">
          {figures.map((f) => (
            <FigureText key={f.label} figure={f} />
          ))}
        </div>
        {!claimed ? (
          <p class="secondary">Come back within 50 m of your track. Only land at least 20 m wide counts.</p>
        ) : null}
        {closed ? (
          <p class="secondary">
            {closed.lineM != null
              ? `Loop closed by hand · ${formatDistance(closed.lineM)} back · +${formatHa(closed.addedM2)} ha`
              : `Loop closed by hand · +${formatHa(closed.addedM2)} ha`}
          </p>
        ) : null}
        {claimed && already >= ALREADY_OWNED_MIN_M2 && !allYours ? (
          <p class="secondary">Already yours: {formatHa(already)} ha</p>
        ) : null}
        {taken.length || shared.length ? (
          <div class="run-facts">
            {taken.map(([id, m2]) => {
              const o = owners.resolve(id);
              return (
                <div key={id} class="fact-row">
                  <OwnerBadge owner={o} size={34} />
                  <span class="grow">
                    <span>Taken from {o.name}</span>
                    {steal && taken.length === 1 ? <span class="bonus-text">{steal.text}</span> : null}
                  </span>
                  <strong>{formatHa(m2)} ha</strong>
                </div>
              );
            })}
            {steal && taken.length > 1 ? (
              <div class="fact-row">
                <span class="grow">Steal bonus</span>
                <span class="bonus-text">{steal.text}</span>
              </div>
            ) : null}
            {shared.length ? (
              <div class="fact-row">
                <OverlappingBadges owners={shared.map((id) => owners.resolve(id))} size={34} />
                <span class="grow">Shared with {joinNames(shared.map((id) => owners.resolve(id).name))}</span>
                <strong>{formatHa(facts.sharedM2)} ha</strong>
              </div>
            ) : null}
          </div>
        ) : null}
        {detail?.disputedKeeper ? (
          <p class="secondary">
            {owners.resolve(detail.disputedKeeper).isMe
              ? "Run alone now: you keep the overlap"
              : `Run alone now: ${owners.resolve(detail.disputedKeeper).name} keeps the overlap`}
          </p>
        ) : null}
        {detail ? <RunActionButtons run={detail} owners={owners} busy={actions.busy} onAsk={actions.setAsk} /> : null}
        {deleted ? <p class="secondary">Deleted</p> : null}
        <div class="button-pair">
          {/* Any run of mine on the server opens, with or without land: to close it later or delete it */}
          {deleted ? null : (
            <button class="tint-button" onClick={() => onOpenRun(result.runId)}>
              Show run
            </button>
          )}
          <button class="big-button" onClick={onDone}>
            Done
          </button>
        </div>
      </section>
      {detail ? <RunActionSheets run={detail} owners={owners} actions={actions} /> : null}
    </Screen>
  );
}
