// A run's detail over the map, mine or another player's (the app's RunDetailScreen and OtherRunDetailScreen): its
// land in pastel and its track in its runner's colour while all other land dims, and a card with its facts. On my
// run: Delete, "Close the loop", disputes, "Ran with someone?" and the join requests about it; on another's only
// "we didn't run together" when I ran it with them.
import { useEffect, useMemo, useRef, useState } from "preact/hooks";
import { api, ApiError, paths } from "../api";
import { ConfirmSheet, EffectChip, MapPanel, OverlappingBadges, OwnerBadge, RunPill } from "../components";
import {
  formatClock,
  formatDay,
  formatDistance,
  formatDuration,
  formatHa,
  formatKm,
  formatPace,
  formatRunTime,
  joinNames,
  runSourceText,
  stealEffect,
} from "../format";
import { useEscape } from "../keys";
import { boundsOf, NO_OVERLAY, outerPoints, trackLines, type Overlay } from "../map/features";
import type { Owner, Owners } from "../owners";
import type { CloseOfferDto, DisputeDto, JoinRequestDto, LonLat, RunDetailDto } from "../types";
import { CloseRefusals } from "../types";
import { useView } from "../view";
import { useNow, useOverlay, useTrack, type MapContext } from "./mapContext";

const namesOf = (owners: Owner[]) => joinNames(owners.map((o) => o.name));

/** Something asked of the server for this run, and its confirmation sheet. */
type Ask =
  | { kind: "delete" }
  | { kind: "close"; offer: CloseOfferDto }
  | { kind: "dispute"; dispute: DisputeDto }
  | { kind: "join" }
  | null;

