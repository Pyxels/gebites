package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.RecordedRun
import de.gebites.core.api.GarminActivityDto
import de.gebites.core.api.GarminCheckStatus
import de.gebites.core.api.GarminErrors
import de.gebites.core.api.GarminIntervalRequest
import de.gebites.core.api.GarminIntervals
import de.gebites.core.api.GarminKeyRequest
import de.gebites.core.api.GarminOutcomes
import de.gebites.core.api.GarminPhoneRequest
import de.gebites.core.api.GarminPlace
import de.gebites.core.api.GarminStateDto
import de.gebites.core.api.UploadResult
import de.gebites.core.api.toUpload
import de.gebites.core.fit.Fit
import de.gebites.core.fit.FitException
import de.gebites.core.garmin.GarminActivity
import de.gebites.core.garmin.GarminApi
import de.gebites.core.garmin.GarminError
import de.gebites.core.garmin.GarminKey
import de.gebites.core.garmin.GarminRules
import de.gebites.core.garmin.GarminSession
import de.gebites.core.garmin.GarminSession.FileError
import de.gebites.core.garmin.GarminToken
import de.gebites.core.garmin.HttpGarminApi
import de.gebites.core.imports.ImportOutcome
import de.gebites.core.imports.Imports
import de.gebites.core.imports.RunChecks
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

private val log = LoggerFactory.getLogger(GarminService::class.java)

/** An activity a check looked at, with what became of it (one of [GarminOutcomes]). */
@Serializable
data class GarminSeen(
    val id: Long,
    val startMs: Long,
    val endMs: Long,
    val typeKey: String,
    val outcome: String,
    val runId: String? = null,
    val distanceM: Double? = null,
    val kmh: Int? = null,
    val overlapRunId: String? = null,
)

/** Failed downloads of one activity so far, and when it ended (for pruning). */
@Serializable
data class GarminFitTries(
    val tries: Int,
    val endMs: Long,
)

/**
 * The server's memory of one player's Garmin checks, as the app's `GarminStateData`: when the last check ran, how it
 * went (one of [GarminCheckStatus]), the backoff, and every activity seen in the last 7 days.
 */
@Serializable
data class GarminCheckState(
    val lastCheckedMs: Long? = null,
    val status: String = GarminCheckStatus.NOT_CHECKED,
    /** No check before this (rate limit, or failures in a row). */
    val retryAtMs: Long? = null,
    /** Failures in a row (network or Garmin errors). */
    val failures: Int = 0,
    /** Rate limits in a row, for the doubling wait. */
    val rateLimits: Int = 0,
    val activities: List<GarminSeen> = emptyList(),
    /** Activities whose download Garmin failed to serve (server errors), by id, until given up as unreadable. */
    val fitFailures: Map<Long, GarminFitTries> = emptyMap(),
) {
    fun seen(id: Long): GarminSeen? = activities.firstOrNull { it.id == id }

    /** [seen] added, or put in place of the entry with its id. */
    fun with(seen: GarminSeen): GarminCheckState =
        copy(activities = activities.filter { it.id != seen.id } + seen, fitFailures = fitFailures - seen.id)

    /** Without activities (and failed downloads) that ended before [beforeMs]. */
    fun pruned(beforeMs: Long): GarminCheckState =
        copy(
            activities = activities.filter { it.endMs >= beforeMs },
            fitFailures = fitFailures.filterValues { it.endMs >= beforeMs },
        )
}

/** A player's key on the server, sealed, with the interval of the checks and their state. */
private data class GarminRecord(
    val playerId: String,
    val sealedKey: String,
    val intervalMinutes: Int,
    val addedAtMs: Long,
    val state: GarminCheckState,
) {
    fun toRow() =
        GarminKeyRow(
            playerId,
            sealedKey,
            intervalMinutes,
            addedAtMs,
            GebitesJson.encodeToString(GarminCheckState.serializer(), state),
        )

    override fun toString(): String = "GarminRecord(playerId=$playerId, sealedKey=<sealed>, state=$state)"
}

