package de.gebites.app.run

import de.gebites.core.GebitesJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * A run the player deleted: its [runId] and, for an import, its [sourceKey] (see `RecordedRun.sourceKey`).
 * [serverConfirmed] is false while the server may still hold the run (deleted offline before its upload was
 * confirmed): the next sync deletes it there too.
 */
@Serializable
data class Tombstone(
    val runId: String,
    val sourceKey: String? = null,
    val atMs: Long,
    val serverConfirmed: Boolean = true,
)

private const val FILE_NAME = "deleted-runs.json"

/**
 * The runs this player deleted, in `deleted-runs.json` under [filesDir], so neither a GPX file nor a Health Connect
 * session is ever imported again (deleting is final). Written atomically (`.tmp`, fsync, rename). It outlives
 * registering anew: the files it guards stay on the phone too. An unreadable file is renamed aside. Blocking; call it
 * off the main thread.
 */
class Tombstones(
    filesDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val file = File(filesDir, FILE_NAME)
    private val serializer = ListSerializer(Tombstone.serializer())
    private var loaded = false
    private var entries: List<Tombstone> = emptyList()

    /** Whether the run [runId], or an import of [sourceKey], was deleted. */
    @Synchronized
    fun isDeleted(
        runId: String?,
        sourceKey: String? = null,
    ): Boolean {
        load()
        return entries.any { (runId != null && it.runId == runId) || (sourceKey != null && it.sourceKey == sourceKey) }
    }

    /**
     * Remembers the deleted run [runId] (and its [sourceKey]), [serverConfirmed] or not; written before it returns. A
     * run remembered already keeps its entry.
     */
    @Synchronized
    @Throws(IOException::class)
    fun add(
        runId: String,
        sourceKey: String?,
        serverConfirmed: Boolean = true,
    ) {
        load()
        if (entries.any { it.runId == runId }) return
        update(entries + Tombstone(runId, sourceKey, clock(), serverConfirmed))
    }

    /** The deleted runs the server may still hold. */
    @Synchronized
    fun unconfirmed(): List<String> {
        load()
        return entries.filter { !it.serverConfirmed }.map { it.runId }
    }

    /** The server no longer holds the run [runId] (or never did). */
    @Synchronized
    @Throws(IOException::class)
    fun confirm(runId: String) {
        load()
        if (entries.none { it.runId == runId && !it.serverConfirmed }) return
        update(entries.map { if (it.runId == runId) it.copy(serverConfirmed = true) else it })
    }

    private fun update(next: List<Tombstone>) {
        write(next)
        entries = next
    }

    private fun load() {
        if (loaded) return
        loaded = true
        if (!file.isFile) return
        try {
            entries = GebitesJson.decodeFromString(serializer, file.readText())
        } catch (_: IOException) {
            file.renameTo(File(file.parentFile, "$FILE_NAME.corrupt-${clock()}"))
        } catch (_: IllegalArgumentException) {
            // SerializationException included
            file.renameTo(File(file.parentFile, "$FILE_NAME.corrupt-${clock()}"))
        }
    }

    private fun write(value: List<Tombstone>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "$FILE_NAME.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(GebitesJson.encodeToString(serializer, value).toByteArray())
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException("cannot rename $tmp")
        }
    }
}
