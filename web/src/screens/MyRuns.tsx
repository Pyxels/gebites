import { paths } from "../api";
import { EffectChip, RunPill, Screen } from "../components";
import { formatHa, formatRunTime, joinNames, runSourceText, stealEffect } from "../format";
import type { Owners } from "../owners";
import type { MyViewDto } from "../types";
import { useView } from "../view";

/** "My runs" (from the settings): my runs that claimed land, newest first; a tap opens the run's detail. */
export function MyRuns({
  owners,
  version,
  onBack,
  onOpen,
}: {
  owners: Owners;
  /** The map's last claim: the list is asked for again when it changes. */
  version: unknown;
  onBack: () => void;
  onOpen: (runId: string) => void;
}) {
  const { data, error } = useView<MyViewDto>(paths.me(), version);
  const runs = [...(data?.runs ?? [])].sort((a, b) => b.startedAtMs - a.startedAtMs);
  return (
    <Screen title="My runs" onBack={onBack}>
      <p class="secondary">Open a run to see it on the map, or to delete it.</p>
      <p class="secondary small">Runs without a loop are only on the device that recorded them.</p>
      {!data ? (
        <p class="secondary">{error ? "Your runs could not be loaded." : "Loading…"}</p>
      ) : runs.length === 0 ? (
        <p class="secondary">No runs with land yet.</p>
      ) : (
        runs.map((r) => {
          const land = r.claimM2 + (r.closedM2 ?? 0);
          const steal = stealEffect(r.stealPoints);
          return (
            <button
              key={r.runId}
              class="card run-card"
              onClick={() => onOpen(r.runId)}
              aria-label={`Show run of ${formatRunTime(r.startedAtMs)}`}
            >
              <strong>{formatRunTime(r.startedAtMs)}</strong>
              <span class="secondary small">
                {formatHa(land)} ha · {runSourceText(r.imported, r.source)}
              </span>
              {r.sharedWith.length || r.closedM2 || steal ? (
                <span class="pills">
                  {r.sharedWith.length ? (
                    <RunPill text={`with ${joinNames(r.sharedWith.map((id) => owners.resolve(id).name))}`} />
                  ) : null}
                  {r.closedM2 ? <RunPill text="closed by hand" /> : null}
                  {steal ? <EffectChip effect={steal} /> : null}
                </span>
              ) : null}
            </button>
          );
        })
      )}
    </Screen>
  );
}
