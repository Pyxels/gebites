package de.gebites.app.imports.garmin

import androidx.compose.runtime.Immutable
import de.gebites.app.imports.ImportChecks
import de.gebites.app.imports.ImportError
import de.gebites.app.imports.ImportResult
import de.gebites.app.imports.ImportWarning
import de.gebites.app.imports.RunImporter
import de.gebites.app.logWarn
import de.gebites.core.GebitesJson
import de.gebites.core.RecordedRun
import de.gebites.core.RunInfo
import de.gebites.core.imports.Imports
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.Base64

/** Who asks for a check: the app coming on screen, the background job, or Check now. */
enum class GarminTrigger { Foreground, Background, Manual }

/**
 * What a check did: the runs it [imported] (saved, not uploaded yet: the caller syncs), and the activities skipped in
 * the background that the player has not been told about yet ([skipsToTell]: each is handed out once, while Import
 * anyway still works; always empty for a check on screen).
 */
data class GarminCheck(
    val imported: List<RecordedRun> = emptyList(),
    val skipsToTell: List<GarminSeen> = emptyList(),
) {
    companion object {
        /** No check, or one that found nothing. */
        val NONE = GarminCheck()
    }
}

/**
 * An activity as the Import screen's Garmin card lists it; [canImportAnyway] for a skip still within 24 hours,
 * [canImportAgain] for one whose run the player deleted, still within 24 hours.
 */
@Immutable
data class GarminRow(
    val id: Long,
    val startMs: Long,
    val endMs: Long,
    val typeKey: String,
    val outcome: GarminOutcome,
    val runId: String?,
    val distanceM: Double?,
    val kmh: Int?,
    val overlapStartMs: Long?,
    val canImportAnyway: Boolean,
    val canImportAgain: Boolean = false,
)

/** The Garmin section of the settings and the Import screen's card. */
@Immutable
data class GarminUi(
    val hasKey: Boolean = false,
    /** The key was stored but no longer opens on this phone: it has to be added again. */
    val keyLost: Boolean = false,
    val status: GarminStatus = GarminStatus.NotChecked,
    val lastCheckedMs: Long? = null,
    val retryAtMs: Long? = null,
    /** Imported and skipped among [rows]. */
    val imported: Int = 0,
    val skipped: Int = 0,
    /** Activities of the last two days, newest first. */
    val rows: List<GarminRow> = emptyList(),
    /** A check, a key check or Import anyway is under way. */
    val busy: Boolean = false,
)

/** What saving a key did. */
enum class SetKeyResult {
    /** Garmin took it; it is stored. */
    Saved,

    /** Stored without a check (no connection, or Garmin busy): the next check tells. */
    Unchecked,

    /** Garmin refused it: nothing stored. */
    Rejected,

    /** Empty, or not a key at all: nothing stored. */
    Invalid,

    /** The phone could not store it safely (the Keystore failed): nothing stored. */
    Failed,
}

/**
 * The Garmin Connect import: with the player's own Personal API key it lists their recent activities and imports
 * each new run, walk or hike with GPS that ended less than 24 hours ago, like a GPX import. One that looks like a
 * ride, or that a run on the phone covers at least half of ([ImportChecks.skipReasons]), is not saved but listed,
 * with Import anyway; a skip made in the background is handed back for a notification, once ([GarminCheck]). Every
 * activity is downloaded at most once (the [store] remembers each for 7 days), except through Import anyway; one the
 * player deleted comes back only through Import again ([importAgain]). No check while a run records, so the phone's
 * own run is saved before its watch copy is looked at. Errors back off: a refused key stops the checks until a new one
 * is saved, a rate limit waits, failures in a row wait longer. One check at a time.
 */