export function RunDetail({
  ctx,
  runId,
  onBack,
  onHome,
}: {
  ctx: MapContext;
  runId: string;
  onBack: () => void;
  onHome: () => void;
}) {
  const { world, toast } = ctx;
  const { owners } = world;
  const { data: run, error, reload } = useView<RunDetailDto>(paths.run(runId), world.version);
  const track = useTrack(runId, world.version);
  const [ask, setAsk] = useState<Ask>(null);
  const [busy, setBusy] = useState(false);

  // Deleted meanwhile (or never there): the detail closes
  useEffect(() => {
    if (error?.status === 404) {
      toast("This run is no longer there");
      onBack();
    }
  }, [error]);

  const runner = run ? owners.resolve(run.runner) : null;
  const closeLine: LonLat[] | null = ask?.kind === "close" && ask.offer.line?.length ? ask.offer.line : null;
  const overlay = useMemo<Overlay>(() => {
    if (!run || !runner) return { ...NO_OVERLAY, bright: [], hideMyRuns: true };
    const lines = track ? trackLines(track) : null;
    return {
      bright: [],
      focus: run.land?.length ? { polygons: run.land, color: runner.color } : null,
      selected: null,
      track:
        lines || closeLine
          ? {
              segments: lines?.segments ?? [],
              closeLine: closeLine ?? lines?.closeLine ?? null,
              color: runner.color.base,
            }
          : null,
      hideMyRuns: true,
    };
  }, [run, track, closeLine?.[0]?.[0], runner?.color.base]);
  useOverlay(ctx, overlay);

  // The camera frames its land, and again with its track once that is there
  const framed = useRef<string | null>(null);
  useEffect(() => {
    if (!run) return;
    const key = `${runId}:${track ? 1 : 0}`;
    if (framed.current === key) return;
    framed.current = key;
    const points = [...outerPoints(run.land ?? [])];
    if (track) for (const p of track.points) points.push([p.lon, p.lat]);
    ctx.fit(boundsOf(points));
  }, [run, track]);

  const done = (text: string) => {
    toast(text);
    setAsk(null);
    setBusy(false);
    // Its track (the line back), its land and every list of runs change: all asked anew
    world.changed();
    reload();
  };
  const failed = (text: string) => {
    toast(text);
    setBusy(false);
  };
  const offline = (e: unknown) => !(e instanceof ApiError) || e.network || e.status >= 500;

  const doDelete = async () => {
    setBusy(true);
    try {
      await api.deleteRun(runId);
      toast("Run deleted");
      setAsk(null);
      setBusy(false);
      world.changed();
      onBack();
    } catch (e) {
      if (offline(e)) failed("Deleting a run needs a connection. Try again when you are online.");
      else if (e instanceof ApiError && e.code === "delete_closed")
        failed("Too late: runs can only be deleted for 7 days, until their month is final");
      else failed(e instanceof ApiError && e.message ? e.message : "The run could not be deleted");
    }
  };

  const doClose = async () => {
    setBusy(true);
    try {
      const result = await api.closeRun(runId);
      done(`Loop closed: +${formatHa(result.claimM2)} ha`);
    } catch (e) {
      const code = e instanceof ApiError ? e.code : "";
      if (offline(e)) failed("Closing a loop needs the server, which could not be reached. Try again later.");
      else if (code === CloseRefusals.CLOSE_CLOSED)
        failed("Runs can only be closed for 7 days, until their month is final");
      else if (code === CloseRefusals.NOTHING_TO_CLOSE) failed("The line back adds no land");
      else if (code === CloseRefusals.RUN_DELETED) failed("This run was deleted.");
      else failed("Closing the loop failed");
      setAsk(null);
      reload();
    }
  };

  const doDispute = async (d: DisputeDto) => {
    setBusy(true);
    try {
      await api.voidLink(d.seq);
      done("Your runs count as run alone now");
    } catch (e) {
      if (e instanceof ApiError && e.code === "dispute_closed")
        failed("Too late: shared land can only be disputed for 24 hours, and not once its month is final");
      else failed("That did not work. Try again later.");
      setAsk(null);
    }
  };

  const doAskJoin = async (fromClaimSeq: number, toClaimSeq: number) => {
    setBusy(true);
    try {
      await api.proposeJoin({ fromClaimSeq, toClaimSeq });
      done("Request sent");
    } catch (e) {
      if (offline(e)) failed("That did not work. Try again later.");
      else failed("Asked already, or these runs cannot be joined");
      setAsk(null);
      reload();
    }
  };

  const answerJoin = async (r: JoinRequestDto, accept: boolean) => {
    setBusy(true);
    try {
      if (accept) await api.acceptJoin(r.id);
      else await api.declineJoin(r.id);
      done(accept ? "Accepted: the runs are shared now" : "Declined");
    } catch (e) {
      if (e instanceof ApiError && (e.code === "request_closed" || e.code === "not_candidate"))
        failed("This request is no longer open");
      else failed("That did not work. Try again later.");
      reload();
    }
  };

  const head = runner ? (
    run?.mine ? (
      <strong class="card-title">Run of {formatDay(run.startedAtMs)}</strong>
    ) : (
      <span class="owner-line">
        <OwnerBadge owner={runner} />
        <strong class="card-title">{runner.isMe ? "Your run" : `${runner.name}'s run`}</strong>
      </span>
    )
  ) : (
    <strong class="card-title">Run</strong>
  );

  return (
    <>
      <MapPanel
        wide={ctx.asPanel}
        label="Run detail"
        head={head}
        onClose={onHome}
        onBack={onBack}
        cardRef={ctx.cardRef}
        scroll
      >
        {!run || !runner ? (
          <p class="secondary">{error ? "This run could not be loaded." : "Loading…"}</p>
        ) : (
          <DetailBody
            run={run}
            runner={runner}
            owners={owners}
            received={world.joinRequests}
            trackMissing={track === null}
            trackLoading={track === undefined}
            busy={busy}
            onAsk={setAsk}
            onAnswer={(r, yes) => void answerJoin(r, yes)}
          />
        )}
      </MapPanel>
      {run && ask?.kind === "delete" ? (
        <ConfirmSheet
          title="Delete this run?"
          confirm="Delete"
          danger
          busy={busy}
          onConfirm={() => void doDelete()}
          onCancel={() => setAsk(null)}
        >
          <p>
            For a run that should not count, such as a bike ride imported by mistake. Land it claimed goes back to the
            players who held it, as if the run never happened. Runs can be deleted for 7 days after upload, until their
            month is final (two days after it ends).{run.closed ? " A loop closed by hand goes too." : ""} This can't be
            undone.
          </p>
        </ConfirmSheet>
      ) : null}
      {ask?.kind === "close" ? (
        <ConfirmSheet
          title="Close the loop?"
          confirm="Close"
          busy={busy}
          onConfirm={() => void doClose()}
          onCancel={() => setAsk(null)}
        >
          <p>
            {ask.offer.toRunStart === false
              ? `This run ended ${formatDistance(ask.offer.lineM ?? 0)} from where its last part began, after a pause. Closing it counts as if you had run straight back there and adds ${formatHa(ask.offer.addedM2 ?? 0)} ha, claimed as of now.`
              : `This run ended ${formatDistance(ask.offer.lineM ?? 0)} from its start. Closing it counts as if you had run straight back and adds ${formatHa(ask.offer.addedM2 ?? 0)} ha, claimed as of now.`}{" "}
            Land others took from this run meanwhile stays theirs. Only for a run that really came back, for example
            when your watch started late. It can't be undone; deleting the run removes it too.
          </p>
        </ConfirmSheet>
      ) : null}
      {ask?.kind === "dispute" ? (
        <ConfirmSheet
          title="Didn't run together?"
          confirm="Not together"
          busy={busy}
          onConfirm={() => void doDispute(ask.dispute)}
          onCancel={() => setAsk(null)}
        >
          <p>{disputeText(ask.dispute, owners)}</p>
        </ConfirmSheet>
      ) : null}
      {run?.askJoin && ask?.kind === "join" ? (
        <JoinSheet
          run={run}
          owners={owners}
          busy={busy}
          onAsk={(seq) => void doAskJoin(run.askJoin!.claimSeq, seq)}
          onCancel={() => setAsk(null)}
        />
      ) : null}
    </>
  );
}

