package de.gebites.app.sync

import de.gebites.app.account.Identity
import de.gebites.app.account.IdentityStore
import de.gebites.app.feedback.FeedbackQueue
import de.gebites.app.feedback.FeedbackSender
import de.gebites.app.landmark.PhotoCache
import de.gebites.app.landmark.PhotoQueue
import de.gebites.app.landmark.PhotoSender
import de.gebites.app.logWarn
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.app.net.Tagged
import de.gebites.app.notify.LandNotifier
import de.gebites.app.run.RunStore
import de.gebites.app.run.Tombstones
import de.gebites.app.world.WorldStore
import de.gebites.core.api.CloseRefusals
import de.gebites.core.api.CloseRunResult
import de.gebites.core.api.FeedbackNoticeDto
import de.gebites.core.api.FeedbackNoticesDto
import de.gebites.core.api.FollowsDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.LandmarkRefusals
import de.gebites.core.api.MyViewDto
import de.gebites.core.api.PairRequest
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RegisterResponse
import de.gebites.core.api.RunRefusals
import de.gebites.core.api.RunTrackDto
import de.gebites.core.api.toUpload
import de.gebites.core.landmark.Reaction
import de.gebites.core.notify.FeedbackNotices
import de.gebites.core.notify.FollowNotices
import de.gebites.core.notify.JoinNotices
import de.gebites.core.notify.LandmarkNotices
import de.gebites.core.notify.ReactionNotices
import de.gebites.core.notify.SharedNotices
import de.gebites.core.notify.TakenNotices
import de.gebites.core.version.AppVersion
import de.gebites.core.version.Verdict
import de.gebites.core.version.versionVerdict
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Where the sync with the server stands. */
sealed interface SyncStatus {
    data object Idle : SyncStatus

    data object Running : SyncStatus

    /**
     * Syncs fail since [sinceMs], the last one for [reason]; the next sync tries again, but for a run that waits after
     * a failed upload ([UploadFailure]): that one a later sync, or the next one asked for by hand.
     */
    data class Failed(
        val reason: SyncFailure,
        val sinceMs: Long,
    ) : SyncStatus

    /** The server no longer knows this phone's token; only [SyncEngine.rejoin] leaves this state. */
    data object Unauthorized : SyncStatus
}

/** Why a sync failed, in classes short enough for the chip and the feedback details. */
enum class SyncFailure {
    /** No answer: offline, the server down or unreachable. */
    Network,

    /** The server (or a proxy before it) answered with a 5xx. */
    Server,

    /** The server answered, but would not take it (a 4xx other than 401, say a proxy's 413). */
    Refused,

    /** The server is older than this app and has no `POST /sync` yet. */
    OldServer,

    /** Anything else: the phone's own files, a bug. */
    Unexpected,
    ;

    companion object {
        /** The class of an [ApiError] (a 401 is [SyncStatus.Unauthorized], not a failure). */
        fun of(e: ApiError): SyncFailure = if (e is ApiError.Http) ofStatus(e.status) else Network

        /** The class of an error answer with HTTP [status] (other than 401). */
        fun ofStatus(status: Int): SyncFailure = if (status >= SERVER_ERROR_MIN) Server else Refused

        private const val SERVER_ERROR_MIN = 500
    }
}

/** How joining went. */
sealed interface JoinResult {
    /** Joined as a player who joined the game at [playerCreatedAtMs] (null from an older server that does not say). */
    data class Joined(
        val playerCreatedAtMs: Long? = null,
    ) : JoinResult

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

    /** Offline, or anything else. */
    data object Failed : DisputeOutcome
}

/** How proposing, accepting or declining a join went. */
sealed interface JoinOutcome {
    data object Ok : JoinOutcome

    /** The request is closed (answered, expired) or the runs cannot be joined (any more), or one is open already. */
    data object Closed : JoinOutcome

    /** Not this player's to do, or too many open requests. */
    data object NotAllowed : JoinOutcome

    /** Offline, or anything else. */
    data object Failed : JoinOutcome
}

/** How proposing a landmark went. */
sealed interface ProposeOutcome {
    /** The server took it (or had it from an earlier try with the same id): [landmark] as stored, pending. */
    data class Ok(
        val landmark: LandmarkDto,
    ) : ProposeOutcome

    /** The server refused it: [code] is one of [LandmarkRefusals] (too close, too many pending, a bad name...). */
    data class Refused(
        val code: String,
    ) : ProposeOutcome

    /** No answer from the server; nothing is queued. */
    data object Offline : ProposeOutcome

    /** Anything else (the account gone, an unexpected answer). */
    data object Failed : ProposeOutcome
}

/** How a vote on a landmark proposal went. */
sealed interface VoteOutcome {
    /**
     * The server took it: [landmark] as stored, approved when this vote was the deciding yes ([approved]), rejected
     * when it was the deciding no ([rejected]).
     */
    data class Ok(
        val landmark: LandmarkDto,
    ) : VoteOutcome {
        val approved: Boolean get() = landmark.approvedAtMs != null

        val rejected: Boolean get() = landmark.rejectedAtMs != null
    }

    /**
     * The server refused it: [code] is `not_pending` (approved, expired or rejected meanwhile), `own_proposal` or
     * `no_landmark` (gone, say its proposer was removed).
     */
    data class Refused(
        val code: String,
    ) : VoteOutcome

    /** No answer from the server; nothing is queued. */
    data object Offline : VoteOutcome

    /** Anything else (the account gone, an unexpected answer). */
    data object Failed : VoteOutcome
}

/** How reacting to a landmark photo went. */
sealed interface ReactOutcome {
    /** The server took it; [WorldStore.reactions] has it. */
    data object Ok : ReactOutcome

    /** The server refused it: [code] is `no_photo` (gone meanwhile) or one of `ReactionRefusals`. */
    data class Refused(
        val code: String,
    ) : ReactOutcome

    /** No answer from the server (or a 5xx); nothing is queued. */
    data object Offline : ReactOutcome

    /** Anything else (the account gone). */
    data object Failed : ReactOutcome
}

/** How deleting a run went. */
sealed interface DeleteOutcome {
    /** Deleted: on the server (when it was uploaded) and on this phone. */
    data object Ok : DeleteOutcome

    /** Too late: more than 7 days after the upload, or its season is final. */
    data object Closed : DeleteOutcome

    /** No answer from the server; nothing was deleted (and nothing is queued). */
    data object Offline : DeleteOutcome

    /** Anything else (not this player's run, the phone's files). */
    data object Failed : DeleteOutcome
}

/** How closing a run's loop by hand (rule 21) went. */
sealed interface CloseOutcome {
    /** Closed (now, or by an earlier try whose answer got lost): the server's [result]. */
    data class Ok(
        val result: CloseRunResult,
    ) : CloseOutcome

    /** The server refused it: [code] is one of [CloseRefusals] (too late, nothing to close, deleted...). */
    data class Refused(
        val code: String,
    ) : CloseOutcome

    /** No answer from the server (or a 5xx); nothing is queued, a retry is safe. */
    data object Offline : CloseOutcome

    /** Anything else (the account gone, an unexpected answer). */
    data object Failed : CloseOutcome
}

/** Builds the API client for a server address and token. */
typealias ApiFactory = (url: String, token: String?) -> GebitesApi

/**
 * Uploads saved runs the server has not seen, then pulls the world as the server tells it ([WorldStore.pull]: the land,
 * what the claims did, the standings, the players and landmarks), then tells the player about land others took (see
 * [syncOnce]). One sync at a time: [requestSync] signals a conflated channel that one coroutine in [scope] drains, and
 * [syncNow] (the background job) waits its turn. Every result is persisted run by run, so a network error never loses
 * anything.
 */
