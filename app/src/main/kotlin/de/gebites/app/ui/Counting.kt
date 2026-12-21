package de.gebites.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.MotionDurationScale
import kotlin.math.pow
import kotlin.math.roundToLong

/*
 * Points counting to their new value (Look > Motion): my points count up or down when they change on screen, the
 * recap counts them up once. The timing is the web app's (web/src/count.ts).
 */

/** A count takes this long, easing out. */
const val COUNT_MS = 600L

/** The value [f] (0 to 1) of the way from [from] to [to], easing out; whole tenths. */
fun countedAt(
    from: Long,
    to: Long,
    f: Double,
): Long =
    when {
        f >= 1 -> to
        f <= 0 -> from
        else -> from + ((to - from) * (1 - (1 - f).pow(3))).roundToLong()
    }

/**
 * [target] (tenths) as it counts: a change counts from the value shown to the new one over [COUNT_MS] while [active],
 * else it shows at once, as with animations removed (the system's animation scale). The first value shows as it is,
 * or counts from [from] when given (the recap). A newer value counts on from where the last one got to.
 */
@Composable
fun countedTenths(
    target: Long,
    active: Boolean = true,
    from: Long? = null,
): Long {
    var shown by remember { mutableLongStateOf(from ?: target) }
    val isActive by rememberUpdatedState(active)
    LaunchedEffect(target) {
        val start = shown
        if (start == target) return@LaunchedEffect
        val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        if (!isActive || scale == 0f) {
            shown = target
            return@LaunchedEffect
        }
        val duration = COUNT_MS * scale
        val t0 = withFrameMillis { it }
        while (true) {
            val f = (withFrameMillis { it } - t0) / duration.toDouble()
            shown = countedAt(start, target, f)
            if (f >= 1) break
        }
    }
    return shown
}
