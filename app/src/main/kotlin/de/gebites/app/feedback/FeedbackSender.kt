package de.gebites.app.feedback

import de.gebites.app.net.ApiError
import de.gebites.core.api.FeedbackResult
import de.gebites.core.api.FeedbackUpload
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

/** The server's own answers that refuse a report for good: sending it again would get the same. */
private val REFUSED = setOf("bad_feedback", "bad_json", "feedback_conflict", "too_large")

private const val UNAUTHORIZED = 401
private const val RATE_LIMITED = 429

/** How long the queue rests after an error answer (at least, for rate limited). */
const val FEEDBACK_BACKOFF_MS = 60 * 60 * 1000L

/** A report is set aside after this many error answers (no answer at all and 429 do not count). */
const val FEEDBACK_MAX_FAILURES = 5

/** Sends the waiting feedback reports with the sync. */
object FeedbackSender {
    /**
     * Sends the reports of [queue] with [send], oldest first, unless the queue rests until after [nowMs]. Each goes
     * from the queue once the server took it (a duplicate included) or refused it for good. No answer stops here and
     * keeps every report for the next sync. Any other error answer (rate limited, a server without feedback, a 5xx, a
     * proxy's page) stops too and rests the queue: after 429 until the next midnight in [zone] or an hour, whichever
     * is later, else an hour; the report is set aside after [FEEDBACK_MAX_FAILURES] such answers (429 not counted). A 401 is thrown
     * on, so the sync sees it.
     */
    fun sendQueued(
        queue: FeedbackQueue,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        send: (FeedbackUpload) -> FeedbackResult,
    ) {
        if (nowMs < queue.notBeforeMs()) return
        for (id in queue.ids()) {
            val report = queue.load(id) ?: continue
            try {
                send(report)
            } catch (e: ApiError.Http) {
                if (e.status == UNAUTHORIZED) throw e
                if (e.code !in REFUSED) {
                    rest(queue, id, backoffUntil(e.status, nowMs, zone), count = e.status != RATE_LIMITED)
                    return
                }
            } catch (_: ApiError.Network) {
                return
            }
            queue.remove(id)
        }
    }

    private fun rest(
        queue: FeedbackQueue,
        id: String,
        untilMs: Long,
        count: Boolean,
    ) {
        try {
            if (count && queue.failed(id) >= FEEDBACK_MAX_FAILURES) queue.setAsideFailed(id)
            queue.setNotBefore(untilMs)
        } catch (_: IOException) {
            // The phone's own file: the next sync tries again sooner, nothing is lost
        }
    }

    /** Until when the queue rests after an error answer with [status] at [nowMs]. */
    fun backoffUntil(
        status: Int,
        nowMs: Long,
        zone: ZoneId,
    ): Long {
        val hour = nowMs + FEEDBACK_BACKOFF_MS
        if (status != RATE_LIMITED) return hour
        val midnight =
            Instant
                .ofEpochMilli(nowMs)
                .atZone(zone)
                .toLocalDate()
                .plusDays(1)
                .atStartOfDay(zone)
                .toInstant()
                .toEpochMilli()
        return maxOf(midnight, hour)
    }
}
