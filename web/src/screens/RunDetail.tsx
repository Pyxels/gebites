// A run's detail over the map, mine or another player's (the app's RunDetailScreen and OtherRunDetailScreen): its
// land in pastel and its track in its runner's colour while all other land dims, and a card with its facts. On my
// run: Delete, "Close the loop", disputes, "Ran with someone?" and the join requests about it; on another's only
// "we didn't run together" when I ran it with them. The actions and their sheets ([useRunActions], [RunActionButtons],
// [RunActionSheets]) serve the run's summary after an import too.
import { useEffect, useMemo, useRef, useState } from "preact/hooks";
import { api, ApiError, CLAIM_FAILED_TEXT, isClaimFailed, paths } from "../api";
import { groupBonusText, runFigures, runOf } from "../cards";
import {
  ConfirmSheet,
  Face,
  FigureText,
  Icon,
  LandmarkBadge,
  MapPanel,
  OverlappingBadges,
  OwnerBadge,
} from "../components";
import {
  deleteRunText,
  deletionLine,
  formatDistance,
  formatHa,
  formatRunSpan,
  formatRunTime,
  formatShortDay,
  joinNames,
  runSourceLine,
  stealEffect,
} from "../format";
import { useEscape } from "../keys";
import { boundsOf, NO_OVERLAY, outerPoints, trackLines, type Overlay } from "../map/features";
import type { Owner, Owners } from "../owners";
import { reducedMotion } from "../playback";
import type { CloseOfferDto, DisputeDto, JoinRequestDto, LandmarkDto, LonLat, RunDetailDto } from "../types";
import { CloseRefusals } from "../types";
import { askJoinOffer, closeOffer, deletable, disputeLabel, openDisputes } from "../runActions";
import { useView } from "../view";
import type { World } from "../world";
import { FeedbackIconButton } from "./Feedback";
import { LandmarkPhoto } from "./LandmarkPhoto";
import { useNow, useOverlay, useTrack, type MapContext } from "./mapContext";

const namesOf = (owners: Owner[]) => joinNames(owners.map((o) => o.name));

/** Something asked of the server for this run, and its confirmation sheet. */
export type Ask =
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
  const actions = useRunActions(runId, { toast, changed: world.changed, reload, onDeleted: onBack });
  const { ask, busy } = actions;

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

  // Once framed with its track, the run plays back (Look > Motion), and again for each Replay; leaving stops it
  const [replays, setReplays] = useState(0);
  const played = useRef<string | null>(null);
  const latest = useRef({ track, color: runner?.color, ctx });
  latest.current = { track, color: runner?.color, ctx };
  const playable = !!run && !!runner && !!track && track.points.length > 0;
  useEffect(() => {
    if (!playable || !ctx.active) return;
    const key = `${runId}:${replays}`;
    if (played.current === key) return;
    let gone = false;
    // An older server has no playback: the dot still runs, nothing stamps
    api
      .runPlayback(runId)
      .then(
        (p) => p?.loops ?? [],
        () => [],
      )
      .then((loops) => {
        const { track: t, color, ctx: c } = latest.current;
        if (gone || !t || !color || played.current === key) return;
        played.current = key;
        c.play({ track: t, loops, color });
      });
    return () => {
      gone = true;
    };
  }, [runId, playable, replays, ctx.active]);
  useEffect(() => () => latest.current.ctx.stopPlay(), []);
  const replay =
    playable && !reducedMotion() ? (
      <button class="icon-button" onClick={() => setReplays((n) => n + 1)} aria-label="Replay run">
        <Icon name="replay" size={22} />
      </button>
    ) : null;

  const head =
    run && runner ? (
      <div class="run-top">
        <Face owner={runner} name={runner.isMe ? (owners.me?.name ?? runner.name) : runner.name} size={28} />
        <strong>{runOf(runner)}</strong>
        <span class="secondary">{formatRunSpan(run.startedAtMs, run.endedAtMs)}</span>
      </div>
    ) : null;

  return (
    <>
      <MapPanel
        wide={ctx.asPanel}
        label="Run detail"
        kind="run"
        head={head}
        tools={
          <>
            <FeedbackIconButton />
            {replay}
          </>
        }
        onClose={onHome}
        onBack={onBack}
        cardRef={ctx.cardRef}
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
            onAsk={actions.setAsk}
            onAnswer={(r, yes) => void actions.answerJoin(r, yes)}
            world={world}
            toast={toast}
          />
        )}
      </MapPanel>
      {run ? <RunActionSheets run={run} owners={owners} actions={actions} /> : null}
    </>
  );
}

/** No connection, for every action that needs the server. */
const OFFLINE = "No connection. Try again later.";

/** The actions on run [runId] and their state: what is asked ([ask], its sheet open), whether the server is asked. */
export interface RunActions {
  ask: Ask;
  setAsk: (ask: Ask) => void;
  busy: boolean;
  doDelete: () => Promise<void>;
  doClose: () => Promise<void>;
  doDispute: (d: DisputeDto) => Promise<void>;
  doAskJoin: (fromClaimSeq: number, toClaimSeq: number) => Promise<void>;
  answerJoin: (r: JoinRequestDto, accept: boolean) => Promise<void>;
}

