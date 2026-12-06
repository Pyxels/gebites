package de.gebites.app.run

import de.gebites.core.GebitesJson
import de.gebites.core.RecordedRun
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** The saved runs, one JSON file each in `runs/` under [filesDir]. Blocking; call it off the main thread. */
class RunStore(
    filesDir: File,
) {
    private val dir = File(filesDir, "runs")
    private val lock = Any()
    private val mutableRuns = MutableStateFlow<List<RecordedRun>>(emptyList())

    /** The saved runs, oldest first; filled by [refresh] and kept up to date by [save]. */
    val runs: StateFlow<List<RecordedRun>> = mutableRuns.asStateFlow()

    /** Writes [run] atomically (a temporary file renamed into place). */
    @Throws(IOException::class)
    fun save(run: RecordedRun): Unit =
        synchronized(lock) {
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot create $dir")
            val tmp = File(dir, "${run.id}.json.tmp")
            // Synced before the rename: the caller deletes the run log next, so the file must be on disk
            FileOutputStream(tmp).use { out ->
                out.write(GebitesJson.encodeToString(RecordedRun.serializer(), run).toByteArray())
                out.fd.sync()
            }
            if (!tmp.renameTo(File(dir, "${run.id}.json"))) {
                tmp.delete()
                throw IOException("cannot rename $tmp")
            }
            mutableRuns.update { runs -> (runs.filter { it.id != run.id } + run).sortedBy { it.startedAtMs } }
        }

    /** Deletes the run file [id] (nothing when there is none); throws [IOException] when it stays. */
    @Throws(IOException::class)
    fun delete(id: String): Unit =
        synchronized(lock) {
            val file = File(dir, "$id.json")
            if (file.exists() && !file.delete()) throw IOException("cannot delete $file")
            mutableRuns.update { runs -> runs.filter { it.id != id } }
        }

    /** Whether the run [id] has been saved. */
    fun has(id: String): Boolean = File(dir, "$id.json").isFile

    /** The saved run [id], or null when it is missing or unreadable. */
    fun load(id: String): RecordedRun? = File(dir, "$id.json").takeIf { it.isFile }?.let(::read)

    /** Every readable run file, oldest first; broken files are skipped. */
    fun loadAll(): List<RecordedRun> =
        dir
            .listFiles { file -> file.isFile && file.name.endsWith(".json") }
            .orEmpty()
            .mapNotNull(::read)
            .sortedBy { it.startedAtMs }

    /** Reads all runs from disk into [runs]. */
    fun refresh(): Unit = synchronized(lock) { mutableRuns.value = loadAll() }

    private fun read(file: File): RecordedRun? =
        try {
            GebitesJson.decodeFromString(RecordedRun.serializer(), file.readText())
        } catch (_: IOException) {
            null
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
}
