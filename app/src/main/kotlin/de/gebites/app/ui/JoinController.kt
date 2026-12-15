package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.account.Identity
import de.gebites.app.guarded
import de.gebites.app.run.ClaimState
import de.gebites.app.sync.DisputeOutcome
import de.gebites.app.sync.JoinOutcome
import de.gebites.app.sync.SyncData
import de.gebites.core.joint.JoinCandidates
import de.gebites.core.notify.JoinNotices
import de.gebites.core.notify.SharedNotices
import de.gebites.core.story.disputedPartners
import de.gebites.core.story.overlapKeeper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The runs of others "Ran with someone?" offers for my claim [mySeq] at [nowMs] ([JoinCandidates]), but not of those I
 * ([meId]) said "we didn't run together" to about it (they still can ask). The action shows only when there are any.
 */
fun joinCandidatesOf(
    state: ClaimState,
    mySeq: Long,
    meId: String?,
    nowMs: Long,
): List<JoinCandidates.Candidate> {
    val disputed = meId?.let { disputedPartners(state, mySeq, it) }.orEmpty()
    return JoinCandidates
        .of(state.claims, state::rootOf, mySeq, nowMs, state.retracted)
        .filter { it.playerId !in disputed }
}

/** An incoming "we ran together" request: [from] says my run of [myRunAtMs] was run with theirs; [overlapM2] shared. */
@Immutable
data class JoinRequestUi(
    val id: String,
    val from: OwnerUi,
    val myRunAtMs: Long,
    val overlapM2: Double,
)

/** A run of [owner] (synced at [atMs]) that may have been run together with mine: they overlap by [overlapM2]. */
@Immutable
data class JoinCandidateUi(
    val seq: Long,
    val owner: OwnerUi,
    val atMs: Long,
    val overlapM2: Double,
)

/** "Ran with someone?" for my claim [mySeq]: the [candidates], null while they are looked for. */
@Immutable
data class JoinSheet(
    val mySeq: Long,
    val candidates: List<JoinCandidateUi>?,
)

/**
 * "We didn't run together" waits for confirmation: it voids the link of claim [seq]; [keeper] keeps the overlap then
 * when that is one runner (see [overlapKeeper]), else null.
 */
@Immutable
data class DisputeConfirmUi(
    val seq: Long,
    val keeper: OwnerUi?,
)

/** A request of mine for a summary's run: to [to], one of [de.gebites.core.api.JoinStatus] (open, declined, expired). */
@Immutable
data class OutgoingJoinUi(
    val to: OwnerUi,
    val status: String,
)

/**
 * The join and dispute part of the screens: the incoming [requests] (not those being answered), the [prompt] a
 * notification opened, "Ran with someone?" ([sheet]) and the dispute waiting for confirmation ([disputeConfirm]).
 */
data class JoinUi(
    val requests: List<JoinRequestUi> = emptyList(),
    val prompt: JoinRequestUi? = null,
    val sheet: JoinSheet? = null,
    val disputeConfirm: DisputeConfirmUi? = null,
)

/** The server calls of joining and disputing (the sync engine's). */
interface JoinServer {
    /** Voids the link of claim [seq]; [noticeSeq] is the "shared" notification it came from. */
    suspend fun dispute(
        seq: Long,
        noticeSeq: Long?,
    ): DisputeOutcome

    suspend fun acceptJoin(id: String): JoinOutcome

    suspend fun declineJoin(id: String): JoinOutcome

    suspend fun proposeJoin(
        mySeq: Long,
        toSeq: Long,
    ): JoinOutcome

    /** The request is no longer open: its notification goes. */
    fun forgetJoinRequest(id: String)
}

/**
 * Running together after the fact: "We didn't run together" (asked to confirm first), answering join requests (map
 * card or notification prompt), and "Ran with someone?" with the request it sends. Each outcome is a notice. Main
 * thread only.
 */
