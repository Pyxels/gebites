package de.gebites.app.sync

import android.annotation.SuppressLint
import android.util.Log
import de.gebites.app.account.Identity
import de.gebites.app.account.IdentityStore
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.app.notify.JoinNotices
import de.gebites.app.notify.LandNotifier
import de.gebites.app.notify.SharedNotices
import de.gebites.app.notify.TakenNotices
import de.gebites.app.run.ClaimLog
import de.gebites.app.run.RunStore
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.toUpload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** Where the sync with the server stands. */
sealed interface SyncStatus {
    data object Idle : SyncStatus

    data object Running : SyncStatus

    /** No answer from the server (or a 5xx) since [sinceMs]. */
    data class Offline(
        val sinceMs: Long,
    ) : SyncStatus

    /** The server no longer knows this phone's token; only [SyncEngine.rejoin] leaves this state. */
    data object Unauthorized : SyncStatus
}

/** How joining went. */
sealed interface JoinResult {
    data object Joined : JoinResult

    data class Failed(
        val error: ApiError,
    ) : JoinResult

    /** The server took the player, but this phone could not reset its files; nothing was saved here. */
    data object LocalFailure : JoinResult
}

/** How "we didn't run together" went. */
sealed interface DisputeOutcome {
    /** The link is void; both runs count as solo from the start. */
    data object Ok : DisputeOutcome

    /** More than 24 hours after the link. */
    data object Closed : DisputeOutcome

    /** Not a member of the group, or the run is not shared (any more). */
    data object NotAllowed : DisputeOutcome

    /** Offline, an older server, or anything else. */
    data object Failed : DisputeOutcome
}

/** How proposing, accepting or declining a join went. */
sealed interface JoinOutcome {
    data object Ok : JoinOutcome

    /** The request is closed (answered, expired) or the runs cannot be joined (any more), or one is open already. */
    data object Closed : JoinOutcome

    /** Not this player's to do, or too many open requests. */
    data object NotAllowed : JoinOutcome

    /** Offline, an older server, or anything else. */
    data object Failed : JoinOutcome
}

/** Builds the API client for a server address and token. */
typealias ApiFactory = (url: String, token: String?) -> GebitesApi

/**
 * Uploads saved runs the server has not seen, then pulls the players and the claims after the last one held, then
 * tells the player about land others took (see [syncOnce]). One sync at a time: [requestSync] signals a conflated
 * channel that one coroutine in [scope] drains, and [syncNow] (the background job) waits its turn. Every result is
 * persisted run by run, so a network error never loses anything.
 */