function disputeText(d: DisputeDto, owners: Owners): string {
  if (!d.keeper) return "Then both runs count as run alone, from the start, and points are counted again.";
  const keeper = owners.resolve(d.keeper);
  return keeper.isMe
    ? "Then both runs count as run alone, from the start: you keep the overlap, and points are counted again."
    : `Then both runs count as run alone, from the start: ${keeper.name} keeps the overlap, and points are counted again.`;
}

function DetailBody({
  run,
  runner,
  owners,
  received,
  trackMissing,
  trackLoading,
  busy,
  onAsk,
  onAnswer,
}: {
  run: RunDetailDto;
  received: JoinRequestDto[];
  runner: Owner;
  owners: Owners;
  trackMissing: boolean;
  trackLoading: boolean;
  busy: boolean;
  onAsk: (ask: Ask) => void;
  onAnswer: (r: JoinRequestDto, accept: boolean) => void;
}) {
  const now = useNow();
  const mine = run.mine === true;
  const loops = run.loops ?? 0;
  const claimed = run.claimSeq != null && (loops > 0 || run.closed);
  const pace = run.paceMsPerKm != null ? `Pace ${formatPace(run.paceMsPerKm)}` : null;
  const paused = (run.pausedMs ?? 0) > 0 ? `paused ${formatDuration(run.pausedMs!)}` : null;
  const taken = run.takenFrom ?? [];
  const steal = stealEffect(run.stealPoints);
  const shared = (run.sharedWith ?? []).map((id) => owners.resolve(id));
  const disputes = shared.length
    ? (run.disputes ?? []).filter((d) => d.disputable && (d.untilMs == null || now < d.untilMs))
    : [];
  // My requests sent about this run come with it; those addressed to me only from `GET /join-requests`
  const outgoing = (run.joinRequests ?? []).filter((r) => r.status !== "accepted");
  const incoming = mine
    ? received.filter(
        (r) =>
          r.status === "open" &&
          now < r.expiresAtMs &&
          r.toClaimSeq === run.claimSeq &&
          owners.resolve(r.toPlayerId).isMe,
      )
    : [];
  const deletable = mine && run.deleteUntilMs != null && now < run.deleteUntilMs;
  const close =
    mine && run.close?.possible && (run.close.untilMs == null || now < run.close.untilMs) ? run.close : null;
  const askJoin = mine && run.askJoin ? run.askJoin : null;
  return (
    <div class="detail">
      {!mine ? <p class="detail-day">Run of {formatDay(run.startedAtMs)}</p> : null}
      <p class="secondary detail-times">
        {formatClock(run.startedAtMs)} – {formatClock(run.endedAtMs)}
      </p>
      {claimed ? (
        <p class="detail-claimed">{formatHa(run.claimM2 ?? 0)} ha claimed</p>
      ) : (
        <p class="detail-headline">No loop closed</p>
      )}
      <p>
        {formatKm(run.distanceM ?? 0)} km · {formatDuration(run.movingMs ?? 0)}
        {mine || loops ? ` · ${loops} ${loops === 1 ? "loop" : "loops"}` : ""}
      </p>
      {pace || paused ? <p class="secondary small">{[pace, paused].filter(Boolean).join(" · ")}</p> : null}
      {trackMissing ? <p class="secondary small">The route is not available</p> : null}
      {trackLoading && !mine ? <p class="secondary small">Loading the route…</p> : null}
      {run.closed ? (
        <p class="secondary small">
          {run.closed.lineM != null
            ? `Loop closed by hand · ${formatDistance(run.closed.lineM)} back · +${formatHa(run.closed.addedM2)} ha`
            : `Loop closed by hand · +${formatHa(run.closed.addedM2)} ha`}
        </p>
      ) : null}
      {claimed ? (
        <p class="secondary small">
          {runner.isMe ? "Still yours" : `Still ${runner.name}'s`}: {formatHa(run.heldNowM2 ?? 0)} ha
        </p>
      ) : null}
      {mine ? (
        <div class="pills">
          <RunPill text={runSourceText(run.imported, run.source)} />
          <RunPill text="Uploaded" />
        </div>
      ) : null}
      {taken.length ? (
        <>
          <h3 class="facts-heading facts-heading-row">
            Taken from
            {steal ? <EffectChip effect={steal} /> : null}
          </h3>
          {taken.map((t) => {
            const o = owners.resolve(t.playerId);
            return (
              <div key={t.playerId} class="fact-row">
                <OwnerBadge owner={o} />
                <span class="grow">{o.name}</span>
                <strong>{formatHa(t.m2)} ha</strong>
              </div>
            );
          })}
        </>
      ) : null}
      {shared.length ? (
        <>
          <h3 class="facts-heading">Shared with</h3>
          <div class="fact-row">
            <OverlappingBadges owners={shared} />
            <span class="grow">{namesOf(shared)}</span>
            <strong>{formatHa(run.sharedM2 ?? 0)} ha</strong>
          </div>
        </>
      ) : null}
      {run.disputedKeeper ? (
        <p class="secondary small">
          {owners.resolve(run.disputedKeeper).isMe
            ? "Run alone now: you keep the overlap"
            : `Run alone now: ${owners.resolve(run.disputedKeeper).name} keeps the overlap`}
        </p>
      ) : null}
      {outgoing.map((r) => {
        const to = owners.resolve(r.toPlayerId).name;
        return (
          <p key={r.id} class="secondary small">
            {r.status === "declined"
              ? `${to} declined`
              : r.status === "expired"
                ? `Request to ${to} expired`
                : `Request sent to ${to}`}
          </p>
        );
      })}
      {incoming.map((r) => (
        <JoinRequestCard
          key={r.id}
          request={r}
          owners={owners}
          overlapM2={run.askJoin?.candidates.find((c) => c.seq === r.fromClaimSeq)?.overlapM2}
          myRunAtMs={run.startedAtMs}
          busy={busy}
          onAnswer={(yes) => onAnswer(r, yes)}
        />
      ))}
      {disputes.length || askJoin || close || deletable ? (
        <div class="card-actions detail-actions">
          {disputes.map((d) => (
            <button
              key={d.seq}
              class="text-button"
              disabled={busy}
              onClick={() => onAsk({ kind: "dispute", dispute: d })}
            >
              {disputes.length === 1
                ? "We didn't run together"
                : `Not with ${namesOf(d.partners.map((p) => owners.resolve(p)))}`}
            </button>
          ))}
          {askJoin ? (
            <button class="text-button" disabled={busy} onClick={() => onAsk({ kind: "join" })}>
              Ran with someone?
            </button>
          ) : null}
          {close ? (
            <button class="text-button" disabled={busy} onClick={() => onAsk({ kind: "close", offer: close })}>
              Close the loop
            </button>
          ) : null}
          {deletable ? (
            <button class="text-button danger-text" disabled={busy} onClick={() => onAsk({ kind: "delete" })}>
              Delete
            </button>
          ) : null}
        </div>
      ) : null}
    </div>
  );
}

