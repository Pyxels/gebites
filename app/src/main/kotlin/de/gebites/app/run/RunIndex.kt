package de.gebites.app.run

import de.gebites.app.logWarn
import de.gebites.core.GebitesJson
import kotlinx.serialization.Serializable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * What the index knows of one run file: its [meta], and the file's length ([bytes]) and last-modified time
 * ([modifiedMs]) when the meta was made of it. The entry holds only while the file still has both.
 */
@Serializable
data class IndexEntry(
    val bytes: Long,
    val modifiedMs: Long,
    val meta: RunMeta,
) {
    /**
     * Whether a file of [fileBytes] last modified at [fileModifiedMs] still is the file this entry was made of. A file
     * without a known time (0) is never taken for it.
     */
    fun holdsFor(
        fileBytes: Long,
        fileModifiedMs: Long,
    ): Boolean = fileModifiedMs > 0 && fileModifiedMs == modifiedMs && fileBytes == bytes

    companion object {
        /** The entry of [meta], just made of [file] as it is on disk now. */
        fun of(
            file: File,
            meta: RunMeta,
        ): IndexEntry = IndexEntry(file.length(), file.lastModified(), meta)
    }
}

/** The index as written: its [schema], the tolerance its lines were simplified with, and the [entries] by file name. */
@Serializable
private data class IndexFile(
    val schema: Int = 0,
    val lineToleranceM: Double = 0.0,
    val entries: Map<String, IndexEntry> = emptyMap(),
)

/**
 * The index of the saved runs, `run-index.json` under [filesDir]: a [RunMeta] per run file, so a start reads one small
 * file instead of every run with all its points. It is a cache and nothing more: the run files are the truth, each
 * entry is checked against its file ([IndexEntry.holdsFor]), and the file can be deleted at any time; the next start
 * then reads the runs once more. Blocking; [RunStore] is its only user.
 */
internal class RunIndex(
    filesDir: File,
) {
    private val file = File(filesDir, FILE_NAME)

    /** Whether the index is on disk. */
    fun exists(): Boolean = file.isFile

    /**
     * The entries as written, by run file name; null when there is no index to go by: none written yet, one that
     * cannot be read or does not parse, one of another [SCHEMA], or one whose lines were simplified differently. The
     * caller then makes every entry anew.
     */
    fun read(): Map<String, IndexEntry>? {
        if (!file.isFile) return null
        val index =
            try {
                GebitesJson.decodeFromString(IndexFile.serializer(), file.readText())
            } catch (e: IOException) {
                logWarn(TAG, "Run index unreadable, made anew", e)
                return null
            } catch (e: IllegalArgumentException) {
                // SerializationException included
                logWarn(TAG, "Run index broken, made anew", e)
                return null
            }
        return index.entries.takeIf { index.schema == SCHEMA && index.lineToleranceM == DisplayLine.TOLERANCE_M }
    }

    /**
     * Writes [entries] atomically (a temporary file renamed into place) and says whether that worked. A failure is
     * only logged: the index on disk is then older than the run files, which the next start notices entry by entry.
     */
    fun write(entries: Map<String, IndexEntry>): Boolean {
        val tmp = File(file.parentFile, "$FILE_NAME.tmp")
        return try {
            // By file name, so the same runs always give the same file
            val index = IndexFile(SCHEMA, DisplayLine.TOLERANCE_M, entries.toSortedMap())
            file.parentFile?.mkdirs()
            FileOutputStream(tmp).use { out ->
                out.write(GebitesJson.encodeToString(IndexFile.serializer(), index).toByteArray())
                out.fd.sync()
            }
            if (!tmp.renameTo(file)) throw IOException("cannot rename $tmp")
            true
        } catch (e: IOException) {
            tmp.delete()
            logWarn(TAG, "Run index not written", e)
            false
        } catch (e: IllegalArgumentException) {
            // A number JSON cannot hold: the runs are fine, only their index is not written
            tmp.delete()
            logWarn(TAG, "Run index not written", e)
            false
        }
    }

    companion object {
        const val FILE_NAME = "run-index.json"

        /**
         * Raised when [RunMeta] or the way it is made changes, so every older index is made anew. 2: the paused time
         * of every run has the stops nobody paused for.
         */
        const val SCHEMA = 2

        private const val TAG = "RunIndex"
    }
}
