package de.gebites.app.imports.garmin

import de.gebites.app.logWarn
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.core.api.GarminErrors
import de.gebites.core.api.GarminPlace
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/** What telling the server about this phone's Garmin key came to. */
enum class PhoneReport {
    /** The server knows, or has no Garmin on the server at all (nothing to tell). */
    Reported,

    /** The server holds my key: this phone may not hold one too (rule 27). */
    OnServer,

    /** No answer, an error, or my Garmin stayed busy on the server: told at a later sync. */
    Failed,
}

/**
 * Where my Garmin key is (rule 27): a player keeps it in one place only, on a phone or on the server. The app tells the
 * server whether this phone holds one (`POST /me/garmin/phone`) when a key is saved or removed, and at a sync while
 * the server's view is not known (after an update, or when telling it failed). [onServer] is true while the server
 * holds my key: the settings then offer no key of the phone's own, and a phone that holds one too (both were added
 * apart, say offline) checks Garmin no more until one of them is removed.
 *
 * What the server last said is kept in [store] for the [account] it was said to (server, player and token: another
 * account starts over). A server without Garmin on the server answers 404: then it is asked again a day later at the
 * soonest. A save ([whileSaving]) holds the syncs off, so they never report what the save is about to change.
 */
class GarminKeyPlace(
    private val store: StringStore,
    /** The API with my account, null without one. */
    private val server: () -> GebitesApi?,
    /** Whether this phone holds a key now. */
    private val hasKey: () -> Boolean,
    /** Who I am where (server, player, token), null without an account. */
    private val account: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Waits between tries while the server says my Garmin is busy. */
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    private val mutex = Mutex()
    private val saving = AtomicInteger()
    private val mutableOnServer = MutableStateFlow(false)

    /** The server holds my key (as it last said, to this account). */
    val onServer: StateFlow<Boolean> = mutableOnServer.asStateFlow()

    init {
        mutableOnServer.value = stored()[ON_SERVER] == TRUE
    }

    /** Runs [block] (a key being saved) with the syncs held off. */
    suspend fun <T> whileSaving(block: suspend () -> T): T {
        saving.incrementAndGet()
        try {
            return block()
        } finally {
            saving.decrementAndGet()
        }
    }

    /** Tells the server whether this phone [holds] a key, trying again while it is busy. */
    suspend fun report(holds: Boolean): PhoneReport = withContext(io) { mutex.withLock { reportLocked(holds) } }

    /** [sync] for the sync's own thread (blocking). */
    fun syncBlocking() {
        runBlocking { sync() }
    }

    /**
     * After a sync that got through: tells the server what this phone holds when it does not know yet. A report that
     * failed is tried at the next sync again. While both hold a key, it only asks whether the server still does.
     */
    suspend fun sync() {
        if (saving.get() > 0) return
        withContext(io) {
            mutex.withLock {
                if (saving.get() > 0) return@withLock
                val values = stored()
                val holds = hasKey()
                if (holds && values[ON_SERVER] == TRUE) {
                    askLocked()
                    return@withLock
                }
                if (values[REPORTED]?.toBooleanStrictOrNull() == holds) return@withLock
                val noGarminAt = values[NO_GARMIN_AT]?.toLongOrNull()
                if (noGarminAt != null && clock() - noGarminAt in 0 until NO_GARMIN_AGAIN_MS) return@withLock
                reportLocked(holds)
            }
        }
    }

    /**
     * Asks the server where my key is (the settings or the Import screen opened): the key may have gone from the
     * server, or come to it, meanwhile. A phone with a key of its own asks only while the server holds one too.
     * Without an answer [onServer] stays as it was.
     */
    suspend fun refresh() {
        withContext(io) {
            mutex.withLock {
                if (hasKey() && stored()[ON_SERVER] != TRUE) return@withLock
                askLocked()
            }
        }
    }

    /** `GET /me/garmin`; a phone with a key tells the server once its key is gone from there. */
    private suspend fun askLocked() {
        val api = server() ?: return
        val onServer =
            try {
                api.garminState().place == GarminPlace.SERVER
            } catch (e: ApiError) {
                if (e is ApiError.Http && e.status == NOT_FOUND) false else return
            }
        keep(onServer = onServer)
        if (!onServer && hasKey()) reportLocked(true)
    }

    private suspend fun reportLocked(holds: Boolean): PhoneReport {
        // Not known until the server answers: a sync tells it again
        put(REPORTED to null)
        val api = server() ?: return PhoneReport.Failed
        for (attempt in 1..BUSY_TRIES) {
            try {
                val state = api.garminPhone(holds)
                keep(onServer = state.place == GarminPlace.SERVER, reported = holds)
                return PhoneReport.Reported
            } catch (e: ApiError.Http) {
                when {
                    e.status == NOT_FOUND -> {
                        // No Garmin on this server: asked again a day later, in case the host switches it on
                        keep(onServer = false)
                        put(NO_GARMIN_AT to clock().toString())
                        return PhoneReport.Reported
                    }

                    e.code == GarminErrors.ON_SERVER -> {
                        // As far as the server goes, this phone holds none: it still has to hear once one goes
                        keep(onServer = true, reported = false)
                        return PhoneReport.OnServer
                    }

                    e.code == GarminErrors.BUSY && attempt < BUSY_TRIES -> {
                        wait(BUSY_WAIT_MS)
                    }

                    else -> {
                        logWarn(TAG, "Garmin phone report: ${e.message}")
                        return PhoneReport.Failed
                    }
                }
            } catch (e: ApiError.Network) {
                logWarn(TAG, "Garmin phone report: ${e.message}")
                return PhoneReport.Failed
            }
        }
        return PhoneReport.Failed
    }

    /** The stored values of this account; those of another account (or none) are dropped first. */
    private fun stored(): Map<String, String?> {
        val me = account()
        if (store.get(ACCOUNT) != me) {
            store.put(mapOf(ACCOUNT to me, ON_SERVER to null, REPORTED to null, NO_GARMIN_AT to null))
            mutableOnServer.value = false
        }
        return listOf(ON_SERVER, REPORTED, NO_GARMIN_AT).associateWith(store::get)
    }

    private fun put(value: Pair<String, String?>) {
        stored()
        store.put(mapOf(value))
    }

    private fun keep(
        onServer: Boolean,
        reported: Boolean? = stored()[REPORTED]?.toBooleanStrictOrNull(),
    ) {
        stored()
        store.put(
            mapOf(
                ON_SERVER to if (onServer) TRUE else null,
                REPORTED to reported?.toString(),
                NO_GARMIN_AT to null,
            ),
        )
        mutableOnServer.value = onServer
    }

    companion object {
        /** The SharedPreferences of what the server last said. */
        const val PREFS = "garmin-place"

        /** Tries while the server says my Garmin is busy, [BUSY_WAIT_MS] apart. */
        const val BUSY_TRIES = 3
        const val BUSY_WAIT_MS = 2_000L

        /** A server without Garmin is asked again after this long at the soonest. */
        const val NO_GARMIN_AGAIN_MS = 24 * 60 * 60_000L

        private const val TAG = "Garmin"
        private const val NOT_FOUND = 404
        private const val TRUE = "true"
        private const val ACCOUNT = "account"
        private const val ON_SERVER = "on_server"
        private const val REPORTED = "reported"
        private const val NO_GARMIN_AT = "no_garmin_at"
    }
}
