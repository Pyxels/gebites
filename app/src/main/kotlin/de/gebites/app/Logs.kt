package de.gebites.app

import android.annotation.SuppressLint
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.ReceiveChannel
import java.util.concurrent.atomic.AtomicReference

/** Logs a warning; the JVM unit tests have no Android log (its stub throws), so it is best effort. */
@SuppressLint("LogNotTimber") // The app has no Timber; a few warnings do not warrant it
fun logWarn(
    tag: String,
    message: String,
    error: Throwable? = null,
) {
    runCatching { Log.w(tag, message, error) }
}

/**
 * [block], or [fallback] when it throws: geometry work on the claims and runs (JTS can throw on data it cannot handle)
 * must not crash the app, which would then crash again at every start on the same files. Logged under [what].
 * Cancellation goes through.
 */
inline fun <T> guarded(
    what: String,
    fallback: T,
    block: () -> T,
): T =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: RuntimeException) {
        logWarn("Guard", "$what failed", e)
        fallback
    }

/**
 * [guarded] that falls back to the last value [of] computed well, so one failing input does not blank what showed
 * (the map's land, the score); [empty] only when none has been made yet. Thread-safe.
 */
class LastGood<T : Any> {
    private val last = AtomicReference<T?>(null)

    fun of(
        what: String,
        empty: () -> T,
        block: () -> T,
    ): T {
        val value = guarded<T?>(what, null, block) ?: return last.get() ?: empty()
        last.set(value)
        return value
    }
}

/** Runs the ops sent here one after the other, in order; one that throws is logged and the next one runs. */
suspend fun ReceiveChannel<suspend () -> Unit>.runInOrder() {
    for (op in this) {
        try {
            op()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logWarn("Ops", "An op failed; the next one runs", e)
        }
    }
}
