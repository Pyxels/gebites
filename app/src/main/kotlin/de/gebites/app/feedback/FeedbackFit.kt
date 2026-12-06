package de.gebites.app.feedback

import de.gebites.core.GebitesJson
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.FeedbackRun
import de.gebites.core.api.FeedbackUpload
import kotlin.math.ceil

/** The most points of a run thinned to fit a report. */
const val FEEDBACK_RUN_POINTS = 5_000

/** Room for the request around the report: the fit aims this much below [ApiLimits.MAX_FEEDBACK_BYTES]. */
const val FEEDBACK_FIT_BYTES = ApiLimits.MAX_FEEDBACK_BYTES - 16 * 1024

/**
 * [run] with about [maxPoints] points: every n-th, the segment starts (pauses) and the last point always kept, the
 * segment starts remapped to the kept points. As it is when it has no more than [maxPoints].
 */
fun thinRun(
    run: FeedbackRun,
    maxPoints: Int,
): FeedbackRun {
    val n = run.points.size
    if (n <= maxPoints || maxPoints <= 0) return run
    val stride = ceil(n.toDouble() / maxPoints).toInt()
    val starts = run.segmentStarts.filter { it in 0 until n }.toSet()
    val kept = (0 until n).filter { it % stride == 0 || it in starts || it == n - 1 }
    val position = HashMap<Int, Int>(kept.size * 2).apply { kept.forEachIndexed { at, i -> put(i, at) } }
    return run.copy(
        points = kept.map { run.points[it] },
        segmentStarts = run.segmentStarts.mapNotNull { position[it] },
        thinnedFrom = run.thinnedFrom ?: n,
    )
}

/** The size of [u] as the request body. */
fun feedbackBytes(u: FeedbackUpload): Int =
    GebitesJson.encodeToString(FeedbackUpload.serializer(), u).encodeToByteArray().size

/**
 * [u] made to fit [maxBytes], each step only when still needed: the run thinned to [FEEDBACK_RUN_POINTS], the run
 * left out, the unmarked picture left out when there is a marked one, all pictures left out. [FeedbackUpload.dropped]
 * says what went (run-thinned, run, screen, pictures), so the admin knows.
 */
fun fitFeedback(
    u: FeedbackUpload,
    maxBytes: Int = FEEDBACK_FIT_BYTES,
): FeedbackUpload {
    var r = u
    if (feedbackBytes(r) <= maxBytes) return r
    val run = r.run
    if (run != null && run.points.size > FEEDBACK_RUN_POINTS) {
        r = r.copy(run = thinRun(run, FEEDBACK_RUN_POINTS), dropped = r.dropped + "run-thinned")
        if (feedbackBytes(r) <= maxBytes) return r
    }
    if (r.run != null) {
        r = r.copy(run = null, dropped = r.dropped - "run-thinned" + "run")
        if (feedbackBytes(r) <= maxBytes) return r
    }
    if (r.screenPng != null && r.markedPng != null) {
        r = r.copy(screenPng = null, dropped = r.dropped + "screen")
        if (feedbackBytes(r) <= maxBytes) return r
    }
    if (r.screenPng != null || r.markedPng != null) {
        r = r.copy(screenPng = null, markedPng = null, dropped = r.dropped - "screen" + "pictures")
    }
    return r
}