/** "Lena says you ran together": Decline or Accept, on the map's notices and in my run's detail. */
export function JoinRequestCard({
  request,
  owners,
  overlapM2,
  myRunAtMs,
  busy,
  onAnswer,
}: {
  request: JoinRequestDto;
  owners: Owners;
  overlapM2?: number;
  myRunAtMs?: number;
  busy: boolean;
  onAnswer: (accept: boolean) => void;
}) {
  const from = owners.resolve(request.fromPlayerId);
  const meta = [
    myRunAtMs != null ? `Your run of ${formatRunTime(myRunAtMs)}` : null,
    overlapM2 != null ? `${formatHa(overlapM2)} ha overlap` : null,
  ]
    .filter(Boolean)
    .join(" · ");
  return (
    <div class="join-card" role="group" aria-label={`${from.name} says you ran together`}>
      <div class="fact-row">
        <OwnerBadge owner={from} />
        <span class="grow">
          <strong>{from.name} says you ran together</strong>
          {meta ? <span class="secondary small">{meta}</span> : null}
        </span>
      </div>
      <div class="card-actions">
        <button class="text-button" disabled={busy} onClick={() => onAnswer(false)}>
          Decline
        </button>
        <button class="text-button" disabled={busy} onClick={() => onAnswer(true)}>
          Accept
        </button>
      </div>
    </div>
  );
}

