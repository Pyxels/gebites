package de.gebites.core.notify

import de.gebites.core.api.FeedbackNoticeDto
import de.gebites.core.api.collapseWhitespace

/**
 * The feedback reports a feedback admin is told about (`GET /feedback/notices` on the phone, the server's pushes to the
 * web app), each once. The first look as an admin starts from a [baseline]: what came before the previous look (when
 * the player was no admin yet) counts as told, so a new admin is told of what comes after, not of the backlog. Pure.
 */
object FeedbackNotices {
    /** How far back the server answers reports: a device away for longer misses the ones before. */
    const val WINDOW_MS = 7 * 24 * 60 * 60 * 1000L

    /** The most code points of a report's words in its preview, the ellipsis included. */
    const val PREVIEW_CHARS = 100

    /**
     * The reports taken as told at the first look as an admin (no set of told ones yet): those of [reports] received
     * at or before [sinceMs], the server's time of the previous look; all of them without one (the first look of a
     * device, an older server, a server restarted).
     */
    fun baseline(
        reports: List<FeedbackNoticeDto>,
        sinceMs: Long?,
    ): Set<String> = reports.filter { sinceMs == null || it.receivedAtMs <= sinceMs }.mapTo(HashSet()) { it.id }

    /** The reports of [reports] not in [notified] yet, oldest first. */
    fun toNotify(
        reports: List<FeedbackNoticeDto>,
        notified: Set<String>,
    ): List<FeedbackNoticeDto> =
        reports
            .filter { it.id !in notified }
            .sortedWith(compareBy({ it.receivedAtMs }, { it.id }))

    /**
     * The reports remembered as told after a look: [notified] and [told], only those [reports] still hold (the server
     * answers [WINDOW_MS]), so the set stays small and none is told twice.
     */
    fun notifiedAfter(
        reports: List<FeedbackNoticeDto>,
        notified: Set<String>,
        told: List<FeedbackNoticeDto>,
    ): Set<String> = (notified + told.map { it.id }) intersect reports.mapTo(HashSet()) { it.id }

    /**
     * [text] on one line (runs of Unicode white space as one space), at most [PREVIEW_CHARS] code points, cut with
     * "…".
     */
    fun preview(text: String): String {
        val line = collapseWhitespace(text).trim()
        if (line.codePointCount(0, line.length) <= PREVIEW_CHARS) return line
        val end = line.offsetByCodePoints(0, PREVIEW_CHARS - 1)
        return line.substring(0, end).trimEnd() + "…"
    }
}
