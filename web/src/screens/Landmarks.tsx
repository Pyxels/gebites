import { useEffect, useState } from "preact/hooks";
import { api } from "../api";
import { Icon, LandmarkBadge, Screen } from "../components";
import { approvals, formatShortDay, joinNames, rejections, timeLeft } from "../format";
import {
  expiresAtMs,
  myEnded,
  myPending,
  myVote,
  needsMyVote,
  noVotes,
  stateOf,
  tooManyText,
  voteError,
  votedByMe,
  yesVotes,
  MAX_PENDING,
  NO_VOTES,
  YES_VOTES,
} from "../landmarks";
import { approvedLandmarks, distanceM } from "../map/features";
import { loadCamera } from "../storage";
import type { LandmarkDto } from "../types";
import type { World } from "../world";
import { PhotoThumb } from "./LandmarkPhoto";

/** Votes sent from the Landmarks screen or a proposal on the map, shared so both show what the server took. */
export interface Votes {
  /** The world's landmarks, a vote the server took in place of the polled one until the poll has it too. */
  landmarks: LandmarkDto[];
  /** The proposal whose vote is on its way. */
  sending: string | null;
  /** Why a vote did not go through, per proposal. */
  errors: Record<string, string>;
  /** Sends a vote; true once the server took it. */
  vote: (l: LandmarkDto, yes: boolean) => Promise<boolean>;
  /** Forgets the errors of an earlier visit to the Landmarks screen. */
  clearErrors: () => void;
}

/** Whether the poll has my vote as the server took it ([sent]), or the proposal moved on: then the poll wins. */
function caughtUp(polled: LandmarkDto, sent: LandmarkDto, meId: string): boolean {
  const mine = polled.votes?.find((v) => v.playerId === meId);
  return (!!mine && mine.yes === sent.votes?.find((v) => v.playerId === meId)?.yes) || stateOf(polled) !== "pending";
}

export function useVotes(world: World, toast: (text: string) => void): Votes {
  const me = world.owners.me!;
  // Votes the server took, until the next poll brings them
  const [taken, setTaken] = useState<Record<string, LandmarkDto>>({});
  const [sending, setSending] = useState<string | null>(null);
  const [errors, setErrors] = useState<Record<string, string>>({});
  // A vote the server took shows until the poll has it too (or the proposal moved on), then the poll wins
  const landmarks = (world.view?.landmarks ?? []).map((l) => {
    const t = taken[l.id];
    return t && !caughtUp(l, t, me.id) ? t : l;
  });
  // Once the poll has caught up a taken vote is forgotten: a later vote from another device must not bring it back.
  // Also when the vote is taken after a poll that has it already (the state stays the same object when nothing goes)
  useEffect(() => {
    const polled = new Map((world.view?.landmarks ?? []).map((l) => [l.id, l]));
    setTaken((t) => {
      const keep = Object.entries(t).filter(([id, sent]) => {
        const l = polled.get(id);
        return !!l && !caughtUp(l, sent, me.id);
      });
      return keep.length === Object.keys(t).length ? t : Object.fromEntries(keep);
    });
  }, [world.view, taken]);

  const vote = async (l: LandmarkDto, yes: boolean) => {
    setSending(l.id);
    setErrors((e) => ({ ...e, [l.id]: "" }));
    try {
      const after = await api.vote(l.id, yes);
      setTaken((t) => ({ ...t, [l.id]: after }));
      if (stateOf(after) === "approved") toast("Approved");
      if (stateOf(after) === "rejected") toast("Rejected");
      void world.refresh();
      return true;
    } catch (e) {
      setErrors((x) => ({ ...x, [l.id]: voteError(e) }));
      return false;
    } finally {
      setSending(null);
    }
  };
  return { landmarks, sending, errors, vote, clearErrors: () => setErrors({}) };
}