/** "Ran with someone?": the runs of others that may have been run with mine; Ask sends the request. */
function JoinSheet({
  run,
  owners,
  busy,
  onAsk,
  onCancel,
}: {
  run: RunDetailDto;
  owners: Owners;
  busy: boolean;
  onAsk: (seq: number) => void;
  onCancel: () => void;
}) {
  // While busy, Escape does nothing (rather than letting the screen behind go back)
  useEscape(busy ? () => {} : onCancel);
  const candidates = run.askJoin?.candidates ?? [];
  return (
    <div class="sheet-backdrop" onClick={(e) => e.target === e.currentTarget && !busy && onCancel()}>
      <div class="sheet" role="dialog" aria-label="Ran with someone?">
        <h2>Ran with someone?</h2>
        <p class="secondary">
          Did you run with one of them? They get asked and have 24 hours to say yes. Then you share the land your runs
          have in common.
        </p>
        {candidates.length === 0 ? (
          <p>Nobody else ran here around the same time.</p>
        ) : (
          <div class="candidates">
            {candidates.map((c) => {
              const o = owners.resolve(c.playerId);
              return (
                <div key={c.seq} class="fact-row">
                  <OwnerBadge owner={o} />
                  <span class="grow">
                    <span>{o.name}</span>
                    <span class="secondary small">
                      {formatRunTime(c.atMs)} · {formatHa(c.overlapM2)} ha overlap
                    </span>
                  </span>
                  <button class="text-button" disabled={busy} onClick={() => onAsk(c.seq)}>
                    Ask
                  </button>
                </div>
              );
            })}
          </div>
        )}
        <div class="sheet-actions">
          <button class="secondary-button" disabled={busy} onClick={onCancel}>
            Cancel
          </button>
        </div>
      </div>
    </div>
  );
}
