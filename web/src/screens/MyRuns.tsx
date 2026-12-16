import { paths } from "../api";
import { EffectChip, RunPill, Screen } from "../components";
import { formatHa, formatRunTime, joinNames, runSourceText, stealEffect } from "../format";
import type { Owners } from "../owners";
import type { MyViewDto } from "../types";
import { myRunRows } from "../runActions";
import { useView } from "../view";

/**
 * "My runs" (from the settings): my runs on the server, newest first, those without land ("No loop") too, so they can
 * still be closed by hand or deleted; a tap opens the run's detail.
 */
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
  const rows = myRunRows(data?.runs ?? [], data?.unclaimed);
  return (
    <Screen title="My runs" onBack={onBack}>
      {!data ? (
        <p class="secondary">{error ? "Your runs could not be loaded." : "Loading…"}</p>
      ) : rows.length === 0 ? (
        <p class="secondary">No runs yet.</p>
      ) : (
        rows.map((row) => {
          if (!row.claimed) {
            const r = row.run;
            return (
              <button
                key={r.runId}
                class="card run-card"
                onClick={() => onOpen(r.runId)}
                aria-label={`Show run of ${formatRunTime(r.startedAtMs)}`}
              >
                <strong>{formatRunTime(r.startedAtMs)}</strong>
                <span class="secondary small">No loop · {runSourceText(r.imported, r.source)}</span>
              </button>
            );
          }
          const r = row.run;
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