/**
 * Delete, close the loop, dispute, ask to join and answer a join request for run [runId], each saying how it went
 * with [toast]. After a change [changed] (every list of runs and the map) and [reload] (the run's own view) are asked
 * anew; [onDeleted] follows a deletion.
 */
export function useRunActions(
  runId: string,
  {
    toast,
    changed,
    reload,
    onDeleted,
  }: { toast: (text: string) => void; changed: () => void; reload: () => void; onDeleted: () => void },
): RunActions {
  const [ask, setAsk] = useState<Ask>(null);
  const [busy, setBusy] = useState(false);

  const done = (text: string) => {
    toast(text);
    setAsk(null);
    setBusy(false);
    // Its track (the line back), its land and every list of runs change: all asked anew
    changed();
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
      changed();
      onDeleted();
    } catch (e) {
      if (offline(e)) failed(OFFLINE);
      else if (e instanceof ApiError && e.code === "delete_closed") failed("Too late to delete this run");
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
      if (isClaimFailed(e)) failed(CLAIM_FAILED_TEXT);
      else if (offline(e)) failed(OFFLINE);
      else if (code === CloseRefusals.CLOSE_CLOSED) failed("Too late to close this loop");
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
      if (e instanceof ApiError && e.code === "dispute_closed") failed("Too late to dispute (24 h limit)");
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

  return { ask, setAsk, busy, doDelete, doClose, doDispute, doAskJoin, answerJoin };
}

/** The confirmation sheets of [actions] on [run]: Delete, "Close the loop?", "Didn't run together?", "Ran with someone?". */
export function RunActionSheets({ run, owners, actions }: { run: RunDetailDto; owners: Owners; actions: RunActions }) {
  const { ask, setAsk, busy, doDelete, doClose, doDispute, doAskJoin } = actions;
  return (
    <>
      {ask?.kind === "delete" ? (
        <ConfirmSheet
          title={`Delete the run of ${formatShortDay(run.startedAtMs)}?`}
          confirm="Delete"
          danger
          busy={busy}
          onConfirm={() => void doDelete()}
          onCancel={() => setAsk(null)}
        >
          <p>{deleteRunText(run.claimM2 ?? 0, !!run.closed, !!run.imported)}</p>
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
          <div class="chip-row">
            <span class="info-chip">{formatDistance(ask.offer.lineM ?? 0)} back</span>
            <span class="effect-chip effect-bonus">+{formatHa(ask.offer.addedM2 ?? 0)} ha</span>
          </div>
          <p>
            {ask.offer.toRunStart === false
              ? "Counts as if you ran straight back to where its last part began, claimed as of now."
              : "Counts as if you ran straight back, claimed as of now."}{" "}
            Only for a run that really came back. Can't be undone; deleting the run removes it.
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
      {run.askJoin && ask?.kind === "join" ? (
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

/** "6.90 of 9.57 ha still yours" under a bar in their colour: how much of a run's land its runner still holds. */
function HeldBar({ heldM2, claimM2, runner }: { heldM2: number; claimM2: number; runner: Owner }) {
  const share = claimM2 > 0 ? Math.min(1, Math.max(0, heldM2 / claimM2)) : 0;
  const { pastel, base } = runner.color;
  return (
    <div class="held">
      <div class="held-bar" aria-hidden="true">
        <span style={{ width: `${share * 100}%`, background: `linear-gradient(90deg, ${pastel}, ${base})` }} />
      </div>
      <p class="small">
        <strong>
          {formatHa(heldM2)} of {formatHa(claimM2)} ha
        </strong>{" "}
        still {runner.isMe ? "yours" : `${runner.name}'s`}
      </p>
    </div>
  );
}

function disputeText(d: DisputeDto, owners: Owners): string {
  const solo = "Both runs count as solo from the start.";
  if (!d.keeper) return solo;
  const keeper = owners.resolve(d.keeper);
  return keeper.isMe ? `${solo} You keep the overlap.` : `${solo} ${keeper.name} keeps the overlap.`;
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
  world,
  toast,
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
  world: World;
  toast: (text: string) => void;
}) {
  const now = useNow();
  const mine = run.mine === true;
  const loops = run.loops ?? 0;
  const claimed = run.claimSeq != null && (loops > 0 || run.closed);
  const taken = run.takenFrom ?? [];
  const steal = stealEffect(run.stealPoints)?.text ?? null;
  const shared = (run.sharedWith ?? []).map((id) => owners.resolve(id));
  const landmarks = (run.landmarks ?? []).flatMap((id) => world.view?.landmarks.filter((l) => l.id === id) ?? []);
  const notDeletable = deletionLine(run.acceptedAtMs, run.deleteUntilMs, now);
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
  return (
    <div class="detail">
      {claimed ? (
        <p class="run-claimed">
          <span>{formatHa(run.claimM2 ?? 0)}</span> ha claimed
        </p>
      ) : (
        <p class="run-claimed">No loop closed</p>
      )}
      <div class="figures">
        {runFigures(run).map((f) => (
          <FigureText key={f.label} figure={f} />
        ))}
      </div>
      {trackMissing ? <p class="secondary small">The route is not available</p> : null}
      {trackLoading && !mine ? <p class="secondary small">Loading the route…</p> : null}
      {run.closed ? (
        <p class="secondary small">
          {run.closed.lineM != null
            ? `Loop closed by hand · ${formatDistance(run.closed.lineM)} back · +${formatHa(run.closed.addedM2)} ha`
            : `Loop closed by hand · +${formatHa(run.closed.addedM2)} ha`}
        </p>
      ) : null}
      {claimed && formatHa(run.heldNowM2 ?? 0) !== formatHa(run.claimM2 ?? 0) ? (
        <HeldBar heldM2={run.heldNowM2 ?? 0} claimM2={run.claimM2 ?? 0} runner={runner} />
      ) : null}
      {taken.length || shared.length || landmarks.length ? (
        <div class="run-facts">
          {taken.map((t) => {
            const o = owners.resolve(t.playerId);
            return (
              <div key={t.playerId} class="fact-row">
                <OwnerBadge owner={o} size={34} />
                <span class="grow">
                  <span>Taken from {o.name}</span>
                  {steal && taken.length === 1 ? <span class="bonus-text">{steal}</span> : null}
                </span>
                <strong>{formatHa(t.m2)} ha</strong>
              </div>
            );
          })}
          {steal && taken.length !== 1 ? (
            <div class="fact-row">
              <span class="grow">For land taken</span>
              <strong class="bonus-text">{steal}</strong>
            </div>
          ) : null}
          {shared.length ? (
            <div class="fact-row">
              <OverlappingBadges owners={shared} size={34} />
              <span class="grow">
                <span>Shared with {namesOf(shared)}</span>
                <span class="bonus-text">{groupBonusText(shared.length + 1)}</span>
              </span>
              <strong>{formatHa(run.sharedM2 ?? 0)} ha</strong>
            </div>
          ) : null}
          {landmarks.map((l) => (
            <RunLandmark key={l.id} landmark={l} world={world} toast={toast} />
          ))}
        </div>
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
      <RunActionButtons run={run} owners={owners} busy={busy} onAsk={onAsk} withDelete />
      {mine ? <p class="secondary small">{runSourceLine(run.imported, run.source, run.acceptedAtMs, now)}</p> : null}
      {mine && notDeletable ? <p class="secondary small">{notDeletable}</p> : null}
    </div>
  );
}

/** A landmark the run's land holds now (rule 38), with its photo, or Add a photo for its holder. */
function RunLandmark({
  landmark: l,
  world,
  toast,
}: {
  landmark: LandmarkDto;
  world: World;
  toast: (text: string) => void;
}) {
  const holder = world.view?.holders.find((h) => h.landmarkId === l.id);
  const group = holder ? world.owners.group(holder.owners) : null;
  return (
    <div class="run-landmark">
      <div class="fact-row">
        <LandmarkBadge icon={l.icon} holders={group?.members ?? []} size={34} />
        <span class="grow">
          <span>{l.name}</span>
          <span class="bonus-text">+20 ha landmark</span>
        </span>
      </div>
      <LandmarkPhoto landmark={l} holder={holder} world={world} toast={toast} />
    </div>
  );
}

/**
 * The row of my run's actions, as the app's summary and detail show them: a dispute per partner group while it can
 * be disputed, "Ran with someone?" when there is someone to ask, "Close the loop" while offered, then Delete
 * ([withDelete], the detail only). Nothing when none is offered.
 */
export function RunActionButtons({
  run,
  owners,
  busy,
  onAsk,
  withDelete = false,
}: {
  run: RunDetailDto;
  owners: Owners;
  busy: boolean;
  onAsk: (ask: Ask) => void;
  withDelete?: boolean;
}) {
  const now = useNow();
  // Named by partners when the run has more than one link, open or not (as the app labels them)
  const disputes = openDisputes(run, now);
  const askJoin = askJoinOffer(run);
  const close = closeOffer(run, now);
  const canDelete = withDelete && deletable(run, now);
  if (!disputes.length && !askJoin && !close && !canDelete) return null;
  return (
    <div class="card-actions detail-actions">
      {disputes.map((d) => (
        <button key={d.seq} class="text-button" disabled={busy} onClick={() => onAsk({ kind: "dispute", dispute: d })}>
          {disputeLabel(run.disputes?.length ?? 0, namesOf(d.partners.map((p) => owners.resolve(p))))}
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
      {canDelete ? (
        <button class="text-button danger-text" disabled={busy} onClick={() => onAsk({ kind: "delete" })}>
          Delete
        </button>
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
        {candidates.length === 0 ? (
          <p>Nobody else ran here around the same time.</p>
        ) : (
          <div class="candidates">
            <p class="secondary">They have 24 h to accept. Then you share the overlap.</p>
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
