package de.gebites.app.landmark

import de.gebites.core.GebitesJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

private const val DIR_NAME = "landmark-photo-queue"
private const val SUFFIX = ".json"
private const val JPEG = ".jpg"
private const val REFUSED_NAME = "refused.json"

/**
 * A change of a landmark photo waiting for the sync (rule 41): [id] (a UUID, the change's id on the server) for
 * landmark [landmarkId], made at [createdAtMs]. With [hasPicture] a new picture waits beside it as `<id>.jpg`; else
 * [reuse] is a picture of mine to use again; neither removes the photo of my holding.
 */
@Serializable
data class QueuedPhoto(
    val id: String,
    val landmarkId: String,
    val createdAtMs: Long,
    val hasPicture: Boolean = false,
    val reuse: String? = null,
    /** For a removal: the picture shown when I asked (see `LandmarkPhotoChange.removes`); null: whatever shows. */
    val removes: String? = null,
) {
    /** Neither a new picture nor one again: it removes the holding's photo. */
    val isRemoval: Boolean get() = !hasPicture && reuse == null
}

/** The server refused the change of landmark [landmarkId] for good, for [code] (a `LandmarkRefusals` code). */
@Serializable
data class PhotoRefusal(
    val landmarkId: String,
    val code: String,
)

/**
 * Landmark photo changes waiting for the sync, under `landmark-photo-queue/` in [filesDir]: `<createdAtMs>-<id>.json`
 * with the change, and `<id>.jpg` beside it for a new picture (written first, so a change never waits without its
 * picture). Written atomically (`.tmp`, fsync, rename). A new picture (or one used again) of a landmark replaces the
 * pictures still waiting for it after its last waiting removal: only the newest would show, and no picture the server
 * would keep goes missing. Removals always wait to be sent, and so does what waits before one: "add, then remove"
 * removes the picture just added, not the one shown before. The refusals the app tells of wait in `refused.json`
 * until it has told me ([takeRefused]). Blocking; call it off the main thread.
 */
class PhotoQueue(
    filesDir: File,
) {
    private val dir = File(filesDir, DIR_NAME)
    private val mutablePending = MutableStateFlow<List<QueuedPhoto>>(emptyList())
    private val mutableRefused = MutableStateFlow<List<PhotoRefusal>>(emptyList())

    /** The changes waiting, oldest first. */
    val pending: StateFlow<List<QueuedPhoto>> = mutablePending.asStateFlow()

    /** The changes refused since the app last told me. */
    val refused: StateFlow<List<PhotoRefusal>> = mutableRefused.asStateFlow()

    init {
        dir
            .listFiles()
            .orEmpty()
            .filter { it.name.endsWith(".tmp") }
            .forEach { it.delete() }
        // A picture whose change never got written (the app stopped in between) is not waited for
        val waiting = files().map { idOf(it) }.toSet()
        dir
            .listFiles()
            .orEmpty()
            .filter { it.name.endsWith(JPEG) && it.name.removeSuffix(JPEG) !in waiting }
            .forEach { it.delete() }
        mutablePending.value = load()
        mutableRefused.value = readRefused()
    }

    /** Keeps [change] (with the picture [jpeg] when [QueuedPhoto.hasPicture]) until it is sent. */
    @Synchronized
    @Throws(IOException::class)
    fun add(
        change: QueuedPhoto,
        jpeg: ByteArray? = null,
    ) {
        require(change.hasPicture == (jpeg != null)) { "a new picture comes with its bytes" }
        dir.mkdirs()
        jpeg?.let { write(File(dir, "${change.id}$JPEG"), it) }
        write(
            File(dir, "${change.createdAtMs}-${change.id}$SUFFIX"),
            GebitesJson.encodeToString(QueuedPhoto.serializer(), change).encodeToByteArray(),
        )
        if (!change.isRemoval) {
            // The pictures waiting since the landmark's last waiting removal, newest first
            val earlier = mutablePending.value.filter { it.landmarkId == change.landmarkId && it.id != change.id }
            for (e in earlier.asReversed()) {
                if (e.isRemoval) break
                delete(e.id)
            }
        }
        mutablePending.value = load()
    }

    /** The picture of the waiting change [id]; null when it has none (or it is gone). */
    fun pictureOf(id: String): File? = File(dir, "$id$JPEG").takeIf { it.isFile }

    /** The change [id] is sent (or refused for good). */
    @Synchronized
    fun remove(id: String) {
        delete(id)
        mutablePending.value = load()
    }

    /** The change of landmark [landmarkId] was refused for [code]. The app tells me once ([takeRefused]). */
    @Synchronized
    fun refuse(
        landmarkId: String,
        code: String,
    ) {
        val next = (mutableRefused.value + PhotoRefusal(landmarkId, code)).distinct()
        try {
            writeRefused(next)
        } catch (_: IOException) {
            // Told while the app runs; only a restart before then forgets it
        }
        mutableRefused.value = next
    }

    /** The refusals to tell of, which are then forgotten. */
    @Synchronized
    fun takeRefused(): List<PhotoRefusal> {
        val out = mutableRefused.value
        if (out.isEmpty()) return out
        File(dir, REFUSED_NAME).delete()
        mutableRefused.value = emptyList()
        return out
    }

    private fun delete(id: String) {
        files().filter { idOf(it) == id }.forEach { it.delete() }
        File(dir, "$id$JPEG").delete()
    }

    private fun load(): List<QueuedPhoto> =
        files().mapNotNull { file ->
            try {
                GebitesJson.decodeFromString(QueuedPhoto.serializer(), file.readText()).takeIf {
                    !it.hasPicture || File(dir, "${it.id}$JPEG").isFile
                } ?: run {
                    file.delete()
                    null
                }
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                // SerializationException included: never sent
                file.delete()
                null
            }
        }

    private fun readRefused(): List<PhotoRefusal> {
        val file = File(dir, REFUSED_NAME)
        if (!file.isFile) return emptyList()
        return try {
            GebitesJson.decodeFromString(ListSerializer(PhotoRefusal.serializer()), file.readText())
        } catch (_: IOException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }

    private fun writeRefused(refusals: List<PhotoRefusal>) {
        dir.mkdirs()
        write(
            File(dir, REFUSED_NAME),
            GebitesJson.encodeToString(ListSerializer(PhotoRefusal.serializer()), refusals).encodeToByteArray(),
        )
    }

    private fun write(
        file: File,
        bytes: ByteArray,
    ) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException("cannot rename $tmp")
        }
    }

    private fun files(): List<File> =
        dir
            .listFiles()
            .orEmpty()
            .filter { it.isFile && it.name.endsWith(SUFFIX) && it.name != REFUSED_NAME && '-' in it.name }
            .sortedWith(compareBy({ it.name.substringBefore('-').toLongOrNull() ?: Long.MAX_VALUE }, { it.name }))

    private fun idOf(file: File): String = file.name.removeSuffix(SUFFIX).substringAfter('-')
}
