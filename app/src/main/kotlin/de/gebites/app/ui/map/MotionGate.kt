package de.gebites.app.ui.map

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.maps.Style

/** How long a new render's land waits at most for motion to draw the old look over it. */
const val MOTION_WAIT_MS = 1_500L

/**
 * Holds a new render's land back until each of [parts] (the stamp, the aging fade) has drawn the look the map showed
 * before over it, or found nothing to move (Look > Motion): the land then never shows its new look before the old one
 * fades into it. A part that takes longer than [MOTION_WAIT_MS] is not waited for.
 */
class MotionGate(
    private vararg val parts: String,
) {
    private val ready = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** [part] is ready for the render of [version]: drew its first frame, or has nothing to move. */
    fun ready(
        part: String,
        version: Long,
    ) = ready.update { it + (part to version) }

    /** Waits until every part is ready for the render of [version], at most [timeoutMs]; whether all were. */
    suspend fun await(
        version: Long,
        timeoutMs: Long = MOTION_WAIT_MS,
    ): Boolean =
        withTimeoutOrNull(timeoutMs) {
            ready.first { done -> parts.all { done[it] == version } }
        } != null
}

/**
 * Whether the map still draws this style: a style of a destroyed map (or a replaced one) is cleared, and its layers
 * and sources must not be touched any more.
 */
internal val Style.live: Boolean get() = isFullyLoaded