class JoinController(
    private val scope: CoroutineScope,
    private val claimLog: StateFlow<ClaimState>,
    private val syncData: StateFlow<SyncData>,
    private val owners: StateFlow<Owners>,
    private val identity: StateFlow<Identity?>,
    private val clock: () -> Long,
    private val server: JoinServer,
    private val messages: MessageController,
) {
    private val disputeSeq = MutableStateFlow<Long?>(null)
    private val promptId = MutableStateFlow<String?>(null)
    private val sheet = MutableStateFlow<JoinSheet?>(null)

    /** Join requests being accepted or declined: their card and prompt are hidden, a second answer is ignored. */
    private val answering = InFlight()
    private var candidatesJob: Job? = null

    /** The "shared" notification the dispute waiting for confirmation came from. */
    private var disputeNotice: Long? = null

    private val incoming: Flow<List<JoinRequestUi>> =
        combine(syncData, claimLog, owners, minuteTicks(clock)) { data, claims, owners, now ->
            val me = owners.meId ?: return@combine emptyList()
            JoinNotices.incoming(data.joinRequests, me, now).map { r ->
                JoinRequestUi(
                    r.id,
                    owners.resolve(r.fromPlayerId),
                    claims.claimsBySeq[r.toClaimSeq]?.acceptedAtMs ?: r.createdAtMs,
                    guarded("Join request overlap", 0.0) { JoinNotices.overlapM2(claims, r) },
                )
            }
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    private val disputeConfirm: Flow<DisputeConfirmUi?> =
        combine(disputeSeq, claimLog, owners) { seq, claims, who ->
            seq?.let { DisputeConfirmUi(it, overlapKeeper(claims, it)?.let(who::resolve)) }
        }

    val ui: Flow<JoinUi> =
        combine(incoming, promptId, sheet, answering.ids, disputeConfirm) { all, id, sheet, busy, dispute ->
            val requests = all.filter { it.id !in busy }
            JoinUi(requests, requests.firstOrNull { it.id == id }, sheet, dispute)
        }

    /**
     * "We didn't run together" for the link of claim [seq] (summary, or the notification of claim [noticeSeq]): asks
     * to confirm first. When the log already shows the window closed (a summary left open for long), says so instead.
     */
    fun requestDispute(
        seq: Long,
        noticeSeq: Long? = null,
    ) {
        val state = claimLog.value
        if (state.linkedAt[seq] != null && !SharedNotices.isDisputable(state, seq, clock())) {
            messages.show(UiMessage.DisputeClosed, LAND_MESSAGE_MS)
            return
        }
        disputeNotice = noticeSeq
        disputeSeq.value = seq
    }

    fun cancelDispute() {
        disputeSeq.value = null
        disputeNotice = null
    }

    /** Confirmed: voids the link on the server; a notice says how it went. */
    fun confirmDispute() {
        val seq = disputeSeq.value ?: return
        val notice = disputeNotice
        disputeSeq.value = null
        disputeNotice = null
        scope.launch {
            val message =
                when (server.dispute(seq, notice)) {
                    DisputeOutcome.Ok -> UiMessage.Disputed
                    DisputeOutcome.Closed -> UiMessage.DisputeClosed
                    DisputeOutcome.NotAllowed, DisputeOutcome.Failed -> UiMessage.DisputeFailed
                }
            messages.show(message, LAND_MESSAGE_MS)
        }
    }

    /**
     * A join request notification was tapped (or its Accept or Decline): asks in the app. A request no longer open
     * says so instead and its notification goes.
     */
    fun promptJoin(id: String) {
        val me = identity.value?.playerId ?: return
        val open = JoinNotices.incoming(syncData.value.joinRequests, me, clock()).any { it.id == id }
        if (open) {
            promptId.value = id
        } else {
            server.forgetJoinRequest(id)
            messages.show(UiMessage.JoinClosed, LAND_MESSAGE_MS)
        }
    }

    fun dismissJoinPrompt() {
        promptId.value = null
    }

    /** Accepts join request [id] (map card or prompt): the runs count as run together. */
    fun acceptJoin(id: String) = answerJoin(id, accept = true)

    fun declineJoin(id: String) = answerJoin(id, accept = false)

    private fun answerJoin(
        id: String,
        accept: Boolean,
    ) {
        if (promptId.value == id) promptId.value = null
        if (!answering.begin(id)) return
        scope.launch {
            val outcome =
                try {
                    if (accept) server.acceptJoin(id) else server.declineJoin(id)
                } finally {
                    answering.end(id)
                }
            val message =
                when (outcome) {
                    JoinOutcome.Ok -> if (accept) UiMessage.JoinAccepted else UiMessage.JoinDeclined
                    JoinOutcome.Closed -> UiMessage.JoinClosed
                    JoinOutcome.NotAllowed, JoinOutcome.Failed -> UiMessage.JoinFailed
                }
            messages.show(message, LAND_MESSAGE_MS)
        }
    }

    /**
     * "Ran with someone?" for my claim [mySeq]: looks for runs of others it may have been run with, but not of those I
     * said "we didn't run together" to about it (they still can ask).
     */
    fun openJoinCandidates(mySeq: Long) {
        sheet.value = JoinSheet(mySeq, null)
        candidatesJob?.cancel()
        candidatesJob =
            scope.launch {
                val state = claimLog.value
                val owners = owners.value
                val list =
                    withContext(Dispatchers.Default) {
                        joinCandidatesOf(state, mySeq, owners.meId, clock())
                            .map { JoinCandidateUi(it.seq, owners.resolve(it.playerId), it.acceptedAtMs, it.overlapM2) }
                    }
                sheet.update { if (it?.mySeq == mySeq) it.copy(candidates = list) else it }
            }
    }

    fun closeJoinCandidates() {
        candidatesJob?.cancel()
        sheet.value = null
    }

    /** Asks the owner of claim [toSeq] whether we ran together. */
    fun proposeJoin(toSeq: Long) {
        val open = sheet.value ?: return
        closeJoinCandidates()
        scope.launch {
            val message =
                when (server.proposeJoin(open.mySeq, toSeq)) {
                    JoinOutcome.Ok -> UiMessage.JoinSent
                    JoinOutcome.Closed -> UiMessage.JoinNotPossible
                    JoinOutcome.NotAllowed, JoinOutcome.Failed -> UiMessage.JoinFailed
                }
            messages.show(message, LAND_MESSAGE_MS)
        }
    }
}