class SyncEngine(
    private val identity: IdentityStore,
    private val apiFor: ApiFactory,
    private val runStore: RunStore,
    private val world: WorldStore,
    private val syncStore: SyncStore,
    /** The runs this player deleted; a deleted run is imported again only by hand, as a new run. */
    private val tombstones: Tombstones,
    private val clock: () -> Long,
    private val scope: CoroutineScope,
    /** Where [register] and [rejoin] do their network and file work, whatever thread calls them. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Posts the "land taken" notifications. */
    private val notifier: LandNotifier,
    /** Feedback reports waiting on the phone, sent last in each sync. */
    private val feedback: FeedbackQueue? = null,
    /** Landmark photo changes waiting on the phone, sent before the landmarks are pulled (rule 41). */
    private val photos: PhotoQueue? = null,
    /** Where a sent picture is kept, so it is never downloaded. */
    private val photoCache: PhotoCache? = null,
    /** This app's version, for the version check; null never blocks (tests). */
    private val appVersion: AppVersion? = null,
    /** Gives up the points of old runs the server holds, after each sync that got through; null never (tests). */
    private val oldRuns: OldRunPoints? = null,
    /** The recaps of final seasons: last month's is fetched once it is final (tests: null, none). */
    private val recaps: Recaps? = null,
    /** Last in each sync that got through, on its thread: what else the server should hear (the Garmin key's place). */
    private val afterSync: (() -> Unit)? = null,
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

    private val mutableLoadingMap = MutableStateFlow(false)

    /**
     * True while a phone that knows nothing of the world yet (a new one, or just updated) asks for it: the map says it
     * is loading.
     */
    val loadingMap: StateFlow<Boolean> = mutableLoadingMap.asStateFlow()

    private val takenSignals = Channel<Map<String, Double>>(Channel.CONFLATED)

    /** When the server's version was last asked for; null: at the next sync. */
    @Volatile
    private var versionAtMs: Long? = null

    /** When it was last asked whom I follow; null: at the next sync. */
    @Volatile
    private var followsAtMs: Long? = null

    /** When the feedback reports were last asked for ([notifyFeedback]); null: at the next sync. */
    @Volatile
    private var feedbackAtMs: Long? = null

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
        } catch (e: RuntimeException) {
            // A bug: said in the chip, the next sync tries again
            warn("Sync failed", e)
            failed(SyncFailure.Unexpected)
        }
    }

    /** The server, as last heard, is from before `POST /sync`. */
    private fun serverLacksSync(): Boolean {
        val server =
            AppVersion.parse(
                syncStore.state.value.serverVersion
                    ?.version ?: return false,
            )
        return server != null && server < SYNC_SERVER_VERSION
    }

    /** The status after a sync that failed for [reason]; failing since the first of a row. */
    private fun failed(reason: SyncFailure) {
        val since = (mutableStatus.value as? SyncStatus.Failed)?.sinceMs ?: failedSince ?: clock()
        mutableStatus.value = SyncStatus.Failed(reason, since)
    }

    /** Since when syncs fail, as of the start of the last sync (the status is [SyncStatus.Running] while it runs). */
    @Volatile
    private var failedSince: Long? = null

    /**
     * Asks for a sync soon; requests while one is pending merge into one. [full] is the sync the player asks for by
     * hand (the chip, a pull on the leaderboard): it also asks for the server's version and whom I follow, which a
     * regular sync skips while they are fresh (see [syncOnce]), and it uploads every waiting run, also one that
     * waits after a failed upload (see [uploadPending]).
     */
    fun requestSync(full: Boolean = false) {
        if (full) {
            wantFullSync()
            uploadAllNow.set(true)
        }
        signals.trySend(Unit)
    }

    /**
     * The player asked for a sync by hand: the next sync tries every pending run, whatever its [UploadFailure] says.
     * Each sync takes the wish when its uploads start (see [uploadPending]), so one asked for while a sync runs holds
     * for the sync after it.
     */
    private val uploadAllNow = AtomicBoolean(false)

    /**
     * The next sync asks for the version and whom I follow too (the app came on screen, Sync now). Runs that wait after
     * a failed upload keep waiting: only [requestSync] by hand ends that.
     */
    fun wantFullSync() {
        versionAtMs = null
        followsAtMs = null
        feedbackAtMs = null
    }

    /**
     * One sync, blocking. Internal for tests; the app goes through [requestSync].
     *
     * Runs upload oldest end first. A run the server refuses for good (its own codes `bad_run`, `run_conflict`,
     * `too_large`, `stale_import`) is marked rejected; any other error answer (a 5xx, or a proxy's page such as an
     * HTML 413) keeps it pending and the others still upload. When the rest of the sync then gets through, such a
     * run is uploaded again only after a wait that grows with each failure ([UploadFailure]), or when the player asks
     * for a sync by hand. The world is pulled unless the server is unreachable or no longer knows this phone.
     *
     * First the server's version is fetched ([checkVersion]) when due; while the server no longer serves this app
     * ([updateRequired]) nothing else happens: no uploads, no pulls. The check itself goes on (every sync then), so an
     * update of the server's minimum unblocks.
     *
     * A sync a minute asks for what changed in the world (the standings do every minute); the version (every [VERSION_EVERY_MS]) and whom I follow (every [FOLLOWS_EVERY_MS], or at once
     * before telling of new claims and when somebody joined) are skipped while fresh, and only a feedback admin asks for the reports each time
     * (everyone else every [FEEDBACK_EVERY_MS]). [wantFullSync] asks for all.
     *
     * A failure sets [SyncStatus.Failed] with its class, logged; it stays until a sync goes through.
     */
    internal fun syncOnce() {
        val me = identity.identity.value ?: return
        val api = apiFor(me.serverUrl, me.token)
        val now = clock()
        if (updateRequired() || due(versionAtMs, now, VERSION_EVERY_MS)) {
            if (checkVersion(api)) versionAtMs = now
        }
        if (updateRequired()) return
        if (mutableStatus.value == SyncStatus.Unauthorized) return
        failedSince = (mutableStatus.value as? SyncStatus.Failed)?.sinceMs
        mutableStatus.value = SyncStatus.Running
        try {
            retryUnconfirmed(api)
            val uploads = uploadPending(api)
            // Photo changes before the landmarks, so the pull brings them along
            photos?.let {
                PhotoSender.sendQueued(it, api, photoCache) { stored ->
                    try {
                        syncStore.update { data ->
                            data.copy(landmarks = data.landmarks.map { l -> if (l.id == stored.id) stored else l })
                        }
                    } catch (_: IOException) {
                        // The landmarks pulled next bring it
                    }
                }
            }
            try {
                pullWorld(api, me)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The server may be there, only its answer no good: a report (maybe of just this) still goes
                if ((e as? ApiError.Http)?.status != UNAUTHORIZED) sendFeedbackQuietly(api)
                throw e
            }
            forgetDeletedElsewhere(me.playerId)
            // Before notifyTaken, whose mark is the first baseline of this one
            notifyFollowed(api, me.playerId, now)
            notifyTaken(me.playerId)
            notifyJoins(me.playerId)
            notifyLandmarks(me.playerId)
            notifyReactions(me.playerId)
            // Last, so a large report never holds up runs, claims or links; no answer only stops the sending
            sendFeedback(api)
            mutableLastOk.value = clock()
            // Runs still waiting on a server error: the chip says so, a later sync (or a tap on it) retries
            mutableStatus.value = SyncStatus.Idle
            if (uploads.failure != null) {
                keepUploadFailures(uploads.answered)
                failed(uploads.failure)
            }
            // Last: what is fetched here is never what the sync is for
            notifyFeedback(api, now)
            pullServerRuns(api)
            recaps?.pullLast(clock())
            dropOldPoints(api, me.playerId)
            afterSyncQuietly()
        } catch (e: ApiError) {
            if (e is ApiError.Http && e.status == UNAUTHORIZED) {
                mutableStatus.value = SyncStatus.Unauthorized
            } else {
                warn("Sync failed", e)
                val old = (e as? ApiError.Http)?.status == NOT_FOUND && serverLacksSync()
                failed(if (old) SyncFailure.OldServer else SyncFailure.of(e))
            }
        } catch (e: IOException) {
            // The phone's own files: the next sync asks for the same again
            warn("Sync failed on the phone's files", e)
            failed(SyncFailure.Unexpected)
        } finally {
            if (mutableStatus.value == SyncStatus.Running) mutableStatus.value = SyncStatus.Idle
        }
    }

    /**
     * "My runs" opened: the next sync (asked for here) lists my runs on the server again, also when no claim
     * came since the last time (see [pullServerRuns]).
     */
    fun refreshServerRuns() {
        serverRunsWanted.set(true)
        requestSync()
    }

    private val serverRunsWanted = AtomicBoolean(false)

    /** The next sync lists my runs on the server again: the server has runs of mine the claims cannot tell of. */
    fun expectServerRuns() {
        serverRunsWanted.set(true)
    }

    /**
     * My runs as the server lists them, into [SyncData.serverRuns], for "My runs" to show those this phone does not
     * have (only these are kept). A run without land brings no claim, so the list is asked for not only when a claim or
     * link event came since the last time or [refreshServerRuns] asked, but every [SERVER_RUNS_EVERY_MS] too; with the
     * last answer's `ETag`, so an unchanged list costs a `304`. A failure keeps the last list and never fails the sync.
     */
    private fun pullServerRuns(api: GebitesApi) {
        val wanted = serverRunsWanted.getAndSet(false)
        val last = syncStore.state.value.serverRuns
        val now = clock()
        val seqs = world.state.value.let { "${it.lastSeq}:${it.lastLinkSeq}" }
        val due = last == null || last.logSeqs != seqs || due(last.askedAtMs, now, SERVER_RUNS_EVERY_MS)
        if (!wanted && !due) return
        try {
            // Kept by an app that dropped the runs without land: a 304 would leave them out for good
            val etag = last?.etag?.takeIf { last.askedAtMs > 0 }
            val next =
                api.myView(etag)?.let { serverRunsOf(it, seqs, now) }
                    ?: last?.copy(logSeqs = seqs, askedAtMs = now)
            syncStore.update { it.copy(serverRuns = next) }
        } catch (e: ApiError) {
            warn("My runs on the server not fetched", e)
        } catch (e: IOException) {
            warn("My runs on the server not kept", e)
        }
    }

    /** What [view] lists that this phone does not have; a run deleted here whose delete the server still owes is out. */
    private fun serverRunsOf(
        view: Tagged<MyViewDto>,
        seqs: String,
        nowMs: Long,
    ): ServerRuns {
        val without = runStore.runs.value.mapTo(HashSet()) { it.id }
        without += tombstones.unconfirmed()
        return ServerRuns(
            view.etag,
            seqs,
            view.body.runs.filter { it.runId !in without },
            view.body.unclaimed.filter { it.runId !in without },
            nowMs,
        )
    }

    /** [afterSync]; its failures are its own and never fail the sync. */
    private fun afterSyncQuietly() {
        try {
            afterSync?.invoke()
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            warn("After the sync", e)
        }
    }

    /**
     * One pass of [oldRuns] with what this sync brought: old runs the server holds give up their points on the phone.
     * Whatever fails here is logged and never fails the sync; a 401 is left to the next sync to find.
     */
    private fun dropOldPoints(
        api: GebitesApi,
        meId: String,
    ) {
        val pass = oldRuns ?: return
        try {
            pass.pass(syncStore.state.value, meId) { runId ->
                try {
                    api.runTrack(runId)
                } catch (e: ApiError) {
                    warn("Track of run $runId not fetched", e)
                    null
                }
            }
        } catch (e: IOException) {
            warn("Old runs kept their points", e)
        } catch (e: RuntimeException) {
            warn("Old runs kept their points", e)
        }
    }

    /**
     * For a feedback admin, tells of the reports of others the server received (each once; see [FeedbackNotices]),
     * also while the app is on screen: nothing in the app says it. Asked for with every sync while the server says
     * this player is one, else every [FEEDBACK_EVERY_MS] to learn that they became one. The first look as an
     * admin tells of the reports that came after the last look as no admin ([FeedbackNotices.baseline]); one no
     * longer an admin drops the set. Whatever fails here is logged and never fails the sync (an older server answers
     * 404: no admin).
     */
    private fun notifyFeedback(
        api: GebitesApi,
        now: Long,
    ) {
        val data = syncStore.state.value
        if (!data.feedbackAdmin && !due(feedbackAtMs, now, FEEDBACK_EVERY_MS)) return
        try {
            val answer =
                try {
                    api.feedbackNotices()
                } catch (e: ApiError.Http) {
                    if (e.status != NOT_FOUND) throw e
                    FeedbackNoticesDto(admin = false)
                }
            feedbackAtMs = now
            var told = emptyList<FeedbackNoticeDto>()
            var notified: Set<String>? = null
            if (answer.admin) {
                val reports = answer.reports
                val before = data.notifiedFeedbackIds ?: FeedbackNotices.baseline(reports, data.feedbackAskedAtMs)
                told = FeedbackNotices.toNotify(reports, before)
                notified = FeedbackNotices.notifiedAfter(reports, before, told)
            }
            // The time of the look only matters until the first look as an admin: kept as it is while one, so a quiet
            // sync still writes nothing
            syncStore.update {
                val askedAtMs = if (answer.admin) it.feedbackAskedAtMs else answer.atMs
                it.copy(feedbackAdmin = answer.admin, notifiedFeedbackIds = notified, feedbackAskedAtMs = askedAtMs)
            }
            if (told.isNotEmpty()) notifier.showFeedback(told)
        } catch (e: ApiError) {
            warn("Feedback reports not asked for", e)
        } catch (e: IOException) {
            warn("Feedback reports not kept", e)
        }
    }

    /** Sends the waiting feedback reports (see [FeedbackSender.sendQueued]); a 401 is thrown on. */
    private fun sendFeedback(api: GebitesApi) {
        feedback?.let { queue -> FeedbackSender.sendQueued(queue, clock()) { api.sendFeedback(it) } }
    }

    /** [sendFeedback] in a sync that failed already: its failure is not the one to tell. */
    private fun sendFeedbackQuietly(api: GebitesApi) {
        try {
            sendFeedback(api)
        } catch (e: ApiError) {
            warn("Feedback not sent", e)
        } catch (e: IOException) {
            warn("Feedback not sent", e)
        }
    }

    /** Whether something last done at [atMs] (null: never) is due again at [nowMs], after [everyMs]. */
    private fun due(
        atMs: Long?,
        nowMs: Long,
        everyMs: Long,
    ): Boolean = atMs == null || nowMs - atMs >= everyMs || nowMs < atMs

    /**
     * Pulls the world ([WorldStore.pull]) and keeps what the rest of the app reads from the sync data: the players,
     * the landmarks and my join requests; my name and colour come from the players too. Somebody new among the players
     * may be followed already (rule 45, new players), so whom I follow is asked for with them.
     */
    private fun pullWorld(
        api: GebitesApi,
        me: Identity,
    ) {
        try {
            if (!world.state.value.known) mutableLoadingMap.value = true
            world.pull(api, withLost = isForeground())
        } finally {
            mutableLoadingMap.value = false
        }
        val told = world.state.value
        val open = told.joinRequests.mapTo(HashSet()) { it.id }
        val knew =
            syncStore.state.value.players
                .mapTo(HashSet()) { it.id }
        if (told.players.any { it.id !in knew }) followsAtMs = null
        syncStore.update {
            it.copy(
                players = told.players,
                landmarks = told.landmarks,
                joinRequests = told.joinRequests,
                notifiedRequestIds = it.notifiedRequestIds intersect open,
            )
        }
        reconcileIdentity(me, told.players)
    }

    /** The world after a call that changed it, best effort: the sync that follows pulls it anyway. */
    private fun pullWorldQuietly(
        api: GebitesApi,
        me: Identity,
    ) {
        try {
            pullWorld(api, me)
        } catch (_: ApiError) {
            // The next sync
        } catch (_: IOException) {
            // The same
        } catch (e: RuntimeException) {
            // A bug: the sync that follows says so
            warn("World after a change", e)
        }
    }

    /**
     * The players this player follows (rule 45): asked for now and then, and before telling of new claims, so a
     * bell turned on another device holds here for the next run. A failure
     * keeps the last ones and never fails the sync: false then. Dropped when the sync data was reset since [resets].
     */
    private fun pullFollows(
        api: GebitesApi,
        resets: Long = syncStore.resets,
    ): Boolean {
        val changes = followChanges.get()
        val follows =
            try {
                api.follows()
            } catch (e: ApiError) {
                warn("Followed players not fetched", e)
                return false
            }
        syncStore.updateSince(resets) { if (followChanges.get() == changes) it.with(follows) else it }
        return true
    }

    private fun SyncData.with(follows: FollowsDto): SyncData =
        copy(follows = follows.since(), followsNew = follows.newPlayers)

    /** Asks whom this player follows now, without a sync (the You screen shows it); a failure keeps the last answer. */
    suspend fun refreshFollows(): Unit =
        withContext(io) {
            val resets = syncStore.resets
            val me = identity.identity.value ?: return@withContext
            try {
                pullFollows(apiFor(me.serverUrl, me.token), resets)
            } catch (e: IOException) {
                warn("Followed players not written", e)
            }
        }

    /**
     * Notifies the runs of followed players that claimed land since [SyncData.followNotifiedSeq] ([FollowNotices]),
     * also while the app is on screen: nothing on the map says it. Whom this player follows is asked for first (also
     * without new claims when due at [now] or somebody joined, see [pullWorld]); while that fails, the claims wait for the next sync. As in
     * [notifyTaken] the mark is written before anything shows, and the first sync tells nothing.
     */
    private fun notifyFollowed(
        api: GebitesApi,
        meId: String,
        now: Long,
    ) {
        val data = syncStore.state.value
        val last = data.followNotifiedSeq ?: data.lastNotifiedSeq
        val seq = world.state.value.lastSeq
        val news = last == null || seq > last
        if (!news && !due(followsAtMs, now, FOLLOWS_EVERY_MS)) return
        val asked = pullFollows(api)
        if (asked) followsAtMs = now
        if (!news) return
        if (last == null || !asked) {
            syncStore.update { it.copy(followNotifiedSeq = last ?: seq) }
            return
        }
        val follows =
            syncStore.state.value.follows
                .orEmpty()
        val followed = FollowNotices.collect(world.state.value, meId, follows, last, clock())
        syncStore.update { it.copy(followNotifiedSeq = seq) }
        val players = syncStore.state.value.players
        followed.forEach { notifier.showFollowed(it, players) }
    }

    /**
     * Fetches the server's version into [SyncData.serverVersion]; true when the server answered and it was stored. A
     * 404 (an older server without the route) clears it; no answer, any other error or a file that cannot be written
     * keeps the last one.
     */
    private fun checkVersion(api: GebitesApi): Boolean {
        val version =
            try {
                api.version()
            } catch (e: ApiError) {
                if (e !is ApiError.Http || e.status != NOT_FOUND) return false
                null
            }
        return try {
            syncStore.update { it.copy(serverVersion = version) }
            true
        } catch (_: IOException) {
            // The next sync asks again
            false
        }
    }

    /** True while the server, as last heard, no longer serves this app: syncs wait for the update. */
    fun updateRequired(): Boolean =
        appVersion != null && versionVerdict(appVersion, syncStore.state.value.serverVersion) is Verdict.UpdateRequired

    /**
     * Tells the player about new incoming join requests (each once) and about requests of theirs others accepted
     * (link events after [SyncData.lastNotifiedLinkSeq]; the first time only sets the baseline). As with land taken,
     * what was told is written before anything shows (at most once).
     */
    private fun notifyJoins(meId: String) {
        val data = syncStore.state.value
        val state = world.state.value
        val fresh = JoinNotices.toNotify(data.joinRequests, meId, data.notifiedRequestIds, state, clock())
        val lastLink = state.lastLinkSeq
        val accepted = data.lastNotifiedLinkSeq?.let { JoinNotices.accepted(state, meId, it) }.orEmpty()
        syncStore.update {
            it.copy(
                notifiedRequestIds = it.notifiedRequestIds + fresh.map { n -> n.requestId },
                lastNotifiedLinkSeq = lastLink,
                newsLinkSeq = it.newsLinkSeq ?: data.lastNotifiedLinkSeq ?: lastLink,
            )
        }
        fresh.forEach { notifier.showJoinRequest(it, data.players) }
        accepted.forEach { notifier.showJoinAccepted(it, data.players) }
    }

    /**
     * Tells the player about new proposals of others that need their vote and about their own proposals rejected
     * (each once; see [LandmarkNotices]). The first sync without a baseline only sets it, so proposals from before
     * show in the badge alone and rejections from before on the Landmarks screen. As with land taken, what was told is
     * written before anything shows (at most once), and no proposal is posted while the app is on screen (the badge
     * on the map says it); a rejection is, since nothing on the map says it. Notifications of proposals of others no
     * longer pending go.
     */
    private fun notifyLandmarks(meId: String) {
        val data = syncStore.state.value
        val now = clock()
        val fresh = LandmarkNotices.toNotify(data.landmarks, meId, data.notifiedLandmarkIds, now)
        val notified = LandmarkNotices.notifiedAfter(data.landmarks, meId, data.notifiedLandmarkIds, fresh, now)
        val rejected = LandmarkNotices.rejectedToNotify(data.landmarks, meId, data.notifiedRejectedIds, now)
        val toldRejected =
            LandmarkNotices.rejectedNotifiedAfter(data.landmarks, meId, data.notifiedRejectedIds, rejected, now)
        syncStore.update { it.copy(notifiedLandmarkIds = notified, notifiedRejectedIds = toldRejected) }
        // Decided by others meanwhile (approved, expired) or gone: their notifications go
        data.notifiedLandmarkIds
            .orEmpty()
            .minus(notified)
            .forEach(notifier::cancelLandmark)
        // A rejection posts on screen too: unlike a proposal (the badge) nothing on the map says it
        rejected.forEach(notifier::showLandmarkRejected)
        if (isForeground()) return
        fresh.forEach { notifier.showLandmarkProposal(it, data.players) }
    }

    /**
     * Tells the player about reactions of others to their landmark photos (rule 47), once per picture and player
     * ([ReactionNotices]), also while the app is on screen: nothing on the map says it. The first sync that knows
     * reactions only takes note of them. As with land taken, what was told is written before anything shows.
     */
    private fun notifyReactions(meId: String) {
        val reactions = world.reactions.value ?: return
        val data = syncStore.state.value
        val fresh = ReactionNotices.toNotify(reactions, data.landmarks, meId, data.notifiedReactionIds)
        val told = ReactionNotices.notifiedAfter(reactions, data.landmarks, meId, data.notifiedReactionIds, fresh)
        syncStore.update { it.copy(notifiedReactionIds = told) }
        fresh.forEach { notifier.showReaction(it, data.players) }
    }

    /**
     * The player of id [account] reacts to landmark picture [pictureId] with [reaction] (rule 47), null takes theirs
     * back; without waiting for a running sync. [WorldStore.reactions] has the server's answer once this returns. A 401
     * also sets [SyncStatus.Unauthorized].
     */
    suspend fun react(
        account: String,
        pictureId: String,
        reaction: Reaction?,
    ): ReactOutcome =
        withContext(io) {
            val resets = syncStore.resets
            val me =
                identity.identity.value?.takeIf { it.playerId == account } ?: return@withContext ReactOutcome.Failed
            try {
                val answer = apiFor(me.serverUrl, me.token).react(pictureId, reaction?.key)
                // Another account since: its world is none of this one's
                if (syncStore.resets == resets) world.reacted(answer)
                ReactOutcome.Ok
            } catch (e: ApiError.Network) {
                warn("Reaction: no answer", e)
                // It may have been taken all the same
                requestSync()
                ReactOutcome.Offline
            } catch (e: ApiError.Http) {
                when {
                    e.status == UNAUTHORIZED -> {
                        mutableStatus.value = SyncStatus.Unauthorized
                        ReactOutcome.Failed
                    }

                    e.status >= SERVER_ERROR -> {
                        ReactOutcome.Offline
                    }

                    else -> {
                        // The photo went meanwhile, say: the sync brings what there is now
                        requestSync()
                        ReactOutcome.Refused(e.code)
                    }
                }
            }
        }

    /** "We ran together": proposes to join my claim [fromSeq] with [toSeq], then pulls the world. */
    suspend fun proposeJoin(
        fromSeq: Long,
        toSeq: Long,
    ): JoinOutcome = joinCall { api -> api.proposeJoin(fromSeq, toSeq) }

    /** Accepts join request [id], then pulls the world and removes its notification. */
    suspend fun acceptJoin(id: String): JoinOutcome = joinCall(answering = id) { api -> api.acceptJoin(id) }

    /** Declines join request [id], then pulls as [acceptJoin] does and removes its notification. */
    suspend fun declineJoin(id: String): JoinOutcome = joinCall(answering = id) { api -> api.declineJoin(id) }

    /**
     * Proposes landmark [p] on the server, without waiting for a running sync (the call can take long when the
     * network is slow). Once it is taken it joins [SyncData.landmarks] right away (as pending; while a sync runs the
     * sync that follows brings it instead) and a sync follows; a refusal for the place or the count asks for a sync
     * too, since the server knows of proposals this phone does not yet. A 401 also sets [SyncStatus.Unauthorized].
     */
    suspend fun proposeLandmark(p: LandmarkProposal): ProposeOutcome {
        val outcome =
            withContext(io) {
                val me = identity.identity.value ?: return@withContext ProposeOutcome.Failed
                try {
                    val stored = apiFor(me.serverUrl, me.token).proposeLandmark(p)
                    // Not behind a running sync: its pull may drop it, and the sync that follows brings it back
                    if (mutex.tryLock()) {
                        try {
                            syncStore.update { data ->
                                data.copy(landmarks = data.landmarks.filter { it.id != stored.id } + stored)
                            }
                        } catch (_: IOException) {
                            // The sync that follows brings it
                        } finally {
                            mutex.unlock()
                        }
                    }
                    ProposeOutcome.Ok(stored)
                } catch (e: ApiError.Network) {
                    warn("Landmark proposal: no answer", e)
                    ProposeOutcome.Offline
                } catch (e: ApiError.Http) {
                    when {
                        e.status == UNAUTHORIZED -> {
                            mutableStatus.value = SyncStatus.Unauthorized
                            ProposeOutcome.Failed
                        }

                        e.code in PROPOSAL_REFUSALS -> {
                            ProposeOutcome.Refused(e.code)
                        }

                        else -> {
                            warn("Landmark proposal failed: ${e.status} ${e.code}")
                            ProposeOutcome.Failed
                        }
                    }
                }
            }
        val refreshes =
            outcome is ProposeOutcome.Ok ||
                (outcome as? ProposeOutcome.Refused)?.code in
                setOf(LandmarkRefusals.TOO_CLOSE, LandmarkRefusals.TOO_MANY_PENDING)
        if (refreshes) requestSync()
        return outcome
    }

    /**
     * Votes [yes] or no on landmark proposal [id], without waiting for a running sync, as [proposeLandmark] does. Once
     * taken the answer replaces the proposal in [SyncData.landmarks] right away (when no sync runs; else the sync that
     * follows brings it), its notification goes and a sync follows (an approval counts from then on). `not_pending` and `no_landmark` ask for a sync too: this phone's list is behind. A 401
     * also sets [SyncStatus.Unauthorized].
     */
    suspend fun voteLandmark(
        id: String,
        yes: Boolean,
    ): VoteOutcome {
        val outcome =
            withContext(io) {
                val me = identity.identity.value ?: return@withContext VoteOutcome.Failed
                try {
                    val stored = apiFor(me.serverUrl, me.token).voteLandmark(id, yes)
                    if (mutex.tryLock()) {
                        try {
                            syncStore.update { data ->
                                data.copy(landmarks = data.landmarks.map { if (it.id == stored.id) stored else it })
                            }
                        } catch (_: IOException) {
                            // The sync that follows brings it
                        } finally {
                            mutex.unlock()
                        }
                    }
                    VoteOutcome.Ok(stored)
                } catch (e: ApiError.Network) {
                    warn("Landmark vote: no answer", e)
                    VoteOutcome.Offline
                } catch (e: ApiError.Http) {
                    when {
                        e.status == UNAUTHORIZED -> {
                            mutableStatus.value = SyncStatus.Unauthorized
                            VoteOutcome.Failed
                        }

                        e.code in VOTE_REFUSALS -> {
                            VoteOutcome.Refused(e.code)
                        }

                        else -> {
                            warn("Landmark vote failed: ${e.status} ${e.code}")
                            VoteOutcome.Failed
                        }
                    }
                }
            }
        if (outcome is VoteOutcome.Ok || outcome is VoteOutcome.Refused) notifier.cancelLandmark(id)
        val refreshes =
            outcome is VoteOutcome.Ok ||
                (outcome as? VoteOutcome.Refused)?.code in
                setOf(LandmarkRefusals.NOT_PENDING, LandmarkRefusals.NO_LANDMARK)
        if (refreshes) requestSync()
        return outcome
    }

    /** Join request [id] is no longer open: its notification goes. */
    fun forgetJoinRequest(id: String) = notifier.cancelJoinRequest(id)

    /** The map's card about shared claim [claimSeq] was put away: its notification goes too. */
    fun forgetShared(claimSeq: Long) = notifier.cancelShared(claimSeq)

    /** The map's card about the join accepted with link event [eventSeq] was put away: its notification goes too. */
    fun forgetJoined(eventSeq: Long) = notifier.cancelJoined(eventSeq)

    /**
     * The track of any player's run [runId] from the server, for the player view; null without an answer (offline, an
     * older server, a deleted run, not joined). Outside the sync's mutex: a read that changes nothing here.
     */
    suspend fun fetchRunTrack(runId: String): RunTrackDto? =
        withContext(io) {
            val me = identity.identity.value ?: return@withContext null
            try {
                apiFor(me.serverUrl, me.token).runTrack(runId)
            } catch (e: ApiError) {
                if (e is ApiError.Http) warn("Track of run $runId: ${e.status} ${e.code}")
                null
            }
        }

    private fun warn(
        message: String,
        error: Throwable? = null,
    ) = logWarn(TAG, message, error)

    /**
     * Runs a join [call] under the mutex, pulls the world and maps the server's answer to a [JoinOutcome]. When [answering] a request,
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
                        val api = apiFor(me.serverUrl, me.token)
                        call(api)
                        pullWorldQuietly(api, me)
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
     * "We didn't run together": voids the link of the joint claim [claimSeq] on the server, then pulls the
     * world and removes the "shared" notification [noticeSeq] (default [claimSeq]). A 401 also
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
                    pullWorldQuietly(api, me)
                    notifier.cancelShared(noticeSeq ?: claimSeq)
                    DisputeOutcome.Ok
                }
            }
        if (outcome == DisputeOutcome.Ok) requestSync()
        return outcome
    }

    /**
     * Deletes the run [runId] for good (rule 15), under the mutex so no upload runs meanwhile. The server is asked
     * first, whatever this phone thinks the run's status is (an upload whose answer got lost, or a lost `sync.json`,
     * leaves a run on the server that looks pending here). Then:
     * - deleted there: the world is pulled (its land went back), and the run is forgotten here;
     * - `no_run` (the server never had it): forgotten here;
     * - too late (`delete_closed`): [DeleteOutcome.Closed], nothing changes;
     * - no answer (or a 5xx): an uploaded run stays ([DeleteOutcome.Offline], nothing queued); a run that looks
     *   pending or refused is forgotten here anyway, with an unconfirmed tombstone the next sync retries on the server
     *   ([retryUnconfirmed]);
     * Forgetting means remembering the run as deleted (so no import brings it back) and deleting its file. A 401 also
     * sets [SyncStatus.Unauthorized]. A run of mine only on the server goes as [deleteServerRun] says.
     */
    suspend fun deleteRun(runId: String): DeleteOutcome {
        val outcome =
            withContext(io) {
                mutex.withLock {
                    val data = syncStore.state.value
                    if (runStore.meta(runId) == null && runId !in data.results && runId !in data.rejected) {
                        return@withLock deleteServerRun(runId)
                    }
                    val result = syncStore.state.value.results[runId]
                    val uploaded = result != null && !result.deleted
                    val me = identity.identity.value
                    var confirmed = true
                    if (me != null) {
                        val api = apiFor(me.serverUrl, me.token)
                        try {
                            api.deleteRun(runId)
                            pullWorldQuietly(api, me)
                        } catch (e: ApiError) {
                            when (val step = deleteError(e, uploaded)) {
                                DeleteStep.Forget -> Unit
                                DeleteStep.ForgetUnconfirmed -> confirmed = false
                                is DeleteStep.Stop -> return@withLock step.outcome
                            }
                        }
                    } else if (uploaded) {
                        return@withLock DeleteOutcome.Failed
                    }
                    try {
                        forgetRun(runId, confirmed)
                        DeleteOutcome.Ok
                    } catch (_: IOException) {
                        // Deleted on the server (a retry is idempotent), but the phone's files could not follow
                        DeleteOutcome.Failed
                    }
                }
            }
        if (outcome == DeleteOutcome.Ok) requestSync()
        return outcome
    }

    /**
     * Closes the loop of my run [runId] by hand (rule 21), under the mutex so it never races an upload or a pull. Online only, nothing queued; the server answers a repeat with the same claim, so a retry after no answer
     * is safe. Once closed, the answer is kept in [SyncData.closes] (the numbers show at once) and the world is
     * pulled, the closing claim among it; a sync follows, also after `run_deleted` and `no_run` (this phone is
     * behind). A 401 also sets [SyncStatus.Unauthorized].
     */
    suspend fun closeRun(runId: String): CloseOutcome {
        val outcome =
            withContext(io) {
                mutex.withLock {
                    val me = identity.identity.value ?: return@withLock CloseOutcome.Failed
                    val api = apiFor(me.serverUrl, me.token)
                    val result =
                        try {
                            api.closeRun(runId)
                        } catch (e: ApiError) {
                            return@withLock closeError(e)
                        }
                    try {
                        syncStore.update { it.copy(closes = it.closes + (runId to result)) }
                    } catch (_: IOException) {
                        // The pull below brings the closing claim anyway
                    }
                    pullWorldQuietly(api, me)
                    CloseOutcome.Ok(result)
                }
            }
        // Deleted or unknown there: the sync brings the retract (or forgets it here)
        val refreshes =
            outcome is CloseOutcome.Ok ||
                (outcome as? CloseOutcome.Refused)?.code in setOf(CloseRefusals.RUN_DELETED, CloseRefusals.NO_RUN)
        if (refreshes) requestSync()
        return outcome
    }

    private fun closeError(e: ApiError): CloseOutcome =
        when {
            // The server is there, only this land it cannot work out now
            (e as? ApiError.Http)?.code == RunRefusals.CLAIM_FAILED -> {
                warn("Closing a run failed", e)
                CloseOutcome.Failed
            }

            e !is ApiError.Http || e.status >= SERVER_ERROR -> {
                warn("Closing a run: no answer", e)
                CloseOutcome.Offline
            }

            e.status == UNAUTHORIZED -> {
                mutableStatus.value = SyncStatus.Unauthorized
                CloseOutcome.Failed
            }

            e.code in CLOSE_REFUSALS -> {
                CloseOutcome.Refused(e.code)
            }

            else -> {
                // Anything unexpected
                warn("Closing a run failed: ${e.status} ${e.code}")
                CloseOutcome.Failed
            }
        }

    /**
     * Deletes my run [runId] that this phone does not have (from another device, or fetched by the server; see
     * [SyncData.serverRuns]): on the server only, as an uploaded run. Deleted there (or `no_run`, gone already): the
     * world is pulled (its claims no longer count) and it leaves [SyncData.serverRuns]. No answer
     * (or a 5xx) is [DeleteOutcome.Offline], too late [DeleteOutcome.Closed], anything else [DeleteOutcome.Failed]:
     * nothing changes then. No tombstone: there is no file here to keep from coming back, and the server never takes
     * a deleted run again. Call under the mutex.
     */
    private fun deleteServerRun(runId: String): DeleteOutcome {
        val me = identity.identity.value ?: return DeleteOutcome.Failed
        val api = apiFor(me.serverUrl, me.token)
        try {
            api.deleteRun(runId)
            pullWorldQuietly(api, me)
        } catch (e: ApiError) {
            val step = deleteError(e, uploaded = true)
            if (step is DeleteStep.Stop) return step.outcome
        }
        try {
            syncStore.update { d ->
                val left =
                    d.serverRuns?.let {
                        it.copy(
                            runs = it.runs.filterNot { r -> r.runId == runId },
                            unclaimed = it.unclaimed.filterNot { r -> r.runId == runId },
                        )
                    }
                d.copy(serverRuns = left)
            }
        } catch (_: IOException) {
            // Its claims no longer count once the retract is in: the row goes anyway
        }
        return DeleteOutcome.Ok
    }

    /** What to do after the server refused or did not answer a delete. */
    private sealed interface DeleteStep {
        data object Forget : DeleteStep

        data object ForgetUnconfirmed : DeleteStep

        data class Stop(
            val outcome: DeleteOutcome,
        ) : DeleteStep
    }

    private fun deleteError(
        e: ApiError,
        uploaded: Boolean,
    ): DeleteStep {
        val noAnswer = e !is ApiError.Http || e.status >= SERVER_ERROR
        return when {
            noAnswer && uploaded -> {
                DeleteStep.Stop(DeleteOutcome.Offline)
            }

            noAnswer -> {
                DeleteStep.ForgetUnconfirmed
            }

            e !is ApiError.Http -> {
                DeleteStep.Stop(DeleteOutcome.Failed)
            }

            e.status == UNAUTHORIZED -> {
                mutableStatus.value = SyncStatus.Unauthorized
                DeleteStep.Stop(DeleteOutcome.Failed)
            }

            e.code == "delete_closed" -> {
                DeleteStep.Stop(DeleteOutcome.Closed)
            }

            e.status == NOT_FOUND && e.code == "no_run" -> {
                DeleteStep.Forget
            }

            else -> {
                DeleteStep.Stop(DeleteOutcome.Failed)
            }
        }
    }

    /**
     * Runs deleted here while the server did not answer: deletes them there too. Confirmed once deleted, unknown
     * there (`no_run`) or too late (`delete_closed`); kept on no answer or a 5xx. A
     * 401 ends the sync. Before the uploads, so nothing deleted here is uploaded meanwhile.
     */
    private fun retryUnconfirmed(api: GebitesApi) {
        for (runId in tombstones.unconfirmed()) {
            try {
                api.deleteRun(runId)
            } catch (e: ApiError) {
                if (e !is ApiError.Http || e.status >= SERVER_ERROR) return
                if (e.status == UNAUTHORIZED) throw e
                if (e.code != "no_run" && e.code != "delete_closed") continue
            }
            tombstones.confirm(runId)
        }
    }

    /**
     * Runs of mine deleted on another device (their claims are retracted) or known as deleted already are forgotten
     * here exactly as after a delete in the app ([forgetRun]): gone from the map and from "My runs". A file that cannot
     * be deleted waits for the next sync.
     */
    private fun forgetDeletedElsewhere(meId: String) {
        val state = world.state.value
        // By the run id of my retracted claims only: a seq alone may be another player's claim (a reissued log)
        val gone =
            state.retracted.mapNotNullTo(HashSet()) { seq ->
                state.claimsBySeq[seq]?.takeIf { it.playerId == meId }?.runId
            }
        val results = syncStore.state.value.results
        for (run in runStore.runs.value) {
            val result = results[run.id] ?: continue
            if (!result.deleted && run.id !in gone) continue
            try {
                forgetRun(run.id)
            } catch (_: IOException) {
                // The next sync
            }
        }
    }

    /**
     * The run [runId] is deleted (on the server, or it never got there): tombstone first (with its import source;
     * [serverConfirmed] false while the server may still hold it), then its upload status (a result is marked
     * deleted, a refusal dropped, a closing answer and the wait after a failed upload too), then the file. Call under
     * the mutex.
     */
    @Throws(IOException::class)
    private fun forgetRun(
        runId: String,
        serverConfirmed: Boolean = true,
    ) {
        // From the meta first: a run without its points on the phone has one too
        val sourceKey = runStore.meta(runId)?.sourceKey ?: runStore.load(runId)?.sourceKey
        tombstones.add(runId, sourceKey, serverConfirmed)
        syncStore.update { d ->
            val result = d.results[runId]
            val rest = d.copy(closes = d.closes - runId, uploadFailures = d.uploadFailures - runId)
            if (result != null) {
                rest.copy(results = d.results + (runId to result.copy(deleted = true)))
            } else {
                rest.copy(rejected = d.rejected - runId)
            }
        }
        runStore.delete(runId)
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
     * Follows player [playerId] (rule 45) or no longer ([follow]), on the server and then here; see [changeFollows].
     */
    suspend fun setFollow(
        account: String,
        playerId: String,
        follow: Boolean,
    ): Boolean = changeFollows(account) { it.setFollow(playerId, follow) }

    /** Follows all other players there are, or none of them ([follow]); see [changeFollows]. */
    suspend fun followEveryone(
        account: String,
        follow: Boolean,
    ): Boolean = changeFollows(account) { it.followEveryone(follow) }

    /** Follows whoever joins from now on, or no longer ([follow]); see [changeFollows]. */
    suspend fun followNewPlayers(
        account: String,
        follow: Boolean,
    ): Boolean = changeFollows(account) { it.followNewPlayers(follow) }

    /**
     * Changes whom the player of id [account] follows, one [change] at a time, without waiting for a running sync
     * (whose own answer is dropped when it may be older, see [followChanges]). False when that is no longer this
     * phone's player or the server did not take it (nothing is queued); a 401 also sets [SyncStatus.Unauthorized].
     */
    private suspend fun changeFollows(
        account: String,
        change: (GebitesApi) -> FollowsDto,
    ): Boolean =
        withContext(io) {
            followMutex.withLock {
                val resets = syncStore.resets
                val me = identity.identity.value?.takeIf { it.playerId == account } ?: return@withLock false
                followChanges.incrementAndGet()
                try {
                    val follows = change(apiFor(me.serverUrl, me.token))
                    followChanges.incrementAndGet()
                    syncStore.updateSince(resets) { it.with(follows) }
                    true
                } catch (e: ApiError) {
                    if (e is ApiError.Http && e.status == UNAUTHORIZED) mutableStatus.value = SyncStatus.Unauthorized
                    // The server may have taken it all the same (no answer): the next sync asks
                    followsAtMs = null
                    false
                } catch (_: IOException) {
                    // Taken, but not written here: the next pull brings it
                    true
                }
            }
        }

    private val followMutex = Mutex()

    /** Goes up before and after each change of a follow: a list asked for before that may miss it. */
    private val followChanges = AtomicInteger()

    /**
     * Tells the player about land other players took since [SyncData.lastNotifiedSeq], as the facts tell it, and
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
     * - The map's news cards start where the notifications did (see [SyncData.newsTakenSeq]).
     */
    private fun notifyTaken(meId: String) {
        val last = syncStore.state.value.lastNotifiedSeq
        val state = world.state.value
        val seq = state.lastSeq
        if (last == null) {
            syncStore.update { it.copy(lastNotifiedSeq = seq, newsTakenSeq = seq, newsSharedSeq = seq) }
            return
        }
        if (seq <= last) return
        val taken = TakenNotices.collect(state.effects.values, meId, last)
        val shared = SharedNotices.collect(state, meId, last, clock())
        val open = isForeground()
        syncStore.update {
            it.copy(
                lastNotifiedSeq = seq,
                unseenTaken = if (open) emptyMap() else TakenNotices.merge(it.unseenTaken, taken),
                newsTakenSeq = it.newsTakenSeq ?: last,
                newsSharedSeq = it.newsSharedSeq ?: last,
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
     * What [uploadPending] left: the class of the [failure] when some runs stay pending on a server error, and the
     * error answers of this sync by run id ([answered]), not written yet (see [keepUploadFailures]).
     */
    private class UploadsLeft(
        val failure: SyncFailure?,
        val answered: Map<String, UploadFailure>,
    )

    /**
     * Uploads every pending run. Throws [ApiError] for a network error or 401, which end the sync.
     *
     * A run the server answered with an error that is not final is not sent again every minute (its whole track, up
     * to a megabyte and more, for the same answer): it waits a minute after the first failure and twice as long after
     * each more, up to an hour ([UploadFailure], kept in `sync.json` so the background job waits too). While it waits
     * the sync still counts as failed, with the class of its last answer.
     *
     * A sync the player asked for by hand ([requestSync]) tries every run at once. The wish is taken here, so a run
     * tried by hand is not owed another try, whatever happens to the runs after it; it is put back only when the sync
     * ends (no answer, say) before any waiting run got its try.
     *
     * The runs waiting are known by their metas; each one's points are read from its file right before it is sent,
     * one run at a time. A run whose file cannot be read is not sent at all, never as an empty or partial run (the
     * server would refuse that for good, or take it): the read is no try at an upload, counts as no failure, and the
     * run stays waiting for the next sync.
     */
    private fun uploadPending(api: GebitesApi): UploadsLeft {
        var failure: SyncFailure? = null
        val answered = HashMap<String, UploadFailure>()
        val byHand = uploadAllNow.getAndSet(false)
        var owed = byHand
        val pending =
            syncStore.state.value
                .pending(runStore.runs.value)
                .sortedBy { it.endedAtMs }
        try {
            for (meta in pending) {
                // Deleted, but the phone stopped half way (the file stayed): finish it, never upload it
                if (tombstones.isDeleted(meta.id)) {
                    try {
                        forgetRun(meta.id)
                    } catch (_: IOException) {
                        // Not uploaded anyway; the next sync tries again
                    }
                    continue
                }
                val before = syncStore.state.value.uploadFailures[meta.id]
                val waiting = before?.takeIf { !it.isDue(clock()) }
                if (waiting != null && !byHand) {
                    // Not yet again; a run that failed in this sync says more about it than one that waits
                    if (failure == null) failure = SyncFailure.ofStatus(waiting.status)
                    continue
                }
                val run = runStore.load(meta.id)
                if (run == null) {
                    // Nothing was sent, so nothing failed: the run waits as it did, and the next sync reads it again. A
                    // run without its points (see [OldRunPoints]) is never sent from here, whatever the sync data says
                    val why = if (runStore.pointsDropped(meta.id)) "has no points on the phone" else "cannot be read"
                    warn("Run ${meta.id} $why, not uploaded")
                    continue
                }
                try {
                    val result = api.uploadRun(run.toUpload())
                    if (waiting != null) owed = false
                    syncStore.update {
                        it.copy(results = it.results + (run.id to result), uploadFailures = it.uploadFailures - run.id)
                    }
                    // Deleted before (this phone lost its sync state, say): done, and it stays deleted here too
                    if (result.deleted) {
                        try {
                            forgetRun(run.id)
                        } catch (_: IOException) {
                            // It is done as far as uploads go; the list shows it as deleted
                        }
                    }
                } catch (e: ApiError.Http) {
                    if (waiting != null) owed = false
                    val again = uploadRefused(run.id, e, before, early = waiting != null) ?: continue
                    answered[run.id] = again
                    failure = SyncFailure.of(e)
                }
            }
            owed = false
        } finally {
            if (owed) uploadAllNow.set(true)
        }
        return UploadsLeft(failure, answered)
    }

    /**
     * The server answered the upload of run [runId] with the error [e]. A 401 ends the sync (thrown on). A run the
     * server will never take is marked rejected (null: nothing to wait for). Any other answer returns the
     * [UploadFailure] to keep for it, after the one [before]: one more in a row, but a try by hand before the wait was
     * over ([early]) only starts the same wait again, so impatient taps never push the next try further away.
     */
    private fun uploadRefused(
        runId: String,
        e: ApiError.Http,
        before: UploadFailure?,
        early: Boolean,
    ): UploadFailure? {
        if (e.status == UNAUTHORIZED) throw e
        if (e.code in REJECTED) {
            syncStore.update {
                it.copy(rejected = it.rejected + (runId to e.code), uploadFailures = it.uploadFailures - runId)
            }
            return null
        }
        warn("Upload failed: ${e.status} ${e.code}")
        val failures = if (early && before != null) before.failures else (before?.failures ?: 0) + 1
        return UploadFailure(failures, clock(), e.status)
    }

    /**
     * Keeps the error [answered] to this sync's uploads, now that the rest of the sync got through: the server is up,
     * so the answers were about these runs, and each waits before its next upload. A sync whose pulls fail too (the
     * whole server down behind its proxy) never gets here, and its runs upload again with the next sync, which
     * [SyncPolling] spaces out. One write for all; when it fails the runs are only tried again sooner.
     */
    private fun keepUploadFailures(answered: Map<String, UploadFailure>) {
        if (answered.isEmpty()) return
        try {
            syncStore.update { it.copy(uploadFailures = it.uploadFailures + answered) }
        } catch (e: IOException) {
            warn("Upload failures not kept", e)
        }
    }

    /**
     * Registers on [url] as the device [deviceLabel] and switches this phone over (see [joinWith]).
     */
    suspend fun register(
        url: String,
        name: String,
        colorIndex: Int,
        inviteCode: String,
        registrationId: String? = null,
        deviceLabel: String? = null,
    ): JoinResult =
        joinWith(url) {
            it.register(RegisterRequest(name, colorIndex, inviteCode, registrationId, deviceLabel))
        }

    /**
     * Joins [url] as the player of the pairing [code] another device of theirs showed, as the device [label]; a retry
     * with the same [pairingId] and code gets the same player. Switches this phone over as [register] does.
     */
    suspend fun pair(
        url: String,
        code: String,
        label: String,
        pairingId: String,
    ): JoinResult = joinWith(url) { it.pair(PairRequest(code, label, pairingId)) }

    /**
     * Joins [url] with [call] (registering or pairing) and switches this phone over: what the old server told is
     * forgotten, all saved runs become pending (they claim when uploaded, rule 7), and the identity is saved last, so a
     * crash before that leaves the phone unregistered. Then a sync is requested.
     */
    private suspend fun joinWith(
        url: String,
        call: (GebitesApi) -> RegisterResponse,
    ): JoinResult {
        val result =
            withContext(io) {
                mutex.withLock {
                    val response =
                        try {
                            call(apiFor(url, null))
                        } catch (e: ApiError) {
                            return@withLock JoinResult.Failed(e)
                        }
                    try {
                        syncStore.reset()
                        world.reset()
                    } catch (_: IOException) {
                        return@withLock JoinResult.LocalFailure
                    }
                    // The old server's proposals are no business of this account
                    notifier.clearLandmarks()
                    notifier.clearFeedback()
                    notifier.clearReactions()
                    val p = response.player
                    identity.save(Identity(url, p.id, response.token, p.name, p.colorIndex))
                    mutableStatus.value = SyncStatus.Idle
                    wantFullSync()
                    JoinResult.Joined(response.createdAtMs)
                }
            }
        if (result is JoinResult.Joined) requestSync()
        return result
    }

    /**
     * [call] with this phone's account, off the main thread, for a screen that is online only (the devices). Throws
     * the [ApiError] (a network error without an account); a 401 also sets [SyncStatus.Unauthorized].
     */
    suspend fun <T> withAccount(call: (GebitesApi) -> T): T =
        withContext(io) {
            val me = identity.identity.value ?: throw ApiError.Network(IOException("No account"))
            try {
                call(apiFor(me.serverUrl, me.token))
            } catch (e: ApiError) {
                if (e is ApiError.Http && e.status == UNAUTHORIZED) mutableStatus.value = SyncStatus.Unauthorized
                throw e
            }
        }

    /**
     * After the server forgot this phone: drops the identity (server, name and colour stay as First start prefill),
     * the world as last told and the upload status. The run files stay; they upload again after joining.
     */
    suspend fun rejoin(): Unit =
        withContext(io) {
            mutex.withLock {
                identity.clear(keepPrefill = true)
                try {
                    syncStore.reset()
                    world.reset()
                } catch (_: IOException) {
                    // Registering resets both again
                }
                notifier.clearLandmarks()
                notifier.clearFeedback()
                notifier.clearReactions()
                mutableStatus.value = SyncStatus.Idle
                wantFullSync()
            }
        }

    private companion object {
        const val UNAUTHORIZED = 401
        const val SERVER_ERROR = 500
        private const val TAG = "SyncEngine"
        const val NOT_FOUND = 404

        /** The first server version with `POST /sync`. */
        val SYNC_SERVER_VERSION = AppVersion(0, 18, 0)

        /** The refusals of a landmark proposal the app tells apart; any other error answer is a failure. */
        val PROPOSAL_REFUSALS =
            setOf(
                LandmarkRefusals.BAD_NAME,
                LandmarkRefusals.BAD_ICON,
                LandmarkRefusals.BAD_POSITION,
                LandmarkRefusals.TOO_CLOSE,
                LandmarkRefusals.TOO_MANY_PENDING,
                LandmarkRefusals.LANDMARK_CONFLICT,
            )

        /** The refusals of closing a run the app tells apart; any other error answer is a failure. */
        val CLOSE_REFUSALS =
            setOf(
                CloseRefusals.NO_RUN,
                CloseRefusals.RUN_DELETED,
                CloseRefusals.CLOSE_CLOSED,
                CloseRefusals.NOTHING_TO_CLOSE,
                CloseRefusals.BAD_RUN,
            )

        /** The refusals of a landmark vote the app tells apart; any other error answer is a failure. */
        val VOTE_REFUSALS =
            setOf(
                LandmarkRefusals.NOT_PENDING,
                LandmarkRefusals.OWN_PROPOSAL,
                LandmarkRefusals.NO_LANDMARK,
            )

        /** The version is asked for at most this often by regular syncs. */
        const val VERSION_EVERY_MS = 15 * 60_000L

        /** Whom I follow is asked at most this often by regular syncs without a new claim. */
        const val FOLLOWS_EVERY_MS = 10 * 60_000L

        /** Whether this player became a feedback admin is asked at most this often by regular syncs. */
        const val FEEDBACK_EVERY_MS = 10 * 60_000L

        /** My runs on the server are listed again at least this often (see [pullServerRuns]). */
        const val SERVER_RUNS_EVERY_MS = 10 * 60_000L

        /**
         * The server's own codes that reject a run for good. Status alone is not enough: a reverse proxy answers 413
         * with its own page when its body limit is below the server's 16 MiB.
         */
        val REJECTED = RunRefusals.ALL
    }
}