class SyncEngine(
    private val identity: IdentityStore,
    private val apiFor: ApiFactory,
    private val runStore: RunStore,
    private val claimLog: ClaimLog,
    private val syncStore: SyncStore,
    private val clock: () -> Long,
    private val scope: CoroutineScope,
    /** Where [register] and [rejoin] do their network and file work, whatever thread calls them. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Posts the "land taken" notifications. */
    private val notifier: LandNotifier,
    /** True while the app is on screen: land taken then shows in the app ([takenWhileOpen]), not as a notification. */
    private val isForeground: () -> Boolean = { false },
) {
    private val mutex = Mutex()
    private val signals = Channel<Unit>(Channel.CONFLATED)
    private val mutableStatus = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    val status: StateFlow<SyncStatus> = mutableStatus.asStateFlow()

    private val mutableLastOk = MutableStateFlow<Long?>(null)

    /** When the last sync went through. */
    val lastOkMs: StateFlow<Long?> = mutableLastOk.asStateFlow()

    private val takenSignals = Channel<Map<String, Double>>(Channel.CONFLATED)

    /** Land taken from this player (taker id to m²) found by a sync while the app was on screen. One collector. */
    val takenWhileOpen: Flow<Map<String, Double>> = takenSignals.receiveAsFlow()

    /** Starts the coroutine that syncs on each [requestSync]; call once. */
    fun start() {
        scope.launch {
            for (signal in signals) {
                mutex.withLock { syncGuarded() }
            }
        }
    }

    /** One sync now, after any running one; for the background job. Returns when it is done. */
    suspend fun syncNow(): Unit =
        withContext(io) {
            mutex.withLock { syncGuarded() }
        }

    /**
     * The app came on screen: the land taken while it was away has been seen. Clears [SyncData.unseenTaken] and the
     * notifications, after any running sync (so one that posted just before is cleared too).
     */
    suspend fun appOpened(): Unit =
        withContext(io) {
            mutex.withLock {
                try {
                    syncStore.update { it.copy(unseenTaken = emptyMap()) }
                } catch (_: IOException) {
                    // Then the next notification also counts the old totals; nothing worse
                }
                notifier.clear()
            }
        }

    private fun syncGuarded() {
        try {
            syncOnce()
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            // A bug or a claim the phone cannot replay: the next signal tries again
        }
    }

    /** Asks for a sync soon; requests while one is pending merge into one. */
    fun requestSync() {
        signals.trySend(Unit)
    }

    /**
     * One sync, blocking. Internal for tests; the app goes through [requestSync].
     *
     * Runs upload oldest end first. A run the server refuses for good (its own codes `bad_run`, `run_conflict`,
     * `too_large`, `stale_import`) is marked rejected; any other error answer (a 5xx, or a proxy's page such as an
     * HTML 413) keeps it pending for the next sync and the others still upload. The players and claims are pulled
     * unless the server is unreachable or no longer knows this phone.
     */
    internal fun syncOnce() {
        val me = identity.identity.value ?: return
        if (mutableStatus.value == SyncStatus.Unauthorized) return
        val offlineSince = (mutableStatus.value as? SyncStatus.Offline)?.sinceMs
        mutableStatus.value = SyncStatus.Running
        val api = apiFor(me.serverUrl, me.token)
        try {
            val uploadsFailed = uploadPending(api)
            val players = api.players()
            syncStore.update { it.copy(players = players) }
            reconcileIdentity(me, players)
            do {
                val page = api.claims(claimLog.lastSeq, ApiLimits.CLAIMS_PAGE)
                claimLog.append(page)
            } while (page.size >= ApiLimits.CLAIMS_PAGE)
            pullLinks(api)
            pullJoinRequests(api)
            notifyTaken(me.playerId)
            notifyJoins(me.playerId)
            mutableLastOk.value = clock()
            // Runs still waiting on a server error: the chip says so, the next sync retries
            mutableStatus.value = if (uploadsFailed) SyncStatus.Offline(offlineSince ?: clock()) else SyncStatus.Idle
        } catch (e: ApiError) {
            mutableStatus.value =
                if (e is ApiError.Http && e.status == UNAUTHORIZED) {
                    SyncStatus.Unauthorized
                } else {
                    SyncStatus.Offline(offlineSince ?: clock())
                }
        } catch (_: IOException) {
            // The phone's own files: nothing the server can help with, try again next time
            mutableStatus.value = SyncStatus.Idle
        } finally {
            if (mutableStatus.value == SyncStatus.Running) mutableStatus.value = SyncStatus.Idle
        }
    }

    /** Pulls the link events (disputes of joint runs) after the last one held; an older server has none (404). */
    private fun pullLinks(api: GebitesApi) {
        do {
            val page =
                try {
                    api.links(claimLog.lastLinkSeq, ApiLimits.LINKS_PAGE)
                } catch (e: ApiError.Http) {
                    if (e.status == NOT_FOUND) return
                    throw e
                }
            claimLog.addLinkEvents(page)
        } while (page.size >= ApiLimits.LINKS_PAGE)
    }

    /**
     * Pulls this player's join requests; an older server has none (404). Any other error answer keeps the last list
     * and lets the sync go on (no answer at all still fails it, as offline).
     */
    private fun pullJoinRequests(api: GebitesApi) {
        val list =
            try {
                api.joinRequests()
            } catch (e: ApiError.Http) {
                if (e.status != NOT_FOUND) warn("Join requests failed: ${e.status} ${e.code}")
                return
            }
        val ids = list.mapTo(HashSet()) { it.id }
        syncStore.update { it.copy(joinRequests = list, notifiedRequestIds = it.notifiedRequestIds intersect ids) }
    }

    /**
     * Tells the player about new incoming join requests (each once) and about requests of theirs others accepted
     * (link events after [SyncData.lastNotifiedLinkSeq]; the first time only sets the baseline). As with land taken,
     * what was told is written before anything shows (at most once).
     */
    private fun notifyJoins(meId: String) {
        val data = syncStore.state.value
        val state = claimLog.state.value
        val fresh = JoinNotices.toNotify(data.joinRequests, meId, data.notifiedRequestIds, state, clock())
        val lastLink = claimLog.lastLinkSeq
        val accepted = data.lastNotifiedLinkSeq?.let { JoinNotices.accepted(state, meId, it) }.orEmpty()
        syncStore.update {
            it.copy(
                notifiedRequestIds = it.notifiedRequestIds + fresh.map { n -> n.requestId },
                lastNotifiedLinkSeq = lastLink,
            )
        }
        fresh.forEach { notifier.showJoinRequest(it, data.players) }
        accepted.forEach { notifier.showJoinAccepted(it, data.players) }
    }

    /** "We ran together": proposes to join my claim [fromSeq] with [toSeq], then pulls the requests. */
    suspend fun proposeJoin(
        fromSeq: Long,
        toSeq: Long,
    ): JoinOutcome =
        joinCall { api ->
            api.proposeJoin(fromSeq, toSeq)
            refreshAfterJoin(api)
        }

    /**
     * Accepts join request [id], then pulls the link events in order (never the answer alone: link seqs are global)
     * and the requests, and removes its notification.
     */
    suspend fun acceptJoin(id: String): JoinOutcome =
        joinCall(answering = id) { api ->
            api.acceptJoin(id)
            refreshAfterJoin(api)
        }

    /** Declines join request [id], then pulls as [acceptJoin] does and removes its notification. */
    suspend fun declineJoin(id: String): JoinOutcome =
        joinCall(answering = id) { api ->
            api.declineJoin(id)
            refreshAfterJoin(api)
        }

    /** Join request [id] is no longer open: its notification goes. */
    fun forgetJoinRequest(id: String) = notifier.cancelJoinRequest(id)

    /** After a join call went through: links and requests, best effort (the next sync pulls them anyway). */
    private fun refreshAfterJoin(api: GebitesApi) {
        try {
            pullLinks(api)
            pullJoinRequests(api)
        } catch (_: ApiError) {
            // The next sync
        } catch (_: IOException) {
            // The same
        }
    }

    /** Logs [message]; the JVM unit tests have no Android log (its stub throws), so it is best effort. */
    @SuppressLint("LogNotTimber") // The app has no Timber; one warning does not warrant it
    private fun warn(message: String) {
        runCatching { Log.w(TAG, message) }
    }

    /**
     * Runs a join [call] under the mutex and maps the server's answer to a [JoinOutcome]. When [answering] a request,
     * its notification goes once the request is answered or found closed.
     */
    private suspend fun joinCall(
        answering: String? = null,
        call: (GebitesApi) -> Unit,
    ): JoinOutcome {
        val outcome =
            withContext(io) {
                mutex.withLock {
                    val me = identity.identity.value ?: return@withLock JoinOutcome.Failed
                    try {
                        call(apiFor(me.serverUrl, me.token))
                        JoinOutcome.Ok
                    } catch (e: ApiError) {
                        when {
                            e !is ApiError.Http -> {
                                JoinOutcome.Failed
                            }

                            e.status == UNAUTHORIZED -> {
                                mutableStatus.value = SyncStatus.Unauthorized
                                JoinOutcome.Failed
                            }

                            e.code in setOf("request_closed", "not_candidate", "request_open", "request_declined") -> {
                                JoinOutcome.Closed
                            }

                            e.code in setOf("not_owner", "not_recipient", "rate_limited") -> {
                                JoinOutcome.NotAllowed
                            }

                            else -> {
                                JoinOutcome.Failed
                            }
                        }
                    }
                }
            }
        if (answering != null && (outcome == JoinOutcome.Ok || outcome == JoinOutcome.Closed)) {
            notifier.cancelJoinRequest(answering)
        }
        if (outcome == JoinOutcome.Ok) requestSync()
        return outcome
    }

    /**
     * "We didn't run together": voids the link of the joint claim [claimSeq] on the server, then pulls the link
     * events (the new one and any before it, in order: link seqs are global, so the answer alone would skip events
     * of others) and replays, and removes the "shared" notification [noticeSeq] (default [claimSeq]). A 401 also
     * sets [SyncStatus.Unauthorized].
     */
    suspend fun dispute(
        claimSeq: Long,
        noticeSeq: Long? = null,
    ): DisputeOutcome {
        val outcome =
            withContext(io) {
                mutex.withLock {
                    val me = identity.identity.value ?: return@withLock DisputeOutcome.Failed
                    val api = apiFor(me.serverUrl, me.token)
                    try {
                        api.voidLink(claimSeq)
                    } catch (e: ApiError) {
                        return@withLock when {
                            e !is ApiError.Http -> {
                                DisputeOutcome.Failed
                            }

                            e.status == UNAUTHORIZED -> {
                                mutableStatus.value = SyncStatus.Unauthorized
                                DisputeOutcome.Failed
                            }

                            e.code == "dispute_closed" -> {
                                DisputeOutcome.Closed
                            }

                            e.code == "not_member" || e.code == "not_joint" -> {
                                DisputeOutcome.NotAllowed
                            }

                            else -> {
                                DisputeOutcome.Failed
                            }
                        }
                    }
                    try {
                        pullLinks(api)
                    } catch (_: ApiError) {
                        // The next sync pulls them
                    } catch (_: IOException) {
                        // The same
                    }
                    notifier.cancelShared(noticeSeq ?: claimSeq)
                    DisputeOutcome.Ok
                }
            }
        if (outcome == DisputeOutcome.Ok) requestSync()
        return outcome
    }

    /**
     * Takes this player's name and colour from the server's list when they differ, so a colour change whose answer
     * got lost still shows here after the next sync.
     */
    private fun reconcileIdentity(
        me: Identity,
        players: List<PlayerDto>,
    ) {
        val row = players.firstOrNull { it.id == me.playerId } ?: return
        if (row.colorIndex != me.colorIndex || row.name != me.name) {
            identity.save(me.copy(name = row.name, colorIndex = row.colorIndex))
        }
    }

    /**
     * Changes this player's colour on the server, then here (identity and player list), and requests a sync so the
     * map catches up. False when there is no account or the server did not take it; a 401 also sets
     * [SyncStatus.Unauthorized].
     */
    suspend fun changeColor(colorIndex: Int): Boolean {
        val ok =
            withContext(io) {
                mutex.withLock {
                    val me = identity.identity.value ?: return@withLock false
                    val player =
                        try {
                            apiFor(me.serverUrl, me.token).setColor(colorIndex)
                        } catch (e: ApiError) {
                            if (e is ApiError.Http && e.status == UNAUTHORIZED) {
                                mutableStatus.value = SyncStatus.Unauthorized
                            }
                            return@withLock false
                        }
                    identity.save(me.copy(name = player.name, colorIndex = player.colorIndex))
                    try {
                        syncStore.update { d ->
                            d.copy(
                                players =
                                    d.players.map {
                                        if (it.id ==
                                            player.id
                                        ) {
                                            player
                                        } else {
                                            it
                                        }
                                    },
                            )
                        }
                    } catch (_: IOException) {
                        // The next sync pulls the players again
                    }
                    true
                }
            }
        if (ok) requestSync()
        return ok
    }

    /**
     * Tells the player about land other players took since [SyncData.lastNotifiedSeq], from the replayed log, and
     * about runs of others found to be shared with theirs.
     *
     * - No baseline yet (the first sync after registering, rejoining or installing): the baseline becomes the last
     *   seq held and nothing is told, so the backlog of the world never notifies.
     * - The new baseline and the totals are written before anything shows: a crash after that loses a notification
     *   rather than repeating it (at most once).
     * - On screen the totals of this sync go to [takenWhileOpen]; otherwise they add up in [SyncData.unseenTaken]
     *   until the app is opened, and the notifier shows them.
     * - Shared land is notified whether or not the app is on screen: for the runner whose run came first, the
     *   notification is the one place to say "we didn't run together".
     */
    private fun notifyTaken(meId: String) {
        val last = syncStore.state.value.lastNotifiedSeq
        val seq = claimLog.lastSeq
        if (last == null) {
            syncStore.update { it.copy(lastNotifiedSeq = seq) }
            return
        }
        if (seq <= last) return
        val state = claimLog.state.value
        val taken = TakenNotices.collect(state.effects.values, meId, last)
        val shared = SharedNotices.collect(state, meId, last, clock())
        val open = isForeground()
        syncStore.update {
            it.copy(
                lastNotifiedSeq = seq,
                unseenTaken = if (open) emptyMap() else TakenNotices.merge(it.unseenTaken, taken),
            )
        }
        val players = syncStore.state.value.players
        shared.forEach { notifier.showShared(it, players) }
        if (taken.isEmpty()) return
        if (open) {
            takenSignals.trySend(taken)
        } else {
            val data = syncStore.state.value
            notifier.show(data.unseenTaken, taken.keys, data.players)
        }
    }

    /**
     * Uploads every pending run; true when some stay pending on a server error. Throws [ApiError] for a network
     * error or 401, which end the sync.
     */
    private fun uploadPending(api: GebitesApi): Boolean {
        var failed = false
        val pending =
            syncStore.state.value
                .pending(runStore.runs.value)
                .sortedBy { it.endedAtMs }
        for (run in pending) {
            try {
                val result = api.uploadRun(run.toUpload())
                syncStore.update { it.copy(results = it.results + (run.id to result)) }
            } catch (e: ApiError.Http) {
                when {
                    e.status == UNAUTHORIZED -> throw e

                    // The server will never take this run: say so, and go on with the next
                    e.code in REJECTED -> syncStore.update { it.copy(rejected = it.rejected + (run.id to e.code)) }

                    else -> failed = true
                }
            }
        }
        return failed
    }

    /**
     * Registers on [url] and switches this phone over: the old claim log is backed up and emptied, all saved runs
     * become pending (they claim when uploaded, rule 7), and the identity is saved last, so a crash before that
     * leaves the phone unregistered. Then a sync is requested.
     */
    suspend fun register(
        url: String,
        name: String,
        colorIndex: Int,
        inviteCode: String,
        registrationId: String? = null,
    ): JoinResult {
        val result =
            withContext(io) {
                mutex.withLock {
                    val response =
                        try {
                            apiFor(url, null).register(RegisterRequest(name, colorIndex, inviteCode, registrationId))
                        } catch (e: ApiError) {
                            return@withLock JoinResult.Failed(e)
                        }
                    try {
                        claimLog.reset(backup = true)
                        syncStore.reset()
                    } catch (_: IOException) {
                        return@withLock JoinResult.LocalFailure
                    }
                    val p = response.player
                    identity.save(Identity(url, p.id, response.token, p.name, p.colorIndex))
                    mutableStatus.value = SyncStatus.Idle
                    JoinResult.Joined
                }
            }
        if (result == JoinResult.Joined) requestSync()
        return result
    }

    /**
     * After the server forgot this phone: drops the identity (server, name and colour stay as First start prefill),
     * the claim cache and the upload status. The run files stay; they upload again after joining.
     */
    suspend fun rejoin(): Unit =
        withContext(io) {
            mutex.withLock {
                identity.clear(keepPrefill = true)
                try {
                    claimLog.reset(backup = false)
                    syncStore.reset()
                } catch (_: IOException) {
                    // Registering resets both again
                }
                mutableStatus.value = SyncStatus.Idle
            }
        }

    private companion object {
        const val UNAUTHORIZED = 401
        private const val TAG = "SyncEngine"
        const val NOT_FOUND = 404

        /**
         * The server's own codes that reject a run for good. Status alone is not enough: a reverse proxy answers 413
         * with its own page when its body limit is below the server's 16 MiB.
         */
        val REJECTED = setOf("bad_run", "run_conflict", "too_large", "stale_import")
    }
}
