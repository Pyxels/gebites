import { paths } from "../api";
import { EffectChip, RunPill, Screen } from "../components";
import { formatHa, formatRunTime, joinNames, runSourceText, stealEffect } from "../format";
import type { Owners } from "../owners";
import type { MyViewDto } from "../types";
import { myRunRows } from "../runActions";
import { useView } from "../view";

/**
 * "My runs" (from the Run menu): my runs on the server, newest first, those without land ("No loop") too, so they can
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
        <div class="menu-group">
          {rows.map((row) => {
            const r = row.run;
            const claim = row.claimed ? row.run : null;
            const steal = claim ? stealEffect(claim.stealPoints) : null;
            return (
              <button
                key={r.runId}
                class="list-row"
                onClick={() => onOpen(r.runId)}
                aria-label={`Show run of ${formatRunTime(r.startedAtMs)}`}
              >
                <span class="grow">
                  <strong>{formatRunTime(r.startedAtMs)}</strong>
                  <span class="secondary small">
                    {claim ? "" : "No loop · "}
                    {runSourceText(r.imported, r.source)}
                  </span>
                  {claim && (claim.sharedWith.length || claim.closedM2 || steal) ? (
                    <span class="pills">
                      {claim.sharedWith.length ? (
                        <RunPill text={`with ${joinNames(claim.sharedWith.map((id) => owners.resolve(id).name))}`} />
                      ) : null}
                      {claim.closedM2 ? <RunPill text="closed by hand" /> : null}
                      {steal ? <EffectChip effect={steal} /> : null}
                    </span>
                  ) : null}
                </span>
                {claim ? (
                  <strong class="menu-amount">{formatHa(claim.claimM2 + (claim.closedM2 ?? 0))} ha</strong>
                ) : null}
              </button>
            );
          })}
        </div>
      )}
    </Screen>
  );
}
