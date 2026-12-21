package de.gebites.app.landmark

import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkPhotoChange
import de.gebites.core.api.LandmarkRefusals
import de.gebites.core.api.RunRefusals
import java.io.IOException
import java.util.Base64

private const val UNAUTHORIZED = 401

/**
 * The server's answers that refuse a change for good: sending it again would get the same. Those in [TOLD] are told to
 * me once ([PhotoQueue.refuse]); the others (a landmark that is gone, a change id taken) only drop the change.
 */
private val DROPPED =
    setOf(
        LandmarkRefusals.NOT_HOLDER,
        LandmarkRefusals.BAD_PHOTO,
        LandmarkRefusals.NO_PHOTO,
        LandmarkRefusals.NO_LANDMARK,
        LandmarkRefusals.PHOTO_CONFLICT,
        LandmarkRefusals.TOO_MANY_PHOTOS,
        RunRefusals.TOO_LARGE,
        "bad_json",
        "http_413",
    )

/** The refusals the app tells of: not mine any more, too many today, a picture it cannot use, one gone meanwhile. */
private val TOLD =
    setOf(
        LandmarkRefusals.NOT_HOLDER,
        LandmarkRefusals.TOO_MANY_PHOTOS,
        LandmarkRefusals.BAD_PHOTO,
        LandmarkRefusals.NO_PHOTO,
        RunRefusals.TOO_LARGE,
        "http_413",
    )

/** Sends the waiting landmark photo changes with the sync. */
object PhotoSender {
    /**
     * Sends the changes of [queue] with [api], oldest first. Each goes from the queue once the server took it (a new
     * picture then goes into [cache] under its id, so it is never downloaded) or refused it for good; most refusals are
     * noted for the app to tell ([PhotoQueue.refuse]). No answer, or any other error answer (a 5xx, a proxy's page, an
     * older server's 404), stops here and keeps every change for the next sync. A 401 is thrown on, so the sync sees
     * it. Each landmark the server answered with goes to [onTaken] before its change leaves the queue.
     */
    fun sendQueued(
        queue: PhotoQueue,
        api: GebitesApi,
        cache: PhotoCache?,
        onTaken: (LandmarkDto) -> Unit = {},
    ) {
        for (change in queue.pending.value) {
            val jpeg =
                if (change.hasPicture) {
                    try {
                        queue.pictureOf(change.id)?.readBytes()
                    } catch (_: IOException) {
                        null
                    } ?: run {
                        queue.remove(change.id)
                        continue
                    }
                } else {
                    null
                }
            val body =
                LandmarkPhotoChange(
                    change.id,
                    jpeg?.let { Base64.getEncoder().encodeToString(it) },
                    change.reuse,
                    change.removes,
                )
            try {
                val stored = api.setLandmarkPhoto(change.landmarkId, body)
                jpeg?.let { cache?.put(change.id, it) }
                // Before it leaves the queue, so the card never shows the photo before it meanwhile
                onTaken(stored)
            } catch (e: ApiError.Http) {
                when {
                    e.status == UNAUTHORIZED -> throw e
                    e.code !in DROPPED -> return
                    e.code in TOLD -> queue.refuse(change.landmarkId, e.code)
                }
            } catch (_: ApiError.Network) {
                return
            }
            queue.remove(change.id)
        }
    }
}
