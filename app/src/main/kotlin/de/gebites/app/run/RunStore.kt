package de.gebites.app.run

import de.gebites.app.logWarn
import de.gebites.core.GebitesJson
import de.gebites.core.RecordedRun
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** The saved runs, one JSON file each in `runs/` under [filesDir]. Blocking; call it off the main thread. */
class RunStore(
    filesDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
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

    /** Every readable run file, oldest first; broken files are set aside or skipped (see [read]). */
    fun loadAll(): List<RecordedRun> =
        dir
            .listFiles { file -> file.isFile && file.name.endsWith(".json") }
            .orEmpty()
            .mapNotNull(::read)
            .sortedBy { it.startedAtMs }

    /** Reads all runs from disk into [runs]. */
    fun refresh(): Unit = synchronized(lock) { mutableRuns.value = loadAll() }

    /**
     * The run in [file], or null when it cannot be read. A file that does not parse is renamed aside
     * (`<id>.json.corrupt-<time>`, kept for a look) with a log line, so it is not tried at every start; one that cannot
     * be read at all (a disk error) stays for the next try. An import saved without its paused time is read with it
     * (see [RecordedRun.withImportPauses]); its file stays as it is.
     */
    private fun read(file: File): RecordedRun? =
        try {
            GebitesJson.decodeFromString(RecordedRun.serializer(), file.readText()).withImportPauses()
        } catch (e: IOException) {
            logWarn(TAG, "Run file unreadable: ${file.name}", e)
            null
        } catch (e: IllegalArgumentException) {
            // SerializationException included
            setAside(file, e)
            null
        }

    private fun setAside(
        file: File,
        e: Exception,
    ) {
        // Never deleted: when the rename fails it is only skipped, and tried again next time
        if (file.renameTo(File(file.parentFile, "${file.name}.corrupt-${clock()}"))) {
            logWarn(TAG, "Run file broken, set aside: ${file.name}", e)
        } else {
            logWarn(TAG, "Run file broken, skipped (could not be set aside): ${file.name}", e)
        }
    }

    private companion object {
        const val TAG = "RunStore"
    }
}