/**
 * Garmin on the server (concept rules 26 to 29): for players without the Android app, the server fetches their Garmin
 * runs with their own Personal API key, when the host configured a [secret] (else nothing is offered, `garmin_off`).
 * The key is kept sealed ([GarminVault]) in the database, the 24 hour token only in memory; neither is ever logged
 * or sent back. A player's key is in one place only: a phone of theirs that says it holds one
 * (`POST /me/garmin/phone`) keeps the server from taking one, and the other way round.
 *
 * The checks import as the app does (the rules shared through core's `garmin` package): new runs, walks and hikes
 * with GPS of the last two days, each activity downloaded once and imported through [GameService.upload] (so claims,
 * joins and the web app's views behave as for an upload), under the run id the app would give it; a ride, or an
 * activity one of the player's runs on the server covers at least half of, is skipped and listed with Import anyway;
 * a deleted one comes back only through Import again. Errors back off as on the phone; a refused key, or one that no
 * longer opens with the secret (the host changed it), stops the checks (`key_rejected`) until a new key is added.
 *
 * [start] runs the checks in the background: one player at a time, the most overdue first, [gapMs] apart, looking
 * again every [idleMs] when nobody is due, and at once when a request asks for a check (a new key, Check now): the
 * requests themselves never wait for a check, only for one token exchange or one download. Every player's checks and
 * changes are serialised by a lock of its own, taken before [GameService]'s (never the other way round); a request
 * waits for it at most [LOCK_WAIT_MS] (else 409 `garmin_busy`), the background checks skip a busy player; answering
 * the state takes none. Closing stops every call to Garmin before it is made. [api] is Garmin ([HttpGarminApi]; tests
 * pass a local server).
 */
