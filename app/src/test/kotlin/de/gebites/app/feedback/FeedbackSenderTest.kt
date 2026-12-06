package de.gebites.app.feedback

import de.gebites.app.net.ApiError
import de.gebites.core.api.FeedbackResult
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FeedbackSenderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val berlin = ZoneId.of("Europe/Berlin")

    // 2026-12-06 10:00 in Berlin
    private var now = ZonedDateTime.of(2026, 12, 6, 10, 0, 0, 0, berlin).toInstant().toEpochMilli()

    private fun queueOf(
        n: Int,
        dir: File = tmp.newFolder(),
    ): Pair<FeedbackQueue, List<String>> {
        val q = FeedbackQueue(dir) { now }
        val ids = List(n) { report(createdAtMs = it.toLong()).also(q::add).id }
        return q to ids
    }

    private fun send(
        q: FeedbackQueue,
        block: (String) -> FeedbackResult,
    ) = FeedbackSender.sendQueued(q, now, berlin) { block(it.id) }

    @Test
    fun sentReportsGoOldestFirst() {
        val (q, ids) = queueOf(3)
        val sent = mutableListOf<String>()
        send(q) { id ->
            sent += id
            FeedbackResult(id, duplicate = id == ids[1])
        }
        assertEquals(ids, sent)
        assertEquals(emptyList(), q.ids())
    }

    @Test
    fun refusedForGoodGoes() {
        for (code in listOf("bad_feedback", "bad_json", "feedback_conflict", "too_large")) {
            val (q, _) = queueOf(2)
            send(q) { throw ApiError.Http(400, code) }
            assertEquals(emptyList(), q.ids(), code)
            assertEquals(0L, q.notBeforeMs())
        }
    }

    @Test
    fun otherErrorsStopKeepAndRest() {
        val hour = FEEDBACK_BACKOFF_MS
        val midnight = ZonedDateTime.of(2026, 12, 7, 0, 0, 0, 0, berlin).toInstant().toEpochMilli()
        val errors =
            listOf(
                ApiError.Http(429, "rate_limited") to midnight,
                ApiError.Http(404, "not_found") to now + hour,
                ApiError.Http(503, "http_503") to now + hour,
                ApiError.Http(413, "http_413") to now + hour,
            )
        for ((error, until) in errors) {
            val (q, ids) = queueOf(2)
            var calls = 0
            send(q) {
                calls++
                throw error
            }
            assertEquals(1, calls)
            assertEquals(ids, q.ids())
            assertEquals(until, q.notBeforeMs(), error.code)
        }
    }

    @Test
    fun rateLimitedLateInTheDayRestsAnHour() {
        now = ZonedDateTime.of(2026, 12, 6, 23, 30, 0, 0, berlin).toInstant().toEpochMilli()
        assertEquals(now + FEEDBACK_BACKOFF_MS, FeedbackSender.backoffUntil(429, now, berlin))
    }

    @Test
    fun noAnswerDoesNotRest() {
        val (q, ids) = queueOf(2)
        send(q) { throw ApiError.Network(IOException("down")) }
        assertEquals(ids, q.ids())
        assertEquals(0L, q.notBeforeMs())
    }

    @Test
    fun nothingGoesWhileResting() {
        val dir = tmp.newFolder()
        val (q, _) = queueOf(1, dir)
        send(q) { throw ApiError.Http(503, "http_503") }
        var calls = 0
        now += FEEDBACK_BACKOFF_MS - 1
        // Kept across a restart
        val again = FeedbackQueue(dir) { now }
        send(again) {
            calls++
            FeedbackResult(it)
        }
        assertEquals(0, calls)
        now += 1
        send(again) {
            calls++
            FeedbackResult(it)
        }
        assertEquals(1, calls)
        assertEquals(emptyList(), again.ids())
    }

    @Test
    fun aReportThatKeepsFailingIsSetAside() {
        val dir = tmp.newFolder()
        val (q, ids) = queueOf(2, dir)
        repeat(FEEDBACK_MAX_FAILURES - 1) {
            send(q) { throw ApiError.Http(500, "internal") }
            send(q) { throw ApiError.Network(IOException("down")) }
            now = q.notBeforeMs()
            // Rate limited is passing: it waits, but does not count
            send(q) { throw ApiError.Http(429, "rate_limited") }
            now = q.notBeforeMs()
        }
        assertEquals(ids, q.ids())
        send(q) { throw ApiError.Http(500, "internal") }
        assertEquals(listOf(ids[1]), q.ids())
        assertEquals(1, q.count.value)
        assertTrue(File(dir, "feedback-queue").list()!!.any { it.endsWith("${ids[0]}.json.failed") })
        // The next report starts with no failures
        now = q.notBeforeMs()
        send(q) { throw ApiError.Http(500, "internal") }
        assertEquals(listOf(ids[1]), q.ids())
    }

    @Test
    fun unauthorizedIsThrownOn() {
        val (q, ids) = queueOf(1)
        assertFailsWith<ApiError.Http> { send(q) { throw ApiError.Http(401, "unauthorized") } }
        assertEquals(ids, q.ids())
        assertEquals(0L, q.notBeforeMs())
    }
}
