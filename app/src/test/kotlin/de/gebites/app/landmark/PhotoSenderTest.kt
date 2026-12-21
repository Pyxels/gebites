package de.gebites.app.landmark

import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkPhotoChange
import de.gebites.core.api.LandmarkRefusals
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoSenderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val jpeg = byteArrayOf(-1, -40, 7)

    private fun queue(): PhotoQueue =
        PhotoQueue(tmp.newFolder()).apply {
            add(QueuedPhoto("a", "l1", createdAtMs = 1, hasPicture = true), jpeg)
            add(QueuedPhoto("b", "l2", createdAtMs = 2, reuse = "old"))
            add(QueuedPhoto("c", "l3", createdAtMs = 3, removes = "shown"))
        }

    private class Api(
        val answer: (String, LandmarkPhotoChange) -> Unit,
    ) : GebitesApi by unused() {
        val sent = ArrayList<Pair<String, LandmarkPhotoChange>>()

        override fun setLandmarkPhoto(
            id: String,
            change: LandmarkPhotoChange,
        ): LandmarkDto {
            sent += id to change
            answer(id, change)
            return LandmarkDto(id, "x", "tower", 0.0, 0.0, "p1", 0)
        }
    }

    @Test
    fun takenChangesGoOldestFirst() {
        val q = queue()
        val api = Api { _, _ -> }
        val taken = ArrayList<String>()
        PhotoSender.sendQueued(q, api, null) {
            // Still waiting when the answer is kept
            assertTrue(q.pending.value.any { c -> c.landmarkId == it.id })
            taken += it.id
        }
        assertEquals(listOf("l1", "l2", "l3"), taken)
        assertEquals(listOf("l1", "l2", "l3"), api.sent.map { it.first })
        val (first, second, third) = api.sent.map { it.second }
        assertContentEquals(jpeg, Base64.getDecoder().decode(first.jpeg))
        assertNull(first.reuse)
        assertEquals(LandmarkPhotoChange("b", null, "old"), second)
        assertEquals(LandmarkPhotoChange("c", null, null, removes = "shown"), third)
        assertEquals(emptyList(), q.pending.value)
    }

    @Test
    fun notHeldAnyMoreIsDroppedAndTold() {
        val q = queue()
        PhotoSender.sendQueued(
            q,
            Api { id, _ ->
                if (id ==
                    "l2"
                ) {
                    throw ApiError.Http(403, LandmarkRefusals.NOT_HOLDER)
                }
            },
            null,
        )
        assertEquals(emptyList(), q.pending.value)
        assertEquals(listOf(PhotoRefusal("l2", LandmarkRefusals.NOT_HOLDER)), q.refused.value)
    }

    @Test
    fun refusedForGoodIsDroppedAndMostAreTold() {
        val told =
            listOf(
                LandmarkRefusals.BAD_PHOTO,
                LandmarkRefusals.TOO_MANY_PHOTOS,
                LandmarkRefusals.NO_PHOTO,
                "too_large",
            )
        for (code in told) {
            val q = queue()
            PhotoSender.sendQueued(q, Api { id, _ -> if (id == "l1") throw ApiError.Http(400, code) }, null)
            assertEquals(emptyList(), q.pending.value, code)
            assertEquals(listOf(PhotoRefusal("l1", code)), q.refused.value, code)
        }
        for (code in listOf(LandmarkRefusals.NO_LANDMARK, LandmarkRefusals.PHOTO_CONFLICT)) {
            val q = queue()
            PhotoSender.sendQueued(q, Api { _, _ -> throw ApiError.Http(404, code) }, null)
            assertEquals(emptyList(), q.pending.value, code)
            assertEquals(emptyList(), q.refused.value, code)
        }
    }

    @Test
    fun otherErrorsStopAndKeepEverything() {
        val errors =
            listOf(
                ApiError.Http(503, "http_503"),
                ApiError.Http(404, "not_found"),
                ApiError.Network(java.io.IOException()),
            )
        for (error in errors) {
            val q = queue()
            val api = Api { _, _ -> throw error }
            PhotoSender.sendQueued(q, api, null)
            assertEquals(1, api.sent.size)
            assertEquals(listOf("a", "b", "c"), q.pending.value.map { it.id })
        }
    }

    @Test
    fun unauthorizedIsThrownOn() {
        val q = queue()
        assertFailsWith<ApiError.Http> {
            PhotoSender.sendQueued(q, Api { _, _ -> throw ApiError.Http(401, "unauthorized") }, null)
        }
        assertEquals(3, q.pending.value.size)
    }
}

private fun unused(): GebitesApi =
    java.lang.reflect.Proxy.newProxyInstance(
        GebitesApi::class.java.classLoader,
        arrayOf(GebitesApi::class.java),
    ) { _, m, _ ->
        throw UnsupportedOperationException(m.name)
    } as GebitesApi