class GarminService(
    private val game: GameService,
    secret: String?,
    private val api: GarminApi = HttpGarminApi(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val idleMs: Long = IDLE_MS,
    private val gapMs: Long = GAP_MS,
) : AutoCloseable {
    private val vault = secret?.let(::GarminVault)
    private val records = ConcurrentHashMap<String, GarminRecord>()

    /** Garmin, refused once closing: no call starts after [close]. */
    private val garmin =
        object : GarminApi {
            override fun token(key: GarminKey): GarminToken {
                running()
                return api.token(key)
            }

            override fun activities(
                token: GarminToken,
                start: Int,
                limit: Int,
            ): List<GarminActivity> {
                running()
                return api.activities(token, start, limit)
            }

            override fun fit(
                token: GarminToken,
                activityId: Long,
            ): ByteArray {
                running()
                return api.fit(token, activityId)
            }
        }

    /** Checks asked for by a request (a new key, Check now), by player: due from then on. */
    private val requested = ConcurrentHashMap<String, Long>()

    /** The players being checked now. */
    private val checking: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** The last key check (token exchange) of `POST /me/garmin/key` by player, for its throttle. */
    private val keyExchanges = ConcurrentHashMap<String, Long>()

    /** Tokens by player, in memory only (a restart exchanges the keys anew). */
    private val tokens = ConcurrentHashMap<String, GarminToken>()
    private val locks = ConcurrentHashMap<String, ReentrantLock>()
    private val wakeLock = ReentrantLock()
    private val wake = wakeLock.newCondition()
    private var woken = false

    @Volatile
    private var stopping = false
    private var thread: Thread? = null

    /** Whether the host offers it (a secret is configured). */
    val offered: Boolean get() = vault != null

    init {
        for (row in game.withStore { it.loadGarminKeys() }) {
            val state =
                try {
                    GebitesJson.decodeFromString(GarminCheckState.serializer(), row.stateJson)
                } catch (_: SerializationException) {
                    // Starts over: the next check lists the activities again, their runs are found by id
                    GarminCheckState()
                } catch (_: IllegalArgumentException) {
                    GarminCheckState()
                }
            records[row.playerId] = GarminRecord(row.playerId, row.sealedKey, row.intervalMinutes, row.addedAtMs, state)
        }
        if (vault != null) {
            val unreadable = records.values.count { vault.open(it.playerId, it.sealedKey) == null }
            if (unreadable > 0) {
                log.warn(
                    "{} of {} Garmin keys do not open with this secret (was it changed?): their players have to add " +
                        "them again",
                    unreadable,
                    records.size,
                )
            }
        }
    }

    /** `GET /me/garmin`. */
    fun state(player: PlayerRow): GarminStateDto = stateOf(player.id, clock())

    /**
     * `POST /me/garmin/key`: checks the key with one token exchange and keeps it sealed unless Garmin refuses it; the
     * first check runs in the background. Garmin unreachable or busy: kept unchecked, the next check tells (as on the
     * phone). At most one exchange per player every [GarminIntervals.CHECK_NOW_MIN_GAP_MS] and none during a rate
     * limit: else kept unchecked, its backoff carried over, and checked once the gap is over.
     */
    fun addKey(
        player: PlayerRow,
        req: GarminKeyRequest,
    ): GarminStateDto {
        val vault = vault ?: throw off()
        if (!req.acceptedTerms) throw ApiException(400, GarminErrors.TERMS, "The notices have to be accepted first")
        if (req.intervalMinutes !in GarminIntervals.ALLOWED) throw badInterval()
        val key = GarminRules.key(req.key) ?: throw ApiException(400, GarminErrors.BAD_KEY, "That is no Garmin key")
        return serving(player.id) {
            if (phoneHolds(player.id)) {
                throw ApiException(409, GarminErrors.ON_PHONE, "Your Garmin key is on your phone")
            }
            val now = clock()
            val before = records[player.id]?.state
            val limited = before?.status == GarminCheckStatus.RATE_LIMITED && (before.retryAtMs ?: 0) > now
            val lastExchange = keyExchanges[player.id]
            val recent = lastExchange != null && now - lastExchange in 0 until GarminIntervals.CHECK_NOW_MIN_GAP_MS
            var error: GarminError? = null
            // Garmin is asked at most once per gap, and not while it asked to wait: else kept unchecked
            val token =
                if (limited || recent) {
                    null
                } else {
                    keyExchanges[player.id] = now
                    try {
                        garmin.token(key)
                    } catch (_: GarminError.KeyRejected) {
                        throw ApiException(422, GarminErrors.KEY_REJECTED, "Garmin refused this key")
                    } catch (e: GarminError) {
                        log.warn("The Garmin key of {} is kept unchecked: {}", player.name, e.message)
                        error = e
                        null
                    }
                }
            // Added again soon after, or while waiting: the backoff carries over
            val carried =
                if (before != null && (limited || recent)) {
                    GarminCheckState(
                        status = if (limited) GarminCheckStatus.RATE_LIMITED else GarminCheckStatus.NOT_CHECKED,
                        retryAtMs = before.retryAtMs,
                        failures = before.failures,
                        rateLimits = before.rateLimits,
                        fitFailures = before.fitFailures,
                    )
                } else {
                    GarminCheckState()
                }
            val state =
                if (error is GarminError.RateLimited) {
                    // Garmin asked to wait: the new key waits too (the longer of the old and the new wait)
                    val waited = failed(player.id, GarminCheckState(rateLimits = before?.rateLimits ?: 0), error, now)
                    val oldUntil = before?.retryAtMs?.takeIf { limited } ?: 0
                    waited.copy(retryAtMs = maxOf(waited.retryAtMs ?: 0, oldUntil))
                } else {
                    carried
                }
            val record = GarminRecord(player.id, vault.seal(player.id, key), req.intervalMinutes, now, state)
            game.withStore { it.putGarminKey(record.toRow()) }
            records[player.id] = record
            tokens.remove(player.id)
            token?.let { tokens[player.id] = GarminToken(it.value, GarminRules.validUntil(it.value, now)) }
            log.info("{} put their Garmin key on the server", player.name)
            // The first check runs in the background: at once, or once the gap since the last key check is over
            val at = if (recent && lastExchange != null) lastExchange + GarminIntervals.CHECK_NOW_MIN_GAP_MS else now
            request(player.id, at)
            stateOf(player.id, now)
        }
    }

    /** `POST /me/garmin/interval`. */
    fun setInterval(
        player: PlayerRow,
        req: GarminIntervalRequest,
    ): GarminStateDto {
        if (vault == null) throw off()
        if (req.intervalMinutes !in GarminIntervals.ALLOWED) throw badInterval()
        return serving(player.id) {
            val record = records[player.id] ?: throw noKey()
            save(record.copy(intervalMinutes = req.intervalMinutes))
            stateOf(player.id, clock())
        }
    }

    /**
     * `POST /me/garmin/check` (Check now): asks the background for a check at once and answers the state (with
     * [GarminStateDto.checking]); 429 `too_soon` within [GarminIntervals.CHECK_NOW_MIN_GAP_MS] of the last check. A
     * refused key, a rate limit not over yet, a check asked for already or one under way answer the state as it is.
     */
    fun checkNow(player: PlayerRow): GarminStateDto {
        if (vault == null) throw off()
        tryLocked(player.id) {
            val record = records[player.id] ?: throw noKey()
            val now = clock()
            val state = record.state
            val last = state.lastCheckedMs
            if (last != null && now - last in 0 until GarminIntervals.CHECK_NOW_MIN_GAP_MS) {
                throw ApiException(429, GarminErrors.TOO_SOON, "Garmin was checked a moment ago")
            }
            val waiting = state.status == GarminCheckStatus.RATE_LIMITED && (state.retryAtMs ?: 0) > now
            if (state.status != GarminCheckStatus.KEY_REJECTED && !waiting && !requested.containsKey(player.id)) {
                request(player.id, now)
            }
        }
        // Busy (a check under way): the state says so
        if (!records.containsKey(player.id)) throw noKey()
        return stateOf(player.id, clock())
    }

    /** `POST /me/garmin/remove`: the key and the state go (also when the host no longer offers it). */
    fun remove(player: PlayerRow): GarminStateDto =
        serving(player.id) {
            tokens.remove(player.id)
            requested.remove(player.id)
            keyExchanges.remove(player.id)
            if (records.remove(player.id) != null) {
                game.withStore { it.deleteGarminKey(player.id) }
                log.info("{} removed their Garmin key from the server", player.name)
            }
            stateOf(player.id, clock())
        }

    /** `POST /me/garmin/phone`: whether the calling device holds a key of its own; 409 while the server holds one. */
    fun phone(
        caller: Caller,
        req: GarminPhoneRequest,
    ): GarminStateDto {
        val id = caller.player.id
        return serving(id) {
            if (req.holds && records.containsKey(id)) {
                throw ApiException(409, GarminErrors.ON_SERVER, "Your Garmin key is on the server")
            }
            val now = clock()
            game.withStore { it.setGarminPhone(id, caller.deviceId, req.holds, now) }
            stateOf(id, now)
        }
    }

    /**
     * `POST /me/garmin/import/{activityId}`: Import anyway on a skipped activity, or with [again] Import again on one
     * whose run the player deleted (a new run). Downloaded again and imported without the checks while it is less
     * than 24 hours old; answers the upload's result. 404 `no_activity` (not listed, or not skipped or deleted), 409
     * `too_old`, 422 `not_importable` (the file gives no run), 502 `garmin_failed` (Garmin unreachable, busy or
     * refusing the key).
     */
    fun importActivity(
        player: PlayerRow,
        activityId: Long,
        again: Boolean,
    ): UploadResult {
        val vault = vault ?: throw off()
        return serving(player.id) {
            val record = records[player.id] ?: throw noKey()
            val now = clock()
            val state = record.state
            val seen = state.seen(activityId) ?: throw noActivity()
            val slot = game.importSlot(player.id, Imports.KIND_GARMIN, activityId.toString())
            val allowed = if (again) slot.deletedBefore else seen.outcome in SKIPPED && !slot.deletedBefore
            if (!allowed) throw noActivity()
            if (!Imports.isFresh(seen.endMs, now)) throw tooOld()
            if (state.status == GarminCheckStatus.KEY_REJECTED) throw garminFailed("Garmin refused the key")
            if (state.status == GarminCheckStatus.RATE_LIMITED && (state.retryAtMs ?: 0) > now) {
                throw garminFailed("Garmin asked to wait")
            }
            val key = vault.open(player.id, record.sealedKey)
            if (key == null) {
                save(record.copy(state = keyLost(state)))
                throw garminFailed("The key has to be added again")
            }

            fun settle(outcome: String) = save(record.copy(state = state.with(seen.copy(outcome = outcome))))
            val bytes =
                try {
                    session(player.id, key, now).fit(activityId)
                } catch (f: FileError) {
                    val e = f.error
                    log.warn("Garmin import by hand for {} failed: {}", player.name, e.message)
                    if (e is GarminError.Server && e.status !in 400..499) {
                        save(record.copy(state = failed(player.id, state, e, now)))
                        throw garminFailed("Garmin did not serve the file")
                    }
                    settle(GarminOutcomes.UNREADABLE)
                    throw notImportable()
                } catch (e: GarminError) {
                    // The token exchange failed: a failed check, the file is not judged
                    log.warn("Garmin import by hand for {} failed: {}", player.name, e.message)
                    save(record.copy(state = failed(player.id, state, e, now)))
                    throw garminFailed("Garmin did not answer")
                }
            val run =
                when (val built = build(activityId, bytes, slot.id, now)) {
                    is Built.Ok -> {
                        built.run
                    }

                    is Built.No -> {
                        built.outcome?.let(::settle)
                        throw if (built.outcome == GarminOutcomes.STALE) tooOld() else notImportable()
                    }
                }
            val result =
                try {
                    game.upload(player, run.toUpload())
                } catch (e: ApiException) {
                    when (e.code) {
                        STALE_IMPORT -> {
                            settle(GarminOutcomes.STALE)
                            throw tooOld()
                        }

                        BAD_RUN -> {
                            settle(GarminOutcomes.NOT_IMPORTABLE)
                            throw notImportable()
                        }

                        else -> {
                            throw e
                        }
                    }
                }
            val outcome = if (result.deleted) GarminOutcomes.DELETED else GarminOutcomes.IMPORTED
            val imported =
                seen.copy(
                    startMs = run.startedAtMs,
                    endMs = run.endedAtMs,
                    outcome = outcome,
                    runId = result.runId,
                    distanceM = run.distanceM,
                )
            save(record.copy(state = state.with(imported)))
            log.info("{} imported Garmin activity by hand{}", player.name, if (again) " again" else "")
            result
        }
    }

    /** Starts the checks in the background; nothing when the host does not offer Garmin. */
    fun start() {
        if (vault == null || thread != null) return
        thread =
            Thread(::loop, "gebites-garmin").apply {
                isDaemon = true
                start()
            }
    }

    private fun loop() {
        // A first wait, so a restart does not hit Garmin at once (unless a request asks)
        var pause = idleMs
        while (true) {
            wakeLock.withLock {
                if (!woken && !stopping) wake.await(pause, TimeUnit.MILLISECONDS)
                woken = false
            }
            if (stopping) return
            val checked =
                try {
                    runDue()
                } catch (t: Throwable) {
                    // Never the key: Garmin errors name the call and the status only
                    log.error("Garmin checks failed: {}", t.javaClass.name, t)
                    false
                }
            pause = if (checked) gapMs else idleMs
        }
    }

    /** Wakes the background checks: a check was asked for. */
    private fun wakeUp() {
        wakeLock.withLock {
            woken = true
            wake.signalAll()
        }
    }

    /** Asks for a check of player [playerId] at [atMs] (now or later) and wakes the background checks. */
    private fun request(
        playerId: String,
        atMs: Long,
    ) {
        requested[playerId] = atMs
        wakeUp()
    }

    /**
     * Checks the most overdue player whose check is due, if any; whether one was checked. A player a request is
     * busy with is left for the next round, one unknown to the game is dropped. The background loop calls it; tests
     * call it directly.
     */
    fun runDue(): Boolean {
        if (vault == null || stopping) return false
        val now = clock()
        val due =
            records.values
                .mapNotNull { r -> dueAt(r)?.takeIf { it <= now }?.let { r to it } }
                .sortedBy { it.second }
                .map { it.first }
        for (next in due) {
            if (stopping) return false
            val player = game.player(next.playerId)
            if (player == null) {
                // Not in the game (any more): never due again
                records.remove(next.playerId)
                requested.remove(next.playerId)
                log.warn("Dropped the Garmin checks of unknown player {}", next.playerId)
                continue
            }
            val ran =
                tryLocked(player.id, waitMs = 0) {
                    // Changed meanwhile (removed, checked)?
                    val record = records[player.id] ?: return@tryLocked false
                    val at = clock()
                    if ((dueAt(record) ?: return@tryLocked false) > at) return@tryLocked false
                    checking += player.id
                    try {
                        check(player, record, null, at)
                    } finally {
                        checking -= player.id
                    }
                    true
                }
            if (ran == true) return true
        }
        return false
    }

    /** Stops the checks: no call to Garmin starts any more, and the check under way ends with its next one. */
    override fun close() {
        stopping = true
        wakeUp()
        thread?.join(JOIN_MS)
    }

    /** When [record]'s next check is due: its interval after the last one, not before the backoff; null: never. */
    private fun dueAt(record: GarminRecord): Long? {
        val state = record.state
        val asked = requested[record.playerId]
        if (state.status == GarminCheckStatus.KEY_REJECTED && asked == null) return null
        val limitedUntil = state.retryAtMs.takeIf { state.status == GarminCheckStatus.RATE_LIMITED } ?: 0L
        // Asked for: no wait for failures, but for a rate limit
        if (asked != null) return maxOf(asked, limitedUntil)
        val next = state.lastCheckedMs?.let { it + record.intervalMinutes * MINUTE_MS } ?: 0L
        return maxOf(next, state.retryAtMs ?: 0L)
    }

    /**
     * One check of [player]'s [record] at [nowMs] (with [key] when known already): the activities of the last two
     * days, each new one looked at ([look]), the state saved after each and at the end. Call under the player's lock.
     */
    private fun check(
        player: PlayerRow,
        record: GarminRecord,
        key: GarminKey?,
        nowMs: Long,
    ) {
        val vault = vault ?: return
        requested.remove(player.id)
        val opened = key ?: vault.open(player.id, record.sealedKey)
        if (opened == null) {
            log.warn("The Garmin key of {} does not open with this secret: it has to be added again", player.name)
            save(record.copy(state = keyLost(record.state.copy(lastCheckedMs = nowMs))))
            return
        }
        // Saved however the check ends, so a failure is never retried without its backoff
        var state = record.state.copy(lastCheckedMs = nowMs)
        try {
            val session = session(player.id, opened, nowMs)
            for (activity in session.recentActivities()) {
                if (state.seen(activity.activityId) != null) continue
                val seen = look(player, activity, state, session, nowMs) ?: continue
                state = state.with(seen)
                save(record.copy(state = state))
            }
            state =
                state.copy(
                    status = GarminCheckStatus.OK,
                    retryAtMs = null,
                    failures = 0,
                    rateLimits = 0,
                )
        } catch (_: Stopping) {
            // Cut off by closing: what was seen stays, the check counts as made
            log.info("Garmin check for {} cut off by stopping", player.name)
        } catch (e: FitFailed) {
            log.warn("Garmin check for {} failed: {}", player.name, e.error.message)
            state = failed(player.id, state.copy(fitFailures = state.fitFailures + (e.id to e.tries)), e.error, nowMs)
        } catch (e: GarminError) {
            log.warn("Garmin check for {} failed: {}", player.name, e.message)
            state = failed(player.id, state, e, nowMs)
        } catch (e: Exception) {
            // A bug, or the database: a failure with its backoff, not the end of the checks
            log.error("Garmin check for {} failed", player.name, e)
            state = failed(player.id, state, GarminError.Local(e.javaClass.simpleName), nowMs)
        } finally {
            try {
                save(record.copy(state = state.pruned(nowMs - GarminRules.KEEP_MS)))
            } catch (_: ClosedException) {
                log.info("Garmin check for {} not saved: the server is stopping", player.name)
            }
        }
    }

    /** Thrown instead of a call to Garmin once closing. */
    private class Stopping : RuntimeException()

    private fun running() {
        if (stopping) throw Stopping()
    }

    /** A download of [id] that Garmin failed to serve, its [tries] so far: ends the check with [error]. */
    private class FitFailed(
        val id: Long,
        val tries: GarminFitTries,
        val error: GarminError.Server,
    ) : RuntimeException()

    /**
     * What becomes of [activity]: null when it is ignored (not a run, walk or hike, manual, older) or to be tried again
     * later, else what was seen; a run is imported on the way. Garmin errors other than an unreadable file go up.
     */
    private fun look(
        player: PlayerRow,
        activity: GarminActivity,
        state: GarminCheckState,
        session: GarminSession,
        nowMs: Long,
    ): GarminSeen? {
        val (_, type, start, end) = GarminRules.listed(activity, nowMs) ?: return null
        val id = activity.activityId

        fun seen(
            outcome: String,
            runId: String? = null,
            run: RecordedRun? = null,
            kmh: Int? = null,
            overlapRunId: String? = null,
        ) = GarminSeen(
            id = id,
            startMs = run?.startedAtMs ?: start,
            endMs = run?.endedAtMs ?: end,
            typeKey = type,
            outcome = outcome,
            runId = runId,
            distanceM = run?.distanceM ?: activity.distance,
            kmh = kmh,
            overlapRunId = overlapRunId,
        )

        val slot = game.importSlot(player.id, Imports.KIND_GARMIN, id.toString())
        if (slot.deletedBefore) return seen(GarminOutcomes.DELETED)
        // Imported already (by the app on a phone before, or by an earlier check)
        if (slot.live) return seen(GarminOutcomes.IMPORTED, slot.id)
        if (activity.startLatitude == null) return seen(GarminOutcomes.NO_GPS)
        if (!Imports.isFresh(end, nowMs)) return seen(GarminOutcomes.STALE)
        val bytes =
            try {
                session.fit(id)
            } catch (f: FileError) {
                val e = f.error
                // Unreadable, or refused (404, a 401 or 403 with a fresh token): the others go on
                if (e !is GarminError.Server || e.status in 400..499) return seen(GarminOutcomes.UNREADABLE)
                // Garmin failing on this file: retried a few checks, then given up, so it never blocks the rest
                val tries = (state.fitFailures[id]?.tries ?: 0) + 1
                if (tries >= GarminRules.FIT_TRIES) return seen(GarminOutcomes.UNREADABLE)
                throw FitFailed(id, GarminFitTries(tries, end), e)
            }
        val run =
            when (val built = build(id, bytes, slot.id, nowMs)) {
                is Built.Ok -> built.run
                is Built.No -> return built.outcome?.let { seen(it) }
            }
        // Nobody is asked here, so the narrow duplicate rule: one of the player's runs has to cover half of this one
        val kmh = RunChecks.fastKmh(run)
        val covering = RunChecks.coveringRun(run, game.liveRuns(player.id))?.id
        if (kmh != null || covering != null) {
            log.info("Skipped a Garmin activity of {} ({})", player.name, if (kmh != null) "fast" else "duplicate")
            val outcome = if (kmh != null) GarminOutcomes.SKIPPED_FAST else GarminOutcomes.SKIPPED_DUPLICATE
            return seen(outcome, run = run, kmh = kmh, overlapRunId = covering)
        }
        val result =
            try {
                game.upload(player, run.toUpload())
            } catch (e: ApiException) {
                return when (e.code) {
                    STALE_IMPORT -> seen(GarminOutcomes.STALE)
                    BAD_RUN -> seen(GarminOutcomes.NOT_IMPORTABLE)
                    else -> throw e
                }
            }
        if (result.deleted) return seen(GarminOutcomes.DELETED)
        log.info("Imported a Garmin run of {}", player.name)
        return seen(GarminOutcomes.IMPORTED, result.runId, run)
    }

    /** The run of a FIT file, or why there is none. */
    private sealed interface Built {
        data class Ok(
            val run: RecordedRun,
        ) : Built

        /** No run: the [outcome] to remember, null to try again later (a clock that is off for now). */
        data class No(
            val outcome: String?,
        ) : Built
    }

    /** The run [runId] of Garmin activity [activityId] from its FIT file [bytes], as the app builds it. */
    private fun build(
        activityId: Long,
        bytes: ByteArray,
        runId: String,
        nowMs: Long,
    ): Built {
        val fit =
            try {
                Fit.decode(bytes)
            } catch (_: FitException) {
                return Built.No(GarminOutcomes.UNREADABLE)
            }
        if (fit.points.isEmpty()) return Built.No(GarminOutcomes.NO_GPS)
        val sourceKey = Imports.sourceKey(Imports.KIND_GARMIN, activityId.toString())
        return when (val outcome = Imports.buildRun(runId, fit.segments, Imports.SOURCE_GARMIN, nowMs, sourceKey)) {
            is ImportOutcome.Ok -> Built.Ok(outcome.run)
            is ImportOutcome.Stale -> Built.No(GarminOutcomes.STALE)
            is ImportOutcome.FromFuture -> Built.No(null)
            ImportOutcome.TooFewPoints -> Built.No(GarminOutcomes.NO_GPS)
            else -> Built.No(GarminOutcomes.NOT_IMPORTABLE)
        }
    }

    /** [state] after the error [e] at [nowMs]: the status, and when to try again. */
    private fun failed(
        playerId: String,
        state: GarminCheckState,
        e: GarminError,
        nowMs: Long,
    ): GarminCheckState =
        when (e) {
            is GarminError.KeyRejected -> {
                tokens.remove(playerId)
                keyLost(state)
            }

            is GarminError.RateLimited -> {
                state.copy(
                    status = GarminCheckStatus.RATE_LIMITED,
                    retryAtMs = nowMs + GarminRules.rateLimitWaitMs(e.retryAfterMs, state.rateLimits),
                    rateLimits = state.rateLimits + 1,
                )
            }

            else -> {
                val failures = state.failures + 1
                state.copy(
                    status = GarminCheckStatus.FAILING,
                    failures = failures,
                    retryAtMs = GarminRules.failureWaitMs(failures)?.let { nowMs + it },
                )
            }
        }

    /** [state] with the key refused (or no longer opening): no checks until a new key is added. */
    private fun keyLost(state: GarminCheckState) =
        state.copy(status = GarminCheckStatus.KEY_REJECTED, retryAtMs = null, failures = 0)

    /** The token session of one check of player [playerId] with [key] at [nowMs], its token kept in memory. */
    private fun session(
        playerId: String,
        key: GarminKey,
        nowMs: Long,
    ) = GarminSession(garmin, key, nowMs, { tokens[playerId] }) { token ->
        if (token == null) tokens.remove(playerId) else tokens[playerId] = token
    }

    /** Keeps [record] in memory and in the database. Call under its player's lock. */
    private fun save(record: GarminRecord) {
        records[record.playerId] = record
        game.withStore { it.updateGarminKey(record.playerId, record.intervalMinutes, record.toRow().stateJson) }
    }

    /** Whether a device of player [playerId] said it holds a key of its own (signed-out devices say nothing). */
    private fun phoneHolds(playerId: String): Boolean = game.withStore { it.garminPhones(playerId) }.isNotEmpty()

    /** What `GET /me/garmin` answers for player [playerId] at [nowMs]. */
    private fun stateOf(
        playerId: String,
        nowMs: Long,
    ): GarminStateDto {
        val record = records[playerId]
        if (record == null) {
            val place = if (phoneHolds(playerId)) GarminPlace.PHONE else GarminPlace.NONE
            return GarminStateDto(offered = offered, place = place)
        }
        val state = record.state
        return GarminStateDto(
            offered = offered,
            place = GarminPlace.SERVER,
            checking = requested.containsKey(playerId) || playerId in checking,
            intervalMinutes = record.intervalMinutes,
            status = state.status,
            lastCheckedMs = state.lastCheckedMs,
            nextCheckMs = if (offered) dueAt(record)?.coerceAtLeast(nowMs) else null,
            activities =
                state.activities
                    .filter { it.endMs >= nowMs - GarminRules.LIST_WINDOW_MS }
                    .sortedByDescending { it.startMs }
                    .map { row(playerId, it, nowMs) },
        )
    }

    /** [seen] as the Import card lists it at [nowMs]: a skip too old is stale, an imported run deleted since deleted. */
    private fun row(
        playerId: String,
        seen: GarminSeen,
        nowMs: Long,
    ): GarminActivityDto {
        val fresh = Imports.isFresh(seen.endMs, nowMs)
        val outcome =
            when {
                seen.outcome in SKIPPED && !fresh -> {
                    GarminOutcomes.STALE
                }

                seen.outcome == GarminOutcomes.IMPORTED &&
                    game.importSlot(playerId, Imports.KIND_GARMIN, seen.id.toString()).deletedBefore -> {
                    GarminOutcomes.DELETED
                }

                else -> {
                    seen.outcome
                }
            }
        val canImport = fresh && (outcome in SKIPPED || outcome == GarminOutcomes.DELETED)
        return GarminActivityDto(
            id = seen.id,
            startMs = seen.startMs,
            endMs = seen.endMs,
            typeKey = seen.typeKey,
            outcome = outcome,
            runId = seen.runId.takeIf { outcome == GarminOutcomes.IMPORTED },
            distanceM = seen.distanceM,
            kmh = seen.kmh,
            overlapRunId = seen.overlapRunId,
            importUntilMs = if (canImport) seen.endMs + Imports.MAX_AGE_MS else null,
        )
    }

    /**
     * [block] under player [playerId]'s lock, waiting for it at most [waitMs]; null when it stays busy.
     */
    private inline fun <T> tryLocked(
        playerId: String,
        waitMs: Long = LOCK_WAIT_MS,
        block: () -> T,
    ): T? {
        val lock = locks.computeIfAbsent(playerId) { ReentrantLock() }
        if (!lock.tryLock(waitMs, TimeUnit.MILLISECONDS)) return null
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    /**
     * A request's [block] under player [playerId]'s lock: 409 `garmin_busy` when it stays busy (a check or another
     * request under way), 503 once the server is stopping.
     */
    private inline fun <T> serving(
        playerId: String,
        block: () -> T,
    ): T {
        if (stopping) throw stoppingError()
        val busy = ApiException(409, GarminErrors.BUSY, "Garmin is being checked for you: try again in a moment")
        try {
            return tryLocked(playerId, block = block) ?: throw busy
        } catch (_: Stopping) {
            throw stoppingError()
        } catch (_: ClosedException) {
            throw stoppingError()
        }
    }

    private fun stoppingError() = ApiException(503, "unavailable", "The server is stopping")

    private fun off() = ApiException(403, GarminErrors.OFF, "This server does not fetch Garmin runs")

    private fun noKey() = ApiException(409, GarminErrors.NO_KEY, "No Garmin key on the server")

    private fun badInterval() =
        ApiException(400, GarminErrors.BAD_INTERVAL, "The interval is one of ${GarminIntervals.ALLOWED} minutes")

    private fun noActivity() = ApiException(404, GarminErrors.NO_ACTIVITY, "No such activity to import")

    private fun tooOld() = ApiException(409, GarminErrors.TOO_OLD, "Imported runs must have ended in the last 24 hours")

    private fun notImportable() = ApiException(422, GarminErrors.NOT_IMPORTABLE, "The activity gives no run")

    private fun garminFailed(why: String) = ApiException(502, GarminErrors.FAILED, why)

    companion object {
        /** Nobody due: looked at again this often. */
        const val IDLE_MS = 60_000L

        /** Between two checks in a row (several players due at once): spread out. */
        const val GAP_MS = 10_000L

        /** How long a request waits for its player's lock. */
        const val LOCK_WAIT_MS = 2_000L

        /** How long closing waits for a check under way. */
        const val JOIN_MS = 30_000L

        private const val MINUTE_MS = 60_000L
        private const val STALE_IMPORT = "stale_import"
        private const val BAD_RUN = "bad_run"

        val SKIPPED = setOf(GarminOutcomes.SKIPPED_FAST, GarminOutcomes.SKIPPED_DUPLICATE)
    }
}
