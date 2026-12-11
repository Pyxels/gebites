package de.gebites.app.run

import de.gebites.app.logWarn
import de.gebites.core.GebitesJson
import de.gebites.core.RecordedRun
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * The saved runs, one JSON file each in `runs/` under [filesDir]. Blocking; call it off the main thread.
 *
 * Of every run only its [RunMeta] is kept in memory ([runs]): a run has thousands of points, and the player's runs
 * only ever get more. The points are read from the run's file when something needs them ([load]) and are the
 * caller's to let go of again. The metas come from the index ([RunIndex]), so a start reads one small file; a run
 * file is read at a start only when it is new or changed since its entry was made ([refresh]). The run files stay the
 * only truth and keep their format; the index follows them.
 */
class RunStore(
    filesDir: File,
    /** Reads a run file's text (the tests count the reads through it). */
    private val readText: (File) -> String = { it.readText() },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dir = File(filesDir, "runs")
    private val index = RunIndex(filesDir)
    private val lock = Any()

    /** What is known of each run file, by file name; under [lock]. */
    private var entries: Map<String, IndexEntry> = emptyMap()

    /** The entries the index on disk holds, as far as this store knows (null: none it could go by); under [lock]. */
    private var written: Map<String, IndexEntry>? = null

    /**
     * [refresh] went through every run file, so [entries] are complete and the index on disk follows each change. A
     * save before that leaves the index alone: written from one run, it would cost the next start every other entry.
     * Under [lock].
     */
    private var refreshed = false
    private val mutableRuns = MutableStateFlow<List<RunMeta>>(emptyList())

    /** The saved runs without their points, oldest first; filled by [refresh] and kept in step by [save] and [delete]. */
    val runs: StateFlow<List<RunMeta>> = mutableRuns.asStateFlow()

    /** The meta of the saved run [id], or null when [runs] has none. */
    fun meta(id: String): RunMeta? = mutableRuns.value.firstOrNull { it.id == id }

    /** Writes [run] atomically (a temporary file renamed into place); a run saved under the same id is replaced. */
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
            val file = fileOf(run.id)
            if (!tmp.renameTo(file)) {
                tmp.delete()
                throw IOException("cannot rename $tmp")
            }
            // As a read of the file gives it (see [read]), so the meta never differs from the run it stands for
            changed(entries + (file.name to IndexEntry.of(file, RunMeta.of(run.withImportPauses()))))
        }

    /** Deletes the run file [id] (nothing when there is none); throws [IOException] when it stays. */
    @Throws(IOException::class)
    fun delete(id: String): Unit =
        synchronized(lock) {
            val file = fileOf(id)
            if (file.exists() && !file.delete()) throw IOException("cannot delete $file")
            if (file.name in entries) changed(entries - file.name)
        }

    /** Whether the run [id] has been saved. */
    fun has(id: String): Boolean = fileOf(id).isFile

    /**
     * The saved run [id] with all its points, read from its file now; null when it is missing or cannot be read. Never
     * an empty or partial run in place of one that cannot be read: a caller that sends or draws the points must be
     * able to tell. A run whose file turns out to be gone (deleted behind the store's back, or broken and set aside
     * just now) leaves [runs] too; one that is there but cannot be read (a disk error) stays for the next try.
     */
    fun load(id: String): RecordedRun? {
        val file = fileOf(id)
        val run = file.takeIf { it.isFile }?.let(::read)
        if (run == null) forgetGone(file)
        return run
    }

    /**
     * Every readable run file with all its points, oldest first; broken files are set aside or skipped (see [read]).
     * Reads everything, however many runs there are: for the tests and for looking at a phone's files, never for a
     * screen. The app goes by [runs] and [load].
     */
    fun loadAll(): List<RecordedRun> =
        runFiles()
            .orEmpty()
            .mapNotNull(::read)
            .sortedBy { it.startedAtMs }

    /**
     * Brings [runs] in step with the run files: a file whose entry still holds (the same length and time as when the
     * entry was made, see [IndexEntry.holdsFor]) is not read at all, a new or changed one is read and gets a new
     * entry, and the entry of a file that is gone goes. The first call takes the entries from the index on disk; with
     * none it can go by (the first start with an index, one deleted, broken or of another version) every file is read
     * once. The index is written when it differs from what is on disk.
     */
    fun refresh(): Unit =
        synchronized(lock) {
            if (!refreshed) written = index.read()
            // What a save before this call made is newer than the index on disk
            val known = written.orEmpty() + entries
            val files = runFiles()
            if (files == null && dir.exists()) {
                // A disk error: no runs to show now, and nothing learned that the index should follow
                logWarn(TAG, "Run files cannot be listed")
                publish(emptyMap())
                return
            }
            val next = HashMap<String, IndexEntry>()
            for (file in files.orEmpty()) {
                // The file's length and time from before it is read: one that changes meanwhile is read again next time
                val bytes = file.length()
                val modifiedMs = file.lastModified()
                val entry =
                    known[file.name]?.takeIf { it.holdsFor(bytes, modifiedMs) }
                        ?: read(file)?.let { IndexEntry(bytes, modifiedMs, RunMeta.of(it)) }
                        ?: continue
                next[file.name] = entry
            }
            refreshed = true
            changed(next)
        }

    /** [next] are the entries now: published, and written when the index on disk follows and differs. */
    private fun changed(next: Map<String, IndexEntry>) {
        publish(next)
        if (!refreshed || (next == written && index.exists())) return
        written = if (index.write(next)) next else null
    }

    private fun publish(next: Map<String, IndexEntry>) {
        entries = next
        mutableRuns.value = next.values.map { it.meta }.sortedWith(compareBy({ it.startedAtMs }, { it.id }))
    }

    /** The run of [file] did not load: when the file is gone, its entry goes too. */
    private fun forgetGone(file: File) {
        synchronized(lock) {
            // Looked at again under the lock: a save may have put the file there meanwhile
            if (file.name in entries && !file.exists()) changed(entries - file.name)
        }
    }

    private fun fileOf(id: String) = File(dir, "$id.json")

    /** The run files; null when the directory is not there or cannot be listed. */
    private fun runFiles(): Array<File>? = dir.listFiles { file -> file.isFile && file.name.endsWith(".json") }

    /**
     * The run in [file], or null when it cannot be read. A file that does not parse is renamed aside
     * (`<id>.json.corrupt-<time>`, kept for a look) with a log line, so it is not tried at every start; one that cannot
     * be read at all (a disk error) stays for the next try. An import saved without its paused time is read with it
     * (see [RecordedRun.withImportPauses]); its file stays as it is.
     */
    private fun read(file: File): RecordedRun? =
        try {
            GebitesJson.decodeFromString(RecordedRun.serializer(), readText(file)).withImportPauses()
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