/**
 * Open proposals (those that need my vote, those I voted on, then my own), All landmarks and Your past proposals
 * (expired and rejected), each only when it has any; Propose. A pending proposal's row shows it on the map
 * ([onShowProposal]), an approved one's its landmark ([onShow]).
 */
export function Landmarks({
  world,
  votes,
  onBack,
  onShow,
  onShowProposal,
  onPropose,
  toast,
}: {
  world: World;
  votes: Votes;
  onBack: () => void;
  onShow: (id: string) => void;
  onShowProposal: (id: string) => void;
  onPropose: () => void;
  toast: (text: string) => void;
}) {
  const me = world.owners.me!;
  const { landmarks, sending, errors, vote } = votes;
  // Each visit starts without the errors of the last one
  useEffect(() => votes.clearErrors(), []);
  const now = Date.now();
  const name = (id: string) => world.owners.resolve(id).name;

  const open = needsMyVote(landmarks, me.id);
  const voted = votedByMe(landmarks, me.id);
  const holders = new Map((world.view?.holders ?? []).map((h) => [h.landmarkId, h]));
  const camera = loadCamera();
  const approved = approvedLandmarks(landmarks)
    .map((l) => {
      const holder = holders.get(l.id);
      const mine = !!holder && holder.owners.includes(me.id);
      const d = camera ? distanceM([camera.lon, camera.lat], [l.lon, l.lat]) : 0;
      return { l, holder, mine, d };
    })
    .sort((a, b) => Number(b.mine) - Number(a.mine) || a.d - b.d);
  const mine = myPending(landmarks, me.id);
  const ended = myEnded(landmarks, me.id);

  const pending = [...open, ...voted, ...mine];
  const nothing = !pending.length && !approved.length && !ended.length;

  return (
    <Screen title="Landmarks" onBack={onBack} floating lightTitle>
      {pending.length ? <h2 class="section-heading">Open proposals</h2> : null}
      {pending.map((l) => {
        const own = l.proposedBy === me.id;
        const mineVote = myVote(l, me.id);
        const busy = sending === l.id;
        return (
          <section key={l.id} class="card landmark-row">
            <button
              class="row row-button proposal-open"
              onClick={() => onShowProposal(l.id)}
              aria-label={proposalLabel(l, now, name(l.proposedBy), mineVote ? mineVote.yes : null)}
            >
              <LandmarkBadge icon={l.icon} pending size={46} />
              <span class="grow">
                <strong class="proposal-name">{l.name}</strong>
                <span class="secondary">
                  {own ? "You" : name(l.proposedBy)}, {timeLeft(expiresAtMs(l), now)}
                </span>
                <Progress l={l} vote={mineVote ? mineVote.yes : null} />
              </span>
              <ShowMark />
            </button>
            {busy ? <p class="secondary small">Sending your vote…</p> : null}
            {errors[l.id] ? (
              <p class="field-error" role="alert">
                {errors[l.id]}
              </p>
            ) : null}
            {own ? null : (
              <div class="vote-buttons">
                {mineVote ? (
                  <button class="tint-button" disabled={busy} onClick={() => void vote(l, !mineVote.yes)}>
                    {mineVote.yes ? "Reject instead" : "Approve instead"}
                  </button>
                ) : (
                  <>
                    <button class="tint-button" disabled={busy} onClick={() => void vote(l, false)}>
                      Reject
                    </button>
                    <button class="tint-button" disabled={busy} onClick={() => void vote(l, true)}>
                      Approve
                    </button>
                  </>
                )}
              </div>
            )}
          </section>
        );
      })}

      {nothing ? <p class="secondary">No landmarks yet.</p> : null}
      {approved.length ? <h2 class="section-heading">All landmarks</h2> : null}
      {approved.length ? (
        <section class="card list">
          {approved.map(({ l, holder }) => {
            const group = holder ? world.owners.group(holder.owners) : null;
            const color = group?.members[0]?.color;
            return (
              <button
                key={l.id}
                class="list-row"
                onClick={() => onShow(l.id)}
                aria-label={`${l.name}.${holder?.photo ? " With a photo." : ""} Show on the map`}
              >
                <LandmarkBadge icon={l.icon} holders={group?.members ?? []} size={44} />
                <span class="grow">
                  <strong>{l.name}</strong>
                  <span class="small holder-line" style={color ? { color: readableOn(color.base) } : undefined}>
                    {group && holder
                      ? `${joinNames(group.members.map((m) => m.name))} · since ${formatShortDay(holder.sinceMs, now)}`
                      : "Nobody yet"}
                  </span>
                </span>
                {holder?.photo ? <PhotoThumb pictureId={holder.photo} /> : null}
              </button>
            );
          })}
        </section>
      ) : null}

      {ended.length ? <h2 class="section-heading">Your past proposals</h2> : null}
      {ended.length ? (
        <section class="card list">
          {ended.map((l) => (
            <div key={l.id} class="list-row expired">
              <LandmarkBadge icon={l.icon} pending size={44} />
              <span class="grow">
                <strong>{l.name}</strong>
                <span class="secondary small">{stateOf(l) === "rejected" ? "Rejected" : "Expired"}</span>
              </span>
            </div>
          ))}
        </section>
      ) : null}

      <div class="screen-foot">
        <button
          class="big-button"
          onClick={() => {
            if (mine.length >= MAX_PENDING) toast(tooManyText(mine.length));
            else onPropose();
          }}
        >
          Propose a landmark
        </button>
      </div>
    </Screen>
  );
}

