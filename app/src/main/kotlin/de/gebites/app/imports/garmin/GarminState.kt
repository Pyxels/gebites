package de.gebites.app.imports.garmin

import de.gebites.core.GebitesJson
import de.gebites.core.imports.Imports
import kotlinx.serialization.Serializable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** How the last Garmin check went. */
@Serializable
enum class GarminStatus {
    /** No check yet with this key (just saved offline, say). */
    NotChecked,
    Ok,

    /** Garmin refused the key: expired, deleted or mistyped. No checks until a new key is saved. */
    KeyRejected,

    /** Too many requests: no check until [GarminStateData.retryAtMs]. */
    RateLimited,

    /** No connection to Garmin. */
    Offline,

    /** Garmin answered with an error or something unreadable. */
    Failing,

    /** The check failed on this phone (the keystore could not open the key, say). */
    PhoneFailing,
}

/** What became of an activity a check looked at. */
@Serializable
enum class GarminOutcome {
    /** Saved as a run (or found saved already). */
    Imported,

    /** Faster than running: listed with Import anyway. */
    SkippedFast,

    /** A run on this phone covers at least half of it: listed with Import anyway. */
    SkippedDuplicate,

    /** No position (treadmill, or no GPS fix): no download. */
    NoGps,

    /** Ended 24 hours ago or earlier: it may not claim. */
    Stale,

    /** The download was no readable FIT file. */
    Unreadable,

    /** Readable, but not a run the server would take (too long, too wide, too many points). */
    NotImportable,

    /** The player deleted its run: never again. */
    Deleted,
}

/** One activity looked at, with what became of it ([runId] once imported; [kmh] and [overlapStartMs] when skipped). */
@Serializable
data class GarminSeen(
    val id: Long,
    val startMs: Long,
    val endMs: Long,
    val typeKey: String,
    val outcome: GarminOutcome,
    val runId: String? = null,
    val distanceM: Double? = null,
    val kmh: Int? = null,
    val overlapStartMs: Long? = null,
    /**
     * Skipped by a check in the background, and the player not told yet: the next background check hands it out for
     * its notification, once ([GarminStateData.untoldSkips]). Never set by a check on screen.
     */
    val skipUntold: Boolean = false,
)

/** The Garmin check's memory: when it ran, how it went, the backoff, and every activity seen in the last 7 days. */
@Serializable
data class GarminStateData(
    val lastCheckedMs: Long? = null,
    val lastOkMs: Long? = null,
    val status: GarminStatus = GarminStatus.NotChecked,
    /** No check before this (rate limit, or failures in a row). */
    val retryAtMs: Long? = null,
    /** Failures in a row (network or server). */
    val failures: Int = 0,
    /** Rate limits in a row, for the doubling wait. */
    val rateLimits: Int = 0,
    /** The stored key no longer opened on this phone and was cleared: the settings ask to add it again. */
    val keyLost: Boolean = false,
    val activities: List<GarminSeen> = emptyList(),
    /** Activities whose download Garmin failed to serve (server errors), by id, until given up as unreadable. */
    val fitFailures: Map<Long, GarminFitFailure> = emptyMap(),
) {
    fun seen(id: Long): GarminSeen? = activities.firstOrNull { it.id == id }

    /** [seen] added, or put in place of the entry with its id. */
    fun with(seen: GarminSeen): GarminStateData =
        copy(activities = activities.filter { it.id != seen.id } + seen, fitFailures = fitFailures - seen.id)

    /**
     * The skips the player has still to be told about at [nowMs]: made by a background check, not handed out yet, and
     * less than 24 hours old, so Import anyway still works (rule 8).
     */
    fun untoldSkips(nowMs: Long): List<GarminSeen> =
        activities.filter { it.skipUntold && it.outcome in GarminSync.SKIPPED && Imports.isFresh(it.endMs, nowMs) }

    /** Every skip marked as told (those too old to tell as well: nothing is left to say about them). */
    fun withSkipsTold(): GarminStateData =
        if (activities.none { it.skipUntold }) {
            this
        } else {
            copy(activities = activities.map { it.copy(skipUntold = false) })
        }

    /** Without activities (and failed downloads) that ended before [beforeMs]. */
    fun pruned(beforeMs: Long): GarminStateData =
        copy(
            activities = activities.filter { it.endMs >= beforeMs },
            fitFailures = fitFailures.filterValues { it.endMs >= beforeMs },
        )
}

/** Failed downloads of one activity so far, and when it ended (for pruning). */
@Serializable
data class GarminFitFailure(
    val tries: Int,
    val endMs: Long,
)

/**
 * [GarminStateData] in `garmin-state.json` under [filesDir], written atomically (`.tmp`, fsync, rename) like the
 * tombstones. An unreadable file starts over (the next check lists the activities again; their runs are found by id).
 * Blocking; call it off the main thread.
 */
class GarminStateStore(
    filesDir: File,
) {
    private val file = File(filesDir, FILE_NAME)
    private var cached: GarminStateData? = null

    @Synchronized
    fun load(): GarminStateData {
        cached?.let { return it }
        val value =
            try {
                if (file.isFile) {
                    GebitesJson.decodeFromString(GarminStateData.serializer(), file.readText())
                } else {
                    GarminStateData()
                }
            } catch (_: IOException) {
                GarminStateData()
            } catch (_: IllegalArgumentException) {
                // SerializationException included
                GarminStateData()
            }
        cached = value
        return value
    }

    /** Writes [value]; on failure it stays in memory for this process. */
    @Synchronized
    fun save(value: GarminStateData) {
        cached = value
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "$FILE_NAME.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(GebitesJson.encodeToString(GarminStateData.serializer(), value).toByteArray())
                out.fd.sync()
            }
            if (!tmp.renameTo(file)) tmp.delete()
        } catch (_: IOException) {
            // Kept in memory; the next save tries again
        }
    }

    /** Forgets everything (the key was removed). */
    @Synchronized
    fun clear() {
        cached = GarminStateData()
        file.delete()
    }

    private companion object {
        const val FILE_NAME = "garmin-state.json"
    }
}
