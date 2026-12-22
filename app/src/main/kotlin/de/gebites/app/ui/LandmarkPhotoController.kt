package de.gebites.app.ui

import android.graphics.Bitmap
import de.gebites.app.landmark.PhotoCache
import de.gebites.app.landmark.PhotoQueue
import de.gebites.app.landmark.QueuedPhoto
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * The photos of the landmarks I hold (rules 38 to 41): adding one (a new picture, read and shrunk off the main
 * thread), using my last one again, or removing it. Each change waits in [queue] for the next sync, which is asked for
 * at once ([requestSync]); the cards show it meanwhile ([pending]). A change the server refused for good is told once
 * ([tellRefused]). Pictures come from [cache]. Without a queue (tests) nothing changes.
 */
class LandmarkPhotoController(
    private val scope: CoroutineScope,
    private val queue: PhotoQueue?,
    private val cache: PhotoCache?,
    private val messages: MessageController,
    private val requestSync: () -> Unit,
    private val clock: () -> Long,
    /** A landmark's name by id, for the refusal; null when not known. */
    private val nameOf: (String) -> String?,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** My changes waiting for the sync, by landmark (the newest one of each). */
    val pending: Flow<Map<String, PendingPhoto>> =
        queue?.pending?.map { list -> list.associate { it.landmarkId to pendingOf(it) } } ?: flowOf(emptyMap())

    private fun pendingOf(q: QueuedPhoto): PendingPhoto =
        PendingPhoto(
            q.landmarkId,
            pictureId = q.reuse,
            localPath = if (q.hasPicture) queue?.pictureOf(q.id)?.path else null,
        )

    /**
     * A new picture for landmark [landmarkId]: [read] makes the JPEG to send (see
     * [de.gebites.app.landmark.PhotoPrep]); one that cannot be read says so.
     */
    fun add(
        landmarkId: String,
        read: () -> ByteArray,
    ) {
        val q = queue ?: return
        scope.launch {
            val ok =
                withContext(io) {
                    try {
                        val jpeg = read()
                        q.add(QueuedPhoto(UUID.randomUUID().toString(), landmarkId, clock(), hasPicture = true), jpeg)
                        true
                    } catch (_: IOException) {
                        false
                    } catch (_: SecurityException) {
                        // A picture the app may no longer read
                        false
                    } catch (_: OutOfMemoryError) {
                        false
                    }
                }
            if (ok) requestSync() else messages.show(UiMessage.PhotoUnreadable)
        }
    }

    /** My picture [pictureId] of landmark [landmarkId] again (rule 40). */
    fun reuse(
        landmarkId: String,
        pictureId: String,
    ) = enqueue(QueuedPhoto(UUID.randomUUID().toString(), landmarkId, clock(), reuse = pictureId))

    /**
     * Removes the photo of my holding of landmark [landmarkId], the picture [shown] from the server (null: none known);
     * its picture is deleted everywhere. A change of mine still waiting is what shows: its picture is the one removed.
     * Should another photo come before the removal reaches the server, it stays.
     */
    fun remove(
        landmarkId: String,
        shown: String?,
    ) {
        val waiting = queue?.pending?.value?.lastOrNull { it.landmarkId == landmarkId }
        val removes =
            when {
                waiting == null -> shown
                waiting.isRemoval -> waiting.removes
                waiting.hasPicture -> waiting.id
                else -> waiting.reuse
            }
        enqueue(QueuedPhoto(UUID.randomUUID().toString(), landmarkId, clock(), removes = removes))
    }

    private fun enqueue(change: QueuedPhoto) {
        val q = queue ?: return
        scope.launch {
            val ok =
                withContext(io) {
                    try {
                        q.add(change)
                        true
                    } catch (_: IOException) {
                        false
                    }
                }
            if (ok) requestSync() else messages.show(UiMessage.SaveFailed)
        }
    }

    /** The picture of [photo] decoded, off the main thread; null when it cannot be had now. */
    suspend fun load(photo: LandmarkPhotoUi): Bitmap? {
        val c = cache ?: return null
        return withContext(io) {
            photo.localPath?.let { c.loadLocal(File(it)) } ?: photo.pictureId?.let(c::load)
        }
    }

    /** [load] as a small thumbnail, for a list. */
    suspend fun loadThumb(photo: LandmarkPhotoUi): Bitmap? {
        val c = cache ?: return null
        return withContext(io) {
            photo.localPath?.let { c.loadLocalThumb(File(it)) } ?: photo.pictureId?.let(c::loadThumb)
        }
    }

    /** Tells of the changes the server refused since the last time (the app is on screen), once each. */
    fun tellRefused() {
        val q = queue ?: return
        scope.launch {
            val refused = withContext(io) { q.takeRefused() }
            // The newest says most; one message at a time
            val last = refused.lastOrNull() ?: return@launch
            messages.show(UiMessage.PhotoRefused(nameOf(last.landmarkId), last.code))
        }
    }

    /** Tells of refusals whenever the sync brings some, while [onScreen]. */
    fun watchRefused(onScreen: () -> Boolean) {
        val q = queue ?: return
        scope.launch { q.refused.collect { if (it.isNotEmpty() && onScreen()) tellRefused() } }
    }
}
