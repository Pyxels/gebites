package de.gebites.app.sync

import de.gebites.core.GebitesJson
import de.gebites.core.RunInfo
import de.gebites.core.api.CloseRunResult
import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.MyRunDto
import de.gebites.core.api.MyUnclaimedRunDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.UploadResult
import de.gebites.core.api.VersionDto
import de.gebites.core.story.ClaimFacts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * What the phone knows from the server besides the claims: the [players], the server's [results] per uploaded run
 * id, and the runs it [rejected] (run id to error code). Run files stay as saved; this is their upload status.
 *
 * Notifications: claims up to [lastNotifiedSeq] were looked at for land taken from this player (null: no baseline
 * yet, the next sync sets one without notifying), and [unseenTaken] is the land taken per taker id (m²) since the
 * app was last open. Both live here so registering and rejoining reset them with the rest.
 */
@Serializable
data class SyncData(
    val players: List<PlayerDto> = emptyList(),
    val results: Map<String, UploadResult> = emptyMap(),
    val rejected: Map<String, String> = emptyMap(),
    val lastNotifiedSeq: Long? = null,
    val unseenTaken: Map<String, Double> = emptyMap(),
    /** This player's join requests as of the last sync, incoming and outgoing. */
    val joinRequests: List<JoinRequestDto> = emptyList(),
    /** Incoming requests notified already (each at most once). */
    val notifiedRequestIds: Set<String> = emptySet(),
    /** Link events up to this seq were looked at for "accepted" news (null: no baseline yet). */
    val lastNotifiedLinkSeq: Long? = null,
    /**
     * The server's last answer to the version check (null: none yet, or an older server without it). Kept so an app
     * the server no longer serves stays blocked offline too.
     */
    val serverVersion: VersionDto? = null,
    /** The approved landmarks and pending proposals as of the last sync; the approved ones count in the scores. */
    val landmarks: List<LandmarkDto> = emptyList(),
    /**
     * Proposals of others told about already (each at most once), as long as they are pending; null: no baseline yet,
     * the next sync takes the pending ones as told without notifying.
     */
    val notifiedLandmarkIds: Set<String>? = null,
    /**
     * My own proposals told about as rejected (each at most once), as long as the server lists them; null: no baseline
     * yet, the next sync takes the rejected ones as told without notifying.
     */
    val notifiedRejectedIds: Set<String>? = null,
    /**
     * The server's answers to closing runs by hand (rule 21), by run id, so a closed run's numbers show at once; the
     * world is the truth once it holds the closing claim.
     */
    val closes: Map<String, CloseRunResult> = emptyMap(),
    /**
     * Pending runs whose upload the server answered with an error that is not final while the rest of the sync got
     * through, by run id: each waits before it is uploaded again (see [UploadFailure]). Kept here so a background job
     * in a new process waits too. A run leaves once it uploads, is refused for good or is deleted.
     */
    val uploadFailures: Map<String, UploadFailure> = emptyMap(),
    /**
     * My runs as the server last listed them (`GET /view/me`), for "My runs" to show those this phone does not have
     * (from another device, or fetched by the server); null while there is nothing to ask for (see [ServerRuns]).
     */
    val serverRuns: ServerRuns? = null,
    /** Whether the server last said this player is a feedback admin (the host sets it); asked more often then. */
    val feedbackAdmin: Boolean = false,
    /**
     * For a feedback admin, the reports of others told about already (each at most once), as long as the server lists
     * them; null: none yet (or no admin), the next look takes those from before [feedbackAskedAtMs] as told.
     */
    val notifiedFeedbackIds: Set<String>? = null,
    /**
     * The server's time of its last answer while this player was no feedback admin, kept as it is while one (null: none
     * yet, or an older server).
     */
    val feedbackAskedAtMs: Long? = null,
    /**
     * The newest claim with land the map showed (Look > Motion): the land of claims after it stamps in. Null: none
     * yet, the map's first land only sets it.
     */
    val stampSeen: Long? = null,
    /**
     * When the map last showed the aging steps of its land (Look > Motion, ms): land that reached another step since
     * fades to its lighter fill. Null: never yet, the map's first land only sets it.
     */
    val agingSeen: Long? = null,
    /**
     * The news cards on the map (land taken, land shared, a join accepted) tell of what came after these marks: claims
     * for the first two, link events for the last. Putting a card away moves its mark. Null: no baseline yet, no card.
     */
    val newsTakenSeq: Long? = null,
    val newsSharedSeq: Long? = null,
    val newsLinkSeq: Long? = null,
    /** What the map's card of what changed looks back to; null: none yet, no card. */
    val visit: VisitMark? = null,
    /**
     * The players this player follows (rule 45) and since when (server time), as the server last said; null: not known,
     * or an older server.
     */
    val follows: Map<String, Long>? = null,
    /** Whether this player follows whoever joins (rule 45); null: not known, or an older server. */
    val followsNew: Boolean? = null,
    /**
     * Claims up to this one were looked at for runs of followed players; apart from [lastNotifiedSeq] (which it starts
     * from), as it waits while [follows] cannot be asked for.
     */
    val followNotifiedSeq: Long? = null,
    /**
     * The reactions to my landmark photos (rule 47) this player was told about, by id, as long as the server lists
     * them; null: no baseline yet (or an older server), the first look takes those there are as told.
     */
    val notifiedReactionIds: Set<Long>? = null,
    /**
     * Polar exercises the server imported or skipped that this player was told about or saw on screen (the newest
     * of them, also once the server lists them no more); null: no baseline yet, the next look takes those listed as told.
     */
    val notifiedPolarIds: Set<String>? = null,
    /** The same for the Garmin activities the server fetched with my key there. */
    val notifiedGarminIds: Set<String>? = null,
)