class GarminSync(
    private val api: GarminApi,
    private val secrets: GarminSecrets,
    private val store: GarminStateStore,
    private val importer: RunImporter,
    /** The runs on this phone, for the duplicate check. */
    private val runs: () -> List<RunInfo>,
    /** Whether a run records (or is paused). */
    private val recording: () -> Boolean,
    /** My player id; nothing happens without an account. */
    private val me: () -> String?,
    private val clock: () -> Long,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val mutableUi = MutableStateFlow(GarminUi())
    private val mutableImports = MutableSharedFlow<List<RecordedRun>>(extraBufferCapacity = 8)

    val ui: StateFlow<GarminUi> = mutableUi.asStateFlow()

    /** Runs the background job imported, for the app on screen to say so (the job posts a notification otherwise). */
    val backgroundImports: SharedFlow<List<RecordedRun>> = mutableImports.asSharedFlow()

    /** A download of [id] that Garmin failed to serve, its [failure]'s tries so far: ends the check with [error]. */
    private class FitFailed(
        val id: Long,
        val failure: GarminFitFailure,
        val error: GarminError.Server,
    ) : RuntimeException()

    /** An error of the download itself (not of the token for it): it concerns this file. */
    private class FileError(
        val error: GarminError,
    ) : RuntimeException()

    /** Reads the state from disk into [ui] (at start-up, and when the Import screen or the settings open). */
    suspend fun refresh() {
        withContext(io) { publish() }
    }

    /**
     * Checks Garmin for new activities, when due for [trigger]; the runs it imported (saved, not uploaded yet: the
     * caller syncs) and, in the background, the skips to tell the player about.
     */
    suspend fun check(trigger: GarminTrigger): GarminCheck =
        mutex.withLock {
            withContext(io) {
                try {
                    checkLocked(trigger)
                } finally {
                    mutableUi.update { it.copy(busy = false) }
                    publish()
                }
            }
        }

    private fun checkLocked(trigger: GarminTrigger): GarminCheck {
        val me = me() ?: return GarminCheck.NONE
        if (!secrets.hasKey() || recording()) return GarminCheck.NONE
        val now = clock()
        var state = store.load()
        if (!due(state, trigger, now)) return GarminCheck.NONE
        val background = trigger == GarminTrigger.Background
        mutableUi.update { it.copy(busy = true) }
        // Saved however the check ends, so a failure is never retried without its backoff
        state = state.copy(lastCheckedMs = now)
        val imported = ArrayList<RecordedRun>()
        try {
            val key =
                when (val stored = secrets.key()) {
                    StoredKey.None -> {
                        return GarminCheck.NONE
                    }

                    StoredKey.Lost -> {
                        state = GarminStateData(keyLost = true)
                        return GarminCheck.NONE
                    }

                    StoredKey.Unavailable -> {
                        throw GarminError.Local("keystore")
                    }

                    is StoredKey.Present -> {
                        stored.key
                    }
                }
            val session = TokenSession(key, now)
            for (activity in recentActivities(session, now)) {
                // A run started meanwhile: its own copy is saved first, the watch copy waits for the next check
                if (recording()) break
                val (seen, run) = look(activity, state, session, me, now) ?: continue
                // Nobody sees a skip made in the background: it is told by a notification, at the end of a check
                state = state.with(if (background && seen.outcome in SKIPPED) seen.copy(skipUntold = true) else seen)
                store.save(state)
                run?.let(imported::add)
            }
            state =
                state.copy(
                    lastOkMs = now,
                    status = GarminStatus.Ok,
                    retryAtMs = null,
                    failures = 0,
                    rateLimits = 0,
                )
        } catch (e: FitFailed) {
            logWarn(TAG, e.error.message.orEmpty())
            state = failed(state.copy(fitFailures = state.fitFailures + (e.id to e.failure)), e.error, now)
        } catch (e: GarminError) {
            logWarn(TAG, e.message.orEmpty())
            state = failed(state, e, now)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            // A bug or a platform failure (a keystore ProviderException): a failure with its backoff, not a crash
            logWarn(TAG, "check failed", e)
            state = failed(state, GarminError.Local(e.javaClass.simpleName), now)
        } finally {
            store.save(state.pruned(now - KEEP_MS))
        }
        if (!background) return GarminCheck(imported)
        if (imported.isNotEmpty()) mutableImports.tryEmit(imported)
        return GarminCheck(imported, takeUntoldSkips(now))
    }

    /**
     * The skips of background checks the player has not been told about (of this check, or of an earlier one that was
     * cut off before its end), marked as told before anything shows: each at most once.
     */
    private fun takeUntoldSkips(nowMs: Long): List<GarminSeen> {
        val state = store.load()
        val untold = state.untoldSkips(nowMs)
        val told = state.withSkipsTold()
        if (told !== state) store.save(told)
        return untold
    }

    /** Whether a check for [trigger] may run at [nowMs] given [state]. */
    private fun due(
        state: GarminStateData,
        trigger: GarminTrigger,
        nowMs: Long,
    ): Boolean {
        if (state.status == GarminStatus.KeyRejected) return false
        val retryAt = state.retryAtMs
        if (retryAt != null && nowMs < retryAt) {
            // Check now does not wait out failures, but a rate limit it does
            if (state.status == GarminStatus.RateLimited || trigger != GarminTrigger.Manual) return false
        }
        val last = state.lastCheckedMs ?: return true
        val since = nowMs - last
        return when (trigger) {
            GarminTrigger.Foreground -> since !in 0 until FOREGROUND_EVERY_MS

            GarminTrigger.Background -> since !in 0 until MIN_GAP_MS

            // Check now: not again within a minute, so taps cannot hammer Garmin
            GarminTrigger.Manual -> since !in 0 until MIN_GAP_MS
        }
    }

    /**
     * The activities ending in the last [LIST_WINDOW_MS], newest first: pages of [PAGE] (the list is newest first),
     * a further one only while a whole page is recent.
     */
    private fun recentActivities(
        session: TokenSession,
        nowMs: Long,
    ): List<GarminActivity> {
        val out = ArrayList<GarminActivity>()
        for (page in 0 until MAX_PAGES) {
            val list = session.call { api.activities(it, page * PAGE, PAGE) }
            val recent = list.filter { a -> a.endMs.let { it == null || it >= nowMs - LIST_WINDOW_MS } }
            out += recent
            if (list.size < PAGE || recent.size < list.size) break
        }
        return out
    }

    /**
     * What becomes of [activity]: null when it is ignored (seen before, not a run, walk or hike, manual, or older),
     * else what was seen and the run when one was saved. Garmin errors other than an unreadable file go up.
     */
    private fun look(
        activity: GarminActivity,
        state: GarminStateData,
        session: TokenSession,
        me: String,
        nowMs: Long,
    ): Pair<GarminSeen, RecordedRun?>? {
        val id = activity.activityId
        if (state.seen(id) != null) return null
        val type = activity.typeKey ?: return null
        if (type !in TYPES || activity.isManualActivity == true) return null
        val start = activity.startMs ?: return null
        val end = activity.endMs ?: return null
        if (end < nowMs - LIST_WINDOW_MS) return null

        fun seen(
            outcome: GarminOutcome,
            run: RecordedRun? = null,
            warnings: List<ImportWarning> = emptyList(),
        ) = GarminSeen(
            id = id,
            startMs = run?.startedAtMs ?: start,
            endMs = run?.endedAtMs ?: end,
            typeKey = type,
            outcome = outcome,
            runId = run?.id,
            distanceM = run?.distanceM ?: activity.distance,
            kmh = warnings.filterIsInstance<ImportWarning.Fast>().firstOrNull()?.kmh,
            overlapStartMs = warnings.filterIsInstance<ImportWarning.Duplicate>().firstOrNull()?.startedAtMs,
        )

        if (importer.isDeletedGarmin(id, me)) return seen(GarminOutcome.Deleted) to null
        importer.importedGarminRun(id, me)?.let { return seen(GarminOutcome.Imported, it) to null }
        if (activity.startLatitude == null) return seen(GarminOutcome.NoGps) to null
        if (!Imports.isFresh(end, nowMs)) return seen(GarminOutcome.Stale) to null
        val bytes =
            try {
                session.fit(id)
            } catch (f: FileError) {
                val e = f.error
                // Unreadable, or refused (404, a 401 or 403 with a fresh token): the others go on
                if (e !is GarminError.Server || e.status in 400..499) return seen(GarminOutcome.Unreadable) to null
                // Garmin failing on this file: retried a few checks, then given up, so it never blocks the rest
                val tries = (state.fitFailures[id]?.tries ?: 0) + 1
                if (tries >= FIT_TRIES) return seen(GarminOutcome.Unreadable) to null
                throw FitFailed(id, GarminFitFailure(tries, end), e)
            }
        return when (val result = importer.prepareGarmin(id, bytes, me)) {
            is ImportResult.Ready -> {
                val run = result.run
                // Nobody is asked here, so the narrow duplicate rule: a run on the phone has to cover half of this one
                val warnings = ImportChecks.skipReasons(run, runs())
                when {
                    warnings.any { it is ImportWarning.Fast } -> {
                        seen(GarminOutcome.SkippedFast, run, warnings) to null
                    }

                    warnings.isNotEmpty() -> {
                        seen(GarminOutcome.SkippedDuplicate, run, warnings) to null
                    }

                    else -> {
                        when (val saved = importer.save(run)) {
                            is ImportResult.Imported -> seen(GarminOutcome.Imported, saved.run) to saved.run

                            // Not remembered: the next check tries again
                            else -> null
                        }
                    }
                }
            }

            is ImportResult.AlreadyImported -> {
                seen(GarminOutcome.Imported, result.run) to null
            }

            is ImportResult.Imported -> {
                seen(GarminOutcome.Imported, result.run) to null
            }

            is ImportResult.Failed -> {
                outcomeOf(result.error)?.let { seen(it) to null }
            }
        }
    }

    /**
     * Import anyway on a skipped activity [activityId]: downloaded again and saved without the checks, while it is
     * less than 24 hours old. [ImportError.Stale] past that.
     */
    suspend fun importAnyway(activityId: Long): ImportResult = importByHand(activityId, again = false)

    /**
     * Import again on an activity whose run the player deleted (asked to confirm first): downloaded again and saved as
     * a new run without the checks, while it is less than 24 hours old. [ImportError.Stale] past that.
     */
    suspend fun importAgain(activityId: Long): ImportResult = importByHand(activityId, again = true)

    private suspend fun importByHand(
        activityId: Long,
        again: Boolean,
    ): ImportResult =
        mutex.withLock {
            withContext(io) {
                mutableUi.update { it.copy(busy = true) }
                try {
                    importByHandLocked(activityId, again)
                } finally {
                    mutableUi.update { it.copy(busy = false) }
                    publish()
                }
            }
        }

    private fun importByHandLocked(
        activityId: Long,
        again: Boolean,
    ): ImportResult {
        val me = me() ?: return ImportResult.Failed(ImportError.GarminFailed)
        val now = clock()
        var state = store.load()
        val seen =
            state.seen(activityId)?.takeIf {
                if (again) importer.isDeletedGarmin(activityId, me) else it.outcome in SKIPPED
            } ?: return ImportResult.Failed(ImportError.GarminFailed)
        if (!Imports.isFresh(seen.endMs, now)) return ImportResult.Failed(ImportError.Stale)
        val key =
            when (val stored = secrets.key()) {
                is StoredKey.Present -> {
                    stored.key
                }

                StoredKey.Lost -> {
                    store.save(GarminStateData(keyLost = true))
                    return ImportResult.Failed(ImportError.GarminFailed)
                }

                StoredKey.None, StoredKey.Unavailable -> {
                    return ImportResult.Failed(ImportError.GarminFailed)
                }
            }
        if (state.status == GarminStatus.RateLimited && (state.retryAtMs ?: 0) > now) {
            return ImportResult.Failed(ImportError.GarminFailed)
        }
        val bytes =
            try {
                TokenSession(key, now).fit(activityId)
            } catch (f: FileError) {
                val e = f.error
                logWarn(TAG, e.message.orEmpty())
                if (e is GarminError.Server && e.status !in 400..499) {
                    store.save(failed(state, e, now))
                    return ImportResult.Failed(ImportError.GarminFailed)
                }
                store.save(state.with(seen.copy(outcome = GarminOutcome.Unreadable)))
                return ImportResult.Failed(ImportError.NotFit)
            } catch (e: GarminError) {
                // The token exchange failed: a failed check, the file is not judged
                logWarn(TAG, e.message.orEmpty())
                store.save(failed(state, e, now))
                return ImportResult.Failed(ImportError.GarminFailed)
            }
        val result =
            when (val prepared = importer.prepareGarmin(activityId, bytes, me, again)) {
                is ImportResult.Ready -> importer.save(prepared.run)
                else -> prepared
            }
        state =
            when (result) {
                is ImportResult.Imported -> {
                    state.with(
                        seen.copy(
                            outcome = GarminOutcome.Imported,
                            runId = result.run.id,
                            distanceM = result.run.distanceM,
                        ),
                    )
                }

                is ImportResult.AlreadyImported -> {
                    state.with(seen.copy(outcome = GarminOutcome.Imported, runId = result.run.id))
                }

                is ImportResult.Failed -> {
                    outcomeOf(result.error)?.let { state.with(seen.copy(outcome = it)) } ?: state
                }

                is ImportResult.Ready -> {
                    state
                }
            }
        store.save(state)
        return result
    }

    /**
     * Checks [raw] with one token exchange and stores it unless Garmin refuses it. Offline (or Garmin busy) it is
     * stored unchecked. The state starts over.
     */
    suspend fun setKey(raw: String): SetKeyResult =
        mutex.withLock {
            withContext(io) {
                mutableUi.update { it.copy(busy = true) }
                try {
                    setKeyLocked(raw)
                } finally {
                    mutableUi.update { it.copy(busy = false) }
                    publish()
                }
            }
        }

    private fun setKeyLocked(raw: String): SetKeyResult {
        val text = raw.filterNot { it.isWhitespace() }
        if (text.isEmpty() || text.length > MAX_KEY_CHARS || text.any { it.code !in 0x21..0x7E }) {
            return SetKeyResult.Invalid
        }
        val key = GarminKey(text)
        val now = clock()
        var error: GarminError? = null
        val token =
            try {
                api.token(key)
            } catch (_: GarminError.KeyRejected) {
                return SetKeyResult.Rejected
            } catch (e: GarminError) {
                logWarn(TAG, e.message.orEmpty())
                error = e
                null
            }
        try {
            secrets.setKey(key)
        } catch (_: IllegalStateException) {
            return SetKeyResult.Failed
        }
        val before = store.load()
        store.clear()
        // Garmin asked to wait: the new key waits too (the longer of the old and the new wait)
        if (error is GarminError.RateLimited) {
            val limited = failed(GarminStateData(rateLimits = before.rateLimits), error, now)
            val oldUntil = before.retryAtMs.takeIf { before.status == GarminStatus.RateLimited } ?: 0
            store.save(limited.copy(retryAtMs = maxOf(limited.retryAtMs ?: 0, oldUntil)))
        } else if (before.status == GarminStatus.RateLimited && (before.retryAtMs ?: 0) > now && token == null) {
            store.save(GarminStateData(status = GarminStatus.RateLimited, retryAtMs = before.retryAtMs))
        }
        if (token == null) return SetKeyResult.Unchecked
        secrets.setToken(GarminToken(token.value, validUntil(token.value, now)))
        return SetKeyResult.Saved
    }

    /** Removes the key, the token and everything remembered. */
    suspend fun removeKey() {
        mutex.withLock {
            withContext(io) {
                secrets.clear()
                store.clear()
                publish()
            }
        }
    }

    /** One line for feedback reports: on or off and the status, never the key. */
    fun diagnostics(): String {
        val ui = ui.value
        return if (ui.hasKey) "on, status=${ui.status.name}" else "off"
    }

    /** [ui] from the stored state; runs looked up on disk, so on [io]. */
    private fun publish() {
        val state = store.load()
        val now = clock()
        val me = me()
        val rows =
            state.activities
                .filter { it.endMs >= now - ROWS_WINDOW_MS }
                .sortedByDescending { it.startMs }
                .map { row(it, me, now) }
        mutableUi.update {
            it.copy(
                hasKey = secrets.hasKey(),
                keyLost = state.keyLost,
                status = state.status,
                lastCheckedMs = state.lastCheckedMs,
                retryAtMs = state.retryAtMs,
                imported = rows.count { r -> r.outcome == GarminOutcome.Imported },
                skipped = rows.count { r -> r.outcome in SKIPPED },
                rows = rows,
            )
        }
    }

    private fun row(
        seen: GarminSeen,
        me: String?,
        nowMs: Long,
    ): GarminRow {
        val fresh = Imports.isFresh(seen.endMs, nowMs)
        val outcome =
            when {
                seen.outcome in SKIPPED && !fresh -> {
                    GarminOutcome.Stale
                }

                // Deleted from My runs since
                seen.outcome == GarminOutcome.Imported && me != null && importer.isDeletedGarmin(seen.id, me) -> {
                    GarminOutcome.Deleted
                }

                else -> {
                    seen.outcome
                }
            }
        return GarminRow(
            id = seen.id,
            startMs = seen.startMs,
            endMs = seen.endMs,
            typeKey = seen.typeKey,
            outcome = outcome,
            runId = seen.runId,
            distanceM = seen.distanceM,
            kmh = seen.kmh,
            overlapStartMs = seen.overlapStartMs,
            canImportAnyway = outcome in SKIPPED,
            canImportAgain = outcome == GarminOutcome.Deleted && fresh,
        )
    }

    /** [state] after the error [e] at [nowMs]: the status, and when to try again. */
    private fun failed(
        state: GarminStateData,
        e: GarminError,
        nowMs: Long,
    ): GarminStateData =
        when (e) {
            is GarminError.KeyRejected -> {
                secrets.clearToken()
                state.copy(status = GarminStatus.KeyRejected, retryAtMs = null, failures = 0)
            }

            is GarminError.RateLimited -> {
                val wait = e.retryAfterMs ?: backoff(RATE_LIMIT_WAIT_MS, state.rateLimits)
                state.copy(
                    status = GarminStatus.RateLimited,
                    retryAtMs = nowMs + wait.coerceIn(0, MAX_WAIT_MS),
                    rateLimits = state.rateLimits + 1,
                )
            }

            else -> {
                val failures = state.failures + 1
                val wait =
                    if (failures >=
                        FAILURES_BEFORE_WAIT
                    ) {
                        backoff(FAILURE_WAIT_MS, failures - FAILURES_BEFORE_WAIT)
                    } else {
                        null
                    }
                state.copy(
                    status =
                        when (e) {
                            is GarminError.Network -> GarminStatus.Offline
                            is GarminError.Local -> GarminStatus.PhoneFailing
                            else -> GarminStatus.Failing
                        },
                    failures = failures,
                    retryAtMs = wait?.let { nowMs + it },
                )
            }
        }

    /**
     * The token for one check: the cached one while valid, else a new exchange. A data call refused with 401 or 403
     * gets one new exchange and one retry, at most once per session; refused with a token Garmin has just issued, the
     * call fails as [GarminError.Server] (only the token endpoint says whether the key is good). [fit] wraps errors of
     * the download itself in [FileError], so a token error is never taken for a bad file, and only the first download
     * refused with a fresh token counts as a refused file: a second one fails the check.
     */
    private inner class TokenSession(
        private val key: GarminKey,
        private val nowMs: Long,
    ) {
        private var token: GarminToken? = null

        /** A token was exchanged in this session: a refusal now is not about an old token. */
        private var issued = false

        /** A download was refused with a fresh token already. */
        private var refusedFile = false

        /** The last call refused with a fresh token (not an error of the token endpoint). */
        private var refusal: GarminError.Server? = null

        private fun refused(status: Int): GarminError.Server = GarminError.Server(status).also { refusal = it }

        private fun current(): GarminToken {
            token?.let { return it }
            val cached = secrets.token()?.takeIf { nowMs < it.validUntilMs }
            return cached ?: exchange()
        }

        private fun exchange(): GarminToken {
            val raw = api.token(key)
            val fresh = GarminToken(raw.value, validUntil(raw.value, nowMs))
            secrets.setToken(fresh)
            token = fresh
            issued = true
            return fresh
        }

        fun <T> call(block: (GarminToken) -> T): T {
            val first = current()
            token = first
            return try {
                block(first)
            } catch (e: GarminError.Unauthorized) {
                // The token endpoint just took the key: this call is refused, not the key
                if (issued) throw refused(e.status)
                secrets.clearToken()
                token = null
                val second = exchange()
                try {
                    block(second)
                } catch (again: GarminError.Unauthorized) {
                    throw refused(again.status)
                }
            }
        }

        /** The FIT file of [id]; errors of the download itself come as [FileError], token errors as they are. */
        fun fit(id: Long): ByteArray {
            try {
                return call { t ->
                    try {
                        api.fit(t, id)
                    } catch (e: GarminError.Unauthorized) {
                        throw e
                    } catch (e: GarminError.Server) {
                        throw FileError(e)
                    } catch (e: GarminError.Malformed) {
                        throw FileError(e)
                    }
                }
            } catch (e: GarminError.Server) {
                // Refused with a fresh token: this file once, then the service, so a check cannot spend an exchange
                // and two downloads on every activity
                if (e !== refusal || refusedFile) throw e
                refusedFile = true
                throw FileError(e)
            }
        }
    }

    companion object {
        private const val TAG = "Garmin"

        /** Coming on screen checks at most this often. */
        const val FOREGROUND_EVERY_MS = 10 * 60_000L

        /** The background job does not repeat a check younger than this (the app just did one). */
        const val MIN_GAP_MS = 60_000L

        /** Activities ending this long ago are still listed ("Too old" after 24 hours). */
        const val LIST_WINDOW_MS = 48 * 60 * 60_000L

        /** The Import card shows activities that ended this recently. */
        const val ROWS_WINDOW_MS = LIST_WINDOW_MS

        /** Seen activities are remembered this long. */
        const val KEEP_MS = 7 * 24 * 60 * 60_000L

        const val PAGE = 20
        private const val MAX_PAGES = 3

        /** A 429 without Retry-After waits this long, doubling up to [MAX_WAIT_MS]. */
        const val RATE_LIMIT_WAIT_MS = 30 * 60_000L

        /** After [FAILURES_BEFORE_WAIT] failures in a row the checks wait this long, doubling up to [MAX_WAIT_MS]. */
        const val FAILURE_WAIT_MS = 60 * 60_000L
        const val FAILURES_BEFORE_WAIT = 3
        const val MAX_WAIT_MS = 6 * 60 * 60_000L

        /** A token is used until an hour before it expires; without a readable expiry, 23 hours. */
        const val TOKEN_MARGIN_MS = 60 * 60_000L
        const val TOKEN_FALLBACK_MS = 23 * 60 * 60_000L

        private const val MAX_KEY_CHARS = 4096

        /** A file Garmin fails to serve (5xx) is given up after this many checks. */
        const val FIT_TRIES = 3

        /** Garmin activity types imported: running, walking and hiking. */
        val TYPES =
            setOf(
                "running",
                "trail_running",
                "street_running",
                "track_running",
                "ultra_run",
                "walking",
                "casual_walking",
                "speed_walking",
                "hiking",
                "mountaineering",
            )

        val SKIPPED = setOf(GarminOutcome.SkippedFast, GarminOutcome.SkippedDuplicate)

        /** [base] doubled [times] times, at most [MAX_WAIT_MS]. */
        fun backoff(
            base: Long,
            times: Int,
        ): Long = if (times >= 10) MAX_WAIT_MS else (base shl times.coerceAtLeast(0)).coerceAtMost(MAX_WAIT_MS)

        /** Until when [token] (a JWT) is used, issued at [nowMs]: its `exp` less an hour, else 23 hours. */
        fun validUntil(
            token: String,
            nowMs: Long,
        ): Long {
            val exp = jwtExpiryMs(token) ?: return nowMs + TOKEN_FALLBACK_MS
            return exp - TOKEN_MARGIN_MS
        }

        /** The `exp` claim of a JWT in ms (read without checking the signature: only a hint), null when unreadable. */
        fun jwtExpiryMs(token: String): Long? =
            try {
                val payload = token.split('.').getOrNull(1) ?: return null
                val json = Base64.getUrlDecoder().decode(payload.trimEnd('=')).decodeToString()
                val exp = (GebitesJson.parseToJsonElement(json) as? JsonObject)?.get("exp")?.jsonPrimitive?.longOrNull
                exp?.takeIf { it in 1..MAX_EXP_S }?.times(1000)
            } catch (_: IllegalArgumentException) {
                // Bad base64 or JSON (SerializationException included), or exp not a primitive
                null
            }

        /** Year 9999 in seconds: a larger exp is nonsense. */
        private const val MAX_EXP_S = 253_402_300_799L

        /** The outcome remembered for a failed import, null when it should be tried again. */
        fun outcomeOf(error: ImportError): GarminOutcome? =
            when (error) {
                // Import again before the deletion synced: still deleted, Import again stays
                ImportError.Deleted, ImportError.DeletePending -> GarminOutcome.Deleted

                ImportError.Stale -> GarminOutcome.Stale

                ImportError.NotFit -> GarminOutcome.Unreadable

                ImportError.NoRoute, ImportError.TooFewPoints -> GarminOutcome.NoGps

                // Tried again later: a passing failure, or a clock that is off for now
                ImportError.SaveFailed, ImportError.GarminFailed, ImportError.ReadFailed, ImportError.FromFuture -> null

                else -> GarminOutcome.NotImportable
            }
    }
}
