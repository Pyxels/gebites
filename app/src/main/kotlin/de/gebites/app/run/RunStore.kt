package de.gebites.app.run

import de.gebites.app.logWarn
import de.gebites.core.GebitesJson
import de.gebites.core.RecordedRun
import de.gebites.core.RunInfo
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
 *
 * An old run the server has shown to hold can give up its points ([dropPoints]): its file `<id>.json` is then replaced
 * by `<id>.meta`, which holds only its [RunMeta]. Such a run stays in [runs] with its facts and its line, also when the
 * index is made anew, but [load] has no points for it, so nothing sends or draws it from this phone again; its route
 * comes from the server. A `.meta` file is never read as a run, and older apps do not look at it at all.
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

    /**
     * Writes [run] atomically (a temporary file renamed into place); a run saved under the same id is replaced, one
     * without its points too (its `.meta` file goes: the points are back).
     */
    @Throws(IOException::class)
    fun save(run: RecordedRun): Unit =
        synchronized(lock) {
            val file = fileOf(run.id)
            // Synced before the rename: the caller deletes the run log next, so the file must be on disk
            writeAtomically(file, GebitesJson.encodeToString(RecordedRun.serializer(), run))
            val meta = metaFileOf(run.id)
            // Left behind it is only skipped (the run file wins, see [refresh])
            if (meta.exists() && !meta.delete()) logWarn(TAG, "Meta file of a run saved again stays: ${meta.name}")
            // As a read of the file gives it (see [read]), so the meta never differs from the run it stands for
            val entry = IndexEntry.of(file, RunMeta.of(run.withImportPauses()))
            changed(entries - meta.name + (file.name to entry))
        }

    /**
     * Deletes the run [id], its file with points or the one without (nothing when there is none); throws
     * [IOException] when one stays.
     */
    @Throws(IOException::class)
    fun delete(id: String): Unit =
        synchronized(lock) {
            val files = listOf(fileOf(id), metaFileOf(id))
            try {
                for (file in files) {
                    if (file.exists() && !file.delete()) throw IOException("cannot delete $file")
                }
            } finally {
                val gone = files.filter { it.name in entries && !it.exists() }.map { it.name }
                if (gone.isNotEmpty()) changed(entries - gone.toSet())
            }
        }

    /** Whether the run [id] has been saved, with its points or without. */
    fun has(id: String): Boolean = fileOf(id).isFile || metaFileOf(id).isFile

    /** Whether the points of the saved run [id] are on this phone (its run file is there; it may not be readable). */
    fun hasPoints(id: String): Boolean = fileOf(id).isFile

    /** Whether the saved run [id] gave up its points ([dropPoints]): only its meta is on this phone. */
    fun pointsDropped(id: String): Boolean = !fileOf(id).isFile && metaFileOf(id).isFile

    /**
     * Replaces the run file of [run] by a file with only its meta (`<id>.meta`), so the phone no longer keeps its
     * points: for a run the server has shown to hold, see `OldRunPoints`. [run] is the run as [load] gave it; when the
     * file no longer holds exactly that (saved anew meanwhile, deleted, unreadable) nothing changes and
     * [IOException] is thrown. The meta file is written and synced before the run file goes, so a stop half way
     * leaves both, and then the run file counts. Never a run with an empty point list in place of the run: a run
     * without points must never be taken for one with them.
     */
    @Throws(IOException::class)
    fun dropPoints(run: RecordedRun): Unit =
        synchronized(lock) {
            val file = fileOf(run.id)
            if (!file.isFile || readOrNull(file) != run) throw IOException("run ${run.id} changed, points kept")
            val meta = RunMeta.of(run)
            val metaFile = metaFileOf(run.id)
            writeAtomically(metaFile, GebitesJson.encodeToString(RunMeta.serializer(), meta))
            if (!file.delete()) {
                // Both stay as they were: the run file counts, the meta file is only a leftover
                metaFile.delete()
                throw IOException("cannot delete $file")
            }
            changed(entries - file.name + (metaFile.name to IndexEntry.of(metaFile, meta)))
        }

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
     * The saved run [id] as far as this phone has it, read from its file now: with its points ([load]), or, for a run
     * that gave them up ([dropPoints]), its meta. Null when there is none or it cannot be read. For what needs to know
     * a run is there and its facts, not its route (an import found again, the source of a deleted run).
     */
    fun loadInfo(id: String): RunInfo? = load(id) ?: metaFileOf(id).takeIf { pointsDropped(id) }?.let(::readMeta)

    /**
     * Every readable run file with all its points, oldest first; broken files are set aside or skipped (see [read]).
     * Runs without their points ([dropPoints]) are not among them. Reads everything, however many runs there are: for
     * the tests and for looking at a phone's files, never for a screen. The app goes by [runs] and [load].
     */
    fun loadAll(): List<RecordedRun> =
        runFiles()
            .orEmpty()
            .filter { it.name.endsWith(RUN_SUFFIX) }
            .mapNotNull(::read)
            .sortedBy { it.startedAtMs }

    /**
     * Brings [runs] in step with the run files: a file whose entry still holds (the same length and time as when the
     * entry was made, see [IndexEntry.holdsFor]) is not read at all, a new or changed one is read and gets a new
     * entry, and the entry of a file that is gone goes. The first call takes the entries from the index on disk; with
     * none it can go by (the first start with an index, one deleted, broken or of another version) every file is read
     * once. The index is written when it differs from what is on disk. A run without its points is read from its
     * `.meta` file the same way; when its run file is there too (a [dropPoints] stopped half way, a save after it),
     * the run file counts.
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
            val withPoints = files.orEmpty().mapTo(HashSet()) { it.name }
            for (file in files.orEmpty()) {
                if (file.name.endsWith(META_SUFFIX) && idOf(file) + RUN_SUFFIX in withPoints) continue
                // The file's length and time from before it is read: one that changes meanwhile is read again next time
                val bytes = file.length()
                val modifiedMs = file.lastModified()
                val entry =
                    known[file.name]?.takeIf { it.holdsFor(bytes, modifiedMs) }
                        ?: metaOf(file)?.let { IndexEntry(bytes, modifiedMs, it) }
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

    private fun fileOf(id: String) = File(dir, id + RUN_SUFFIX)

    private fun metaFileOf(id: String) = File(dir, id + META_SUFFIX)

    private fun idOf(file: File) = file.name.substringBeforeLast('.')

    /**
     * The run files, with their points (`.json`) and without (`.meta`); null when the directory is not there or
     * cannot be listed. Temporary files and files set aside end otherwise.
     */
    private fun runFiles(): Array<File>? =
        dir.listFiles { file -> file.isFile && (file.name.endsWith(RUN_SUFFIX) || file.name.endsWith(META_SUFFIX)) }

    /** The meta of a run file of [runFiles]: made of the run's points, or read from a `.meta` file. */
    private fun metaOf(file: File): RunMeta? =
        if (file.name.endsWith(META_SUFFIX)) readMeta(file) else read(file)?.let(RunMeta::of)

    /** [read] that leaves a file that does not parse where it is: for a check, not for a start. */
    private fun readOrNull(file: File): RecordedRun? =
        try {
            GebitesJson.decodeFromString(RecordedRun.serializer(), readText(file)).withImportPauses()
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    /** The meta in a `.meta` [file], or null when it cannot be read; one that does not parse is set aside as in [read]. */
    private fun readMeta(file: File): RunMeta? =
        try {
            GebitesJson.decodeFromString(RunMeta.serializer(), readText(file))
        } catch (e: IOException) {
            logWarn(TAG, "Run meta file unreadable: ${file.name}", e)
            null
        } catch (e: IllegalArgumentException) {
            // SerializationException included
            setAside(file, e)
            null
        }

    /** Writes [text] to [file] atomically: a temporary file, synced, renamed into place. */
    private fun writeAtomically(
        file: File,
        text: String,
    ) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot create $dir")
        val tmp = File(dir, "${file.name}.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray())
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException("cannot rename $tmp")
        }
    }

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

        /** A run file with all its points: a [RecordedRun]. */
        const val RUN_SUFFIX = ".json"

        /** A run file without its points: only its [RunMeta] ([dropPoints]). */
        const val META_SUFFIX = ".meta"
    }
}