/**
 * The map as last looked at: when ([atMs]), the newest claim the phone had then ([claimSeq]), and my [standing] of the
 * season then as the server had told it (null: not known).
 */
@Serializable
data class VisitMark(
    val atMs: Long,
    val claimSeq: Long,
    val standing: MyStanding? = null,
)

/** My row of [season]'s standings (its key): the [rank] (null without points), and the points in tenths as shown. */
@Serializable
data class MyStanding(
    val season: String,
    val rank: Int?,
    val tenths: Long,
)

/**
 * The server's last answer to `GET /view/me`, without the runs on this phone: its [runs] (those that claimed land,
 * deleted ones left out) and those without land ([unclaimed]), with the [etag] it came with, asked for again with it.
 * [logSeqs] is where the claims stood when it was last asked (its last claim and link event, "seq:linkSeq") and
 * [askedAtMs] when that was (0 from an app that did not keep [unclaimed]).
 */
@Serializable
data class ServerRuns(
    val etag: String? = null,
    val logSeqs: String = "",
    val runs: List<MyRunDto> = emptyList(),
    val unclaimed: List<MyUnclaimedRunDto> = emptyList(),
    val askedAtMs: Long = 0,
)

/** The runs not yet uploaded: neither a result nor rejected. */
fun <T : RunInfo> SyncData.pending(runs: List<T>): List<T> = runs.filter { it.id !in results && it.id !in rejected }

/**
 * The server's last answer to a run's upload when it was an error that is not final (a 5xx, a proxy's page such as a
 * 413 without a gebites code): its HTTP [status], when it came ([lastAtMs]) and how many count in a row ([failures];
 * a try by hand before the wait was over does not count). The run stays pending, but its whole track is not sent
 * again before [retryAtMs]; only a sync the player asks for by hand does not wait.
 */
