package de.gebites.app.landmark

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** How many pictures the phone keeps on disk; the ones looked at longest ago go first. */
const val PHOTO_CACHE_FILES = 60

/** The share of the app's heap the decoded pictures may take: an eighth. */
private const val MEMORY_SHARE = 8

/** The long side the cards decode a picture to, in pixels: as sharp as a phone screen shows it full width. */
private const val DECODE_LONG_SIDE_PX = 1600

/**
 * The landmark pictures this phone has seen, as files `<pictureId>.jpg` under `landmark-photos/` in [cacheDir] (a
 * picture never changes under its id), at most [PHOTO_CACHE_FILES]; a picture not there yet comes from the server
 * through [api] (null: no account). The last ones decoded stay in memory (an eighth of the heap). Blocking; call it
 * off the main thread.
 */
class PhotoCache(
    cacheDir: File,
    private val api: () -> GebitesApi?,
) {
    private val dir = File(cacheDir, "landmark-photos")
    private val memory =
        object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / MEMORY_SHARE).toInt()) {
            override fun sizeOf(
                key: String,
                value: Bitmap,
            ): Int = value.allocationByteCount
        }

    /**
     * The picture [pictureId] decoded: from memory, from disk, else from the server. Null when it cannot be had now
     * (offline, deleted meanwhile, unreadable).
     */
    fun load(pictureId: String): Bitmap? {
        memory.get(pictureId)?.let { return it }
        val file = fileOf(pictureId)
        if (!file.isFile) {
            val bytes =
                try {
                    api()?.landmarkPicture(pictureId)
                } catch (_: ApiError) {
                    null
                } ?: return null
            put(pictureId, bytes)
        } else {
            // Looked at now: it stays longer
            file.setLastModified(System.currentTimeMillis())
        }
        return decodeFile(file)?.also { memory.put(pictureId, it) }
    }

    /** A picture from a file of the phone's own (one waiting to be sent), decoded as [load] does. */
    fun loadLocal(file: File): Bitmap? = memory.get(file.path) ?: decodeFile(file)?.also { memory.put(file.path, it) }

    /** Keeps [bytes] as picture [pictureId] (one this phone sent, or one just downloaded). */
    @Synchronized
    fun put(
        pictureId: String,
        bytes: ByteArray,
    ) {
        try {
            dir.mkdirs()
            val file = fileOf(pictureId)
            val tmp = File(dir, "${file.name}.tmp")
            FileOutputStream(tmp).use { it.write(bytes) }
            if (!tmp.renameTo(file)) tmp.delete()
            trim()
        } catch (_: IOException) {
            // Only a cache: fetched again next time
        }
    }

    private fun trim() {
        val files = dir.listFiles().orEmpty().filter { it.name.endsWith(".jpg") }
        if (files.size <= PHOTO_CACHE_FILES) return
        files.sortedBy { it.lastModified() }.take(files.size - PHOTO_CACHE_FILES).forEach { it.delete() }
    }

    /** The file of [pictureId]; ids are UUIDs, anything else is made safe for a name. */
    private fun fileOf(pictureId: String) = File(dir, pictureId.replace(Regex("[^A-Za-z0-9-]"), "_") + ".jpg")

    private fun decodeFile(file: File): Bitmap? {
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
        return BitmapFactory.decodeFile(file.path, opts)
    }
}

/**
 * The power of two to decode a [w] by [h] picture at: the largest that keeps its long side at least [longSide], so a
 * picture decodes at most a little over twice that long and never blurred.
 */
internal fun sampleSize(
    w: Int,
    h: Int,
    longSide: Int = DECODE_LONG_SIDE_PX,
): Int {
    var sample = 1
    while (maxOf(w, h) / (sample * 2) >= longSide) sample *= 2
    return sample
}