/** The mark at a proposal row's end: a tap shows it on the map. */
function ShowMark() {
  return (
    <span class="show-mark">
      <Icon name="chevron_end" size={20} />
    </span>
  );
}

/** A proposal row read out in sentences, as it shows: name, proposer, my vote, approvals, rejections, time left. */
function proposalLabel(l: LandmarkDto, now: number, by: string | null = null, vote: boolean | null = null): string {
  const mine = vote == null ? null : vote ? "You approved" : "You rejected";
  return [
    l.name,
    by,
    mine,
    approvals(yesVotes(l), YES_VOTES),
    rejections(noVotes(l), NO_VOTES),
    timeLeft(expiresAtMs(l), now),
    "Show on the map",
  ]
    .filter(Boolean)
    .join(". ");
}

/**
 * A proposal's progress: my [vote] as a check or a cross (spoken), its approvals as round pips (spoken "1 of 2
 * approvals") and its rejections as square red pips (spoken "1 of 2 rejections").
 */
function Progress({ l, vote = null }: { l: LandmarkDto; vote?: boolean | null }) {
  const yes = yesVotes(l);
  const no = noVotes(l);
  return (
    <span class="chip-row">
      {vote != null ? (
        <span class="vote-mark" role="img" aria-label={vote ? "You approved" : "You rejected"}>
          <Icon name={vote ? "check" : "close"} size={16} />
        </span>
      ) : null}
      <span class="pips" role="img" aria-label={approvals(yes, YES_VOTES)}>
        {Array.from({ length: YES_VOTES }, (_, i) => (
          <span key={i} class={`pip${i < yes ? " pip-on" : ""}`} />
        ))}
      </span>
      <span class="pips" role="img" aria-label={rejections(no, NO_VOTES)}>
        {Array.from({ length: NO_VOTES }, (_, i) => (
          <span key={i} class={`pip pip-no${i < no ? " pip-on" : ""}`} />
        ))}
      </span>
    </span>
  );
}

/**
 * A player colour as text on white only where it passes 4.5:1 (concept, Look); the light ones (amber, lime, cyan)
 * show in ink instead.
 */
function readableOn(base: string): string {
  const lum = (hex: string) => {
    const c = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255);
    const l = c.map((v) => (v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4));
    return 0.2126 * l[0]! + 0.7152 * l[1]! + 0.0722 * l[2]!;
  };
  return 1.05 / (lum(base) + 0.05) >= 4.5 ? base : "#1B2440";
}