@Serializable
data class UploadFailure(
    val failures: Int,
    val lastAtMs: Long,
    val status: Int,
) {
    /** When the run is uploaded again: [delayMs] after the last failure. */
    val retryAtMs: Long get() = lastAtMs + delayMs(failures)

    /** Whether the wait is over at [nowMs]; also when the clock was set back to before the failure. */
    fun isDue(nowMs: Long): Boolean = nowMs >= retryAtMs || nowMs < lastAtMs

    companion object {
        const val FIRST_DELAY_MS = 60_000L
        const val MAX_DELAY_MS = 60 * 60_000L

        /** The wait after [failures] failures in a row: a minute after the first, twice as long after each more. */
        fun delayMs(failures: Int): Long {
            // 1, 2, 4 ... 32 minutes, then the cap; the shift is bounded so it cannot overflow
            val factor = 1L shl (failures - 1).coerceIn(0, MAX_SHIFT)
            return (FIRST_DELAY_MS * factor).coerceAtMost(MAX_DELAY_MS)
        }

        private const val MAX_SHIFT = 6
    }
}

/** Whether the detail of my run [id] on the server can open: a claim of it counts, or it is listed without land. */
fun knownOnServer(
    id: String,
    claims: ClaimFacts,
    data: SyncData,
): Boolean =
    claims.claims.any { it.runId == id && claims.counts(it) } ||
        data.serverRuns?.unclaimed?.any { it.runId == id } == true

/** When my run [id] started: on this phone in [runs], or as the server lists it; null when neither knows it. */
fun myRunStart(
    id: String,
    runs: List<RunInfo>,
    data: SyncData,
): Long? =
    runs.firstOrNull { it.id == id }?.startedAtMs
        ?: data.serverRuns
            ?.runs
            ?.firstOrNull { it.runId == id }
            ?.startedAtMs
        ?: data.serverRuns
            ?.unclaimed
            ?.firstOrNull { it.runId == id }
            ?.startedAtMs

private const val FILE_NAME = "sync.json"

/**
 * [SyncData] in `sync.json` under [filesDir], written atomically (`.tmp`, fsync, rename). Blocking; call it off the
 * main thread. An unreadable file is renamed aside: the runs then count as pending again and re-upload, which the
 * server answers with its stored results.
 */
class SyncStore(
    filesDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val file = File(filesDir, FILE_NAME)
    private var loaded = false
    private val mutable = MutableStateFlow(SyncData())
    val state: StateFlow<SyncData> = mutable.asStateFlow()

    @Synchronized
    fun load() {
        if (loaded) return
        loaded = true
        if (!file.isFile) return
        try {
            mutable.value = GebitesJson.decodeFromString(SyncData.serializer(), file.readText())
        } catch (_: IOException) {
            file.renameTo(File(file.parentFile, "$FILE_NAME.corrupt-${clock()}"))
        } catch (_: IllegalArgumentException) {
            // SerializationException included
            file.renameTo(File(file.parentFile, "$FILE_NAME.corrupt-${clock()}"))
        }
    }

    /** Changes the data and writes it before publishing; throws [IOException] when it cannot be written. */
    @Synchronized
    @Throws(IOException::class)
    fun update(change: (SyncData) -> SyncData) {
        load()
        val next = change(mutable.value)
        if (next == mutable.value) return
        write(next)
        mutable.value = next
    }

    /**
     * How often [reset] ran (in this process): a change asked for before a reset ([updateSince]) belongs to the data
     * that was forgotten.
     */
    @Volatile
    var resets: Long = 0
        private set

    /**
     * [update], unless [reset] ran since [resets] was read (a join or rejoin meanwhile): then it is dropped, so a write
     * asked for by the old account never lands in the new one. Checked under the lock [reset] takes.
     */
    @Synchronized
    @Throws(IOException::class)
    fun updateSince(
        resets: Long,
        change: (SyncData) -> SyncData,
    ) {
        if (resets == this.resets) update(change)
    }

    /** Forgets everything: every saved run is pending again. */
    @Synchronized
    @Throws(IOException::class)
    fun reset() {
        resets++
        loaded = true
        if (file.exists() && !file.delete()) throw IOException("cannot delete $file")
        mutable.value = SyncData()
    }

    private fun write(data: SyncData) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "$FILE_NAME.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(GebitesJson.encodeToString(SyncData.serializer(), data).toByteArray())
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException("cannot rename $tmp")
        }
    }
}
