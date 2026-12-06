package de.gebites.app.feedback

import de.gebites.core.GebitesJson
import de.gebites.core.api.FeedbackUpload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** The most reports that wait on the phone; a new one beyond is refused. */
const val FEEDBACK_QUEUE_MAX = 10

private const val DIR_NAME = "feedback-queue"
private const val SUFFIX = ".json"
private const val STATE_NAME = "backoff.state"

/** When the queue may be sent again ([notBeforeMs]) and how often each report failed so far. */
@Serializable
private data class QueueState(
    val notBeforeMs: Long = 0,
    val attempts: Map<String, Int> = emptyMap(),
)

/**
 * Feedback reports waiting for the sync, one file per report under `feedback-queue/` in [filesDir]:
 * `<createdAtMs>-<id>.json` holding the whole request body. Written atomically (`.tmp`, fsync, rename); a report goes
 * only once the server confirmed it ([remove]). An unreadable file is renamed aside, a report that keeps failing
 * goes aside as `.failed` ([setAsideFailed]). The backoff ([notBeforeMs]) and the failures per report live in
 * `backoff.state` beside them. Blocking; call it off the main thread.
 */
class FeedbackQueue(
    filesDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dir = File(filesDir, DIR_NAME)
    private val mutableCount = MutableStateFlow(0)

    /** How many reports wait. */
    val count: StateFlow<Int> = mutableCount.asStateFlow()

    init {
        dir
            .listFiles()
            .orEmpty()
            .filter { it.name.endsWith(".tmp") }
            .forEach { it.delete() }
        mutableCount.value = files().size
    }

    /** Keeps [u] until it is sent; false when [FEEDBACK_QUEUE_MAX] reports wait already. */
    @Synchronized
    @Throws(IOException::class)
    fun add(u: FeedbackUpload): Boolean {
        val waiting = files()
        if (waiting.any { idOf(it) == u.id }) return true
        if (waiting.size >= FEEDBACK_QUEUE_MAX) return false
        dir.mkdirs()
        val name = "${u.createdAtMs}-${u.id}$SUFFIX"
        val tmp = File(dir, "$name.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(GebitesJson.encodeToString(FeedbackUpload.serializer(), u).encodeToByteArray())
            out.fd.sync()
        }
        if (!tmp.renameTo(File(dir, name))) {
            tmp.delete()
            throw IOException("cannot rename $tmp")
        }
        mutableCount.value = waiting.size + 1
        return true
    }

    /** The ids of the waiting reports, oldest first. */
    @Synchronized
    fun ids(): List<String> = files().map(::idOf)

    /** The report [id]; null when it is gone or unreadable (then it is set aside, never sent). */
    @Synchronized
    fun load(id: String): FeedbackUpload? {
        val file = fileOf(id) ?: return null
        return try {
            GebitesJson.decodeFromString(FeedbackUpload.serializer(), file.readText())
        } catch (_: IOException) {
            setAside(file)
        } catch (_: IllegalArgumentException) {
            // SerializationException included
            setAside(file)
        }
    }

    /** The report [id] is sent (or refused for good). */
    @Synchronized
    fun remove(id: String) {
        fileOf(id)?.delete()
        forget(id)
        mutableCount.value = files().size
    }

    /** Nothing is sent before this time (0: no backoff). */
    @Synchronized
    fun notBeforeMs(): Long = readState().notBeforeMs

    @Synchronized
    @Throws(IOException::class)
    fun setNotBefore(ms: Long) {
        writeState(readState().copy(notBeforeMs = ms))
    }

    /** Counts one more failed attempt of report [id]; the count so far. */
    @Synchronized
    @Throws(IOException::class)
    fun failed(id: String): Int {
        val state = readState()
        val count = (state.attempts[id] ?: 0) + 1
        writeState(state.copy(attempts = state.attempts + (id to count)))
        return count
    }

    /** Report [id] failed too often: renamed to `.failed`, kept for a look but never sent. */
    @Synchronized
    fun setAsideFailed(id: String) {
        fileOf(id)?.let { it.renameTo(File(dir, "${it.name}.failed")) }
        forget(id)
        mutableCount.value = files().size
    }

    private fun forget(id: String) {
        val state = readState()
        if (id !in state.attempts) return
        try {
            writeState(state.copy(attempts = state.attempts - id))
        } catch (_: IOException) {
            // A stale count only sets the report aside a little sooner
        }
    }

    private fun readState(): QueueState {
        val file = File(dir, STATE_NAME)
        if (!file.isFile) return QueueState()
        return try {
            GebitesJson.decodeFromString(QueueState.serializer(), file.readText())
        } catch (_: IOException) {
            QueueState()
        } catch (_: IllegalArgumentException) {
            // SerializationException included: start over without backoff
            QueueState()
        }
    }

    private fun writeState(state: QueueState) {
        dir.mkdirs()
        val tmp = File(dir, "$STATE_NAME.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(GebitesJson.encodeToString(QueueState.serializer(), state).encodeToByteArray())
            out.fd.sync()
        }
        if (!tmp.renameTo(File(dir, STATE_NAME))) {
            tmp.delete()
            throw IOException("cannot rename $tmp")
        }
    }

    private fun setAside(file: File): FeedbackUpload? {
        file.renameTo(File(dir, "${file.name}.corrupt-${clock()}"))
        mutableCount.value = files().size
        return null
    }

    private fun fileOf(id: String): File? = files().firstOrNull { idOf(it) == id }

    private fun files(): List<File> =
        dir
            .listFiles()
            .orEmpty()
            .filter { it.isFile && it.name.endsWith(SUFFIX) && '-' in it.name }
            .sortedWith(compareBy({ it.name.substringBefore('-').toLongOrNull() ?: Long.MAX_VALUE }, { it.name }))

    private fun idOf(file: File): String = file.name.removeSuffix(SUFFIX).substringAfter('-')
}
