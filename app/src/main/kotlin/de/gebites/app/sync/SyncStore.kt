package de.gebites.app.sync

import de.gebites.core.GebitesJson
import de.gebites.core.RecordedRun
import de.gebites.core.api.CloseRunResult
import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.UploadResult
import de.gebites.core.api.VersionDto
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
     * The server's answers to closing runs by hand (rule 21), by run id, so a closed run's numbers show at once; the
     * claim log is the truth once it holds the closing claim.
     */
    val closes: Map<String, CloseRunResult> = emptyMap(),
)

/** The runs not yet uploaded: neither a result nor rejected. */
fun SyncData.pending(runs: List<RecordedRun>): List<RecordedRun> =
    runs.filter { it.id !in results && it.id !in rejected }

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

    /** Forgets everything: every saved run is pending again. */
    @Synchronized
    @Throws(IOException::class)
    fun reset() {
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
