package de.gebites.app.ui

import de.gebites.app.account.Identity
import de.gebites.app.run.RunMeta
import de.gebites.app.sync.SyncData
import de.gebites.app.sync.VoteOutcome
import de.gebites.core.api.LandmarkDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Where the newest of [runs] ended, as (lon, lat): from its meta, so no run's points are read for it. Null without a
 * run, or when that run has no points.
 */
internal fun newestRunEnd(runs: List<RunMeta>): Pair<Double, Double>? {
    val run = runs.maxByOrNull { it.endedAtMs } ?: return null
    val lon = run.endLon ?: return null
    val lat = run.endLat ?: return null
    return lon to lat
}

/** Voting on a landmark proposal (the sync engine's). */
fun interface VoteServer {
    suspend fun vote(
        id: String,
        yes: Boolean,
    ): VoteOutcome
}

/**
 * The Landmarks screen ([ui]) and the badge on the map's Landmarks button ([needsVote]): the proposals that need my
 * vote, with Approve and Reject ([vote]); the approved landmarks, where a tap returns to the map with the landmark
 * framed and its card open ([openLandmark]); my proposals; and Propose ([propose]: picking mode where the map is). A
 * pending proposal opens on the map through [ProposalViewController], which reads this screen's lists.
 *
 * A vote shows at once: the server's answer goes over the synced landmarks until a sync brings it ([withAnswers]). A
 * vote that approves or rejects says so; a refusal, no answer or a failure each say why, and nothing is queued. The approved
 * landmarks are sorted by the distance from the map's centre at home ([mapMoved]), else from the end of my newest run.
 * Main thread only.
 */
class LandmarkListController(
    private val scope: CoroutineScope,
    private val syncData: StateFlow<SyncData>,
    /** The approved landmarks as the map shows them now. */
    approved: StateFlow<List<LandmarkUi>>,
    owners: StateFlow<Owners>,
    private val identity: StateFlow<Identity?>,
    runs: StateFlow<List<RunMeta>>,
    private val clock: () -> Long,
    private val server: VoteServer,
    private val messages: MessageController,
    private val landmark: LandmarkViewController,
    private val propose: LandmarkProposeController,
    /** Closes the Landmarks screen (the navigation's). */
    private val closeList: () -> Unit,
) {
    /**
     * The votes on their way ([Votes.sending]) and the server's answers since ([Votes.answers]) in one flow: an answer
     * and the end of its sending change together, or the card would show the buttons again in between.
     */
    private val votes = MutableStateFlow(Votes())
    private val centre = MutableStateFlow<Pair<Double, Double>?>(null)

    /** The map's camera came to rest at home with ([lon], [lat]) at its centre. */
    fun mapMoved(
        lon: Double,
        lat: Double,
    ) {
        centre.value = lon to lat
    }

    /**
     * Approve ([yes]) or Reject on proposal [id]; a second tap while one is on its way does nothing. The answer goes
     * over the synced landmarks at once; a vote that approves or rejects says so. [onTaken] runs once the server took the vote
     * (the proposal shown on the map closes to the list then).
     */
    fun vote(
        id: String,
        yes: Boolean,
        onTaken: () -> Unit = {},
    ) {
        if (id in votes.value.sending) return
        votes.update { it.copy(sending = it.sending + id) }
        scope.launch {
            val outcome = server.vote(id, yes)
            val answer = (outcome as? VoteOutcome.Ok)?.landmark
            votes.update { v ->
                Votes(
                    sending = v.sending - id,
                    answers = if (answer != null) v.answers + (answer.id to answer) else v.answers,
                )
            }
            when (outcome) {
                is VoteOutcome.Ok -> {
                    if (outcome.approved) messages.show(UiMessage.LandmarkApproved, LAND_MESSAGE_MS)
                    if (outcome.rejected) messages.show(UiMessage.LandmarkRejected, LAND_MESSAGE_MS)
                    onTaken()
                }

                is VoteOutcome.Refused -> {
                    messages.show(UiMessage.LandmarkVoteRefused(outcome.code), LAND_MESSAGE_MS)
                }

                VoteOutcome.Offline -> {
                    messages.show(UiMessage.LandmarkVoteOffline, LAND_MESSAGE_MS)
                }

                VoteOutcome.Failed -> {
                    messages.show(UiMessage.LandmarkVoteFailed, LAND_MESSAGE_MS)
                }
            }
        }
    }

    /** A tap on an approved landmark: back to the map, the landmark framed and its card open. */
    fun openLandmark(id: String) {
        closeList()
        landmark.show(id)
    }

    /**
     * Propose: back to the map in picking mode where the map is; with the most pending proposals already the screen
     * stays and a message says so.
     */
    fun propose() {
        if (propose.openFromList()) closeList()
    }

    /**
     * The synced landmarks with my answers since, and the ids with a vote on its way; answers a sync caught up with
     * are dropped.
     */
    private val landmarks =
        combine(syncData, votes, identity) { data, v, me ->
            val meId = me?.playerId
            if (meId != null && v.answers.isNotEmpty()) {
                val stale = staleAnswers(data.landmarks, v.answers, meId)
                if (stale.isNotEmpty()) votes.update { it.copy(answers = it.answers - stale) }
            }
            withAnswers(data.landmarks, v.answers, meId) to v.sending
        }.distinctUntilChanged()

    /** Where the approved landmarks are sorted from: the map's centre, else the end of my newest run. */
    private val near =
        combine(centre, runs) { c, all ->
            c ?: newestRunEnd(all)
        }.distinctUntilChanged()

    /** How many proposals need my vote: the badge on the map. */
    val needsVote: StateFlow<Int> =
        combine(landmarks, identity, minuteTicks(clock)) { (all, _), me, now -> needsVoteCount(all, me?.playerId, now) }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(SUBSCRIBED_MS), 0)

    val ui: StateFlow<LandmarksUi> =
        combine(
            landmarks,
            approved,
            owners,
            combine(identity, near, ::Pair),
            minuteTicks(clock),
        ) { (all, inFlight), shown, who, (me, from), now ->
            buildLandmarksUi(all, shown, who, me?.playerId, now, from, inFlight)
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(SUBSCRIBED_MS), LandmarksUi())

    private data class Votes(
        val sending: Set<String> = emptySet(),
        val answers: Map<String, LandmarkDto> = emptyMap(),
    )

    private companion object {
        const val SUBSCRIBED_MS = 5_000L
    }
}
