package de.gebites.app.feedback

import de.gebites.core.api.ApiLimits
import de.gebites.core.api.FeedbackTrailLine

/**
 * What the trail can hold. Every field is a fixed word (a screen, a dialog, a state, a message's kind), never
 * anything typed and never a name.
 */
sealed interface TrailEvent {
    /** The app opened on [screen] (or the mode was switched on there). */
    data class Start(
        val screen: String,
    ) : TrailEvent

    data class ScreenChange(
        val from: String,
        val to: String,
    ) : TrailEvent

    /** A dialog [name] opened or closed. */
    data class Dialog(
        val name: String,
        val open: Boolean,
    ) : TrailEvent

    /** The run is now [state]: idle, recording or paused. */
    data class Run(
        val state: String,
    ) : TrailEvent

    /** The sync is now [state]: ok, offline or unauthorized. */
    data class Sync(
        val state: String,
    ) : TrailEvent

    /** A notice of [kind] showed. */
    data class Message(
        val kind: String,
    ) : TrailEvent

    /** The app came to the front, or went from it. */
    data class Shown(
        val shown: Boolean,
    ) : TrailEvent

    /** What happened to a feedback report: opened, cancelled, sent. */
    data class Feedback(
        val action: String,
    ) : TrailEvent
}

fun TrailEvent.line(): String =
    when (this) {
        is TrailEvent.Start -> "start: $screen"
        is TrailEvent.ScreenChange -> "screen: $from to $to"
        is TrailEvent.Dialog -> "dialog: $name ${if (open) "opened" else "closed"}"
        is TrailEvent.Run -> "run: $state"
        is TrailEvent.Sync -> "sync: $state"
        is TrailEvent.Message -> "message: $kind"
        is TrailEvent.Shown -> if (shown) "app shown" else "app hidden"
        is TrailEvent.Feedback -> "feedback: $action"
    }

/**
 * The last [ApiLimits.MAX_FEEDBACK_TRAIL] screen changes and actions, in memory only and lost with the process. It
 * records only while switched [on]; switching it off empties it. Nothing of it goes to the system log or a file, only
 * into a report the player sends.
 */
class FeedbackTrail(
    private val now: () -> Long,
) {
    private val lines = ArrayDeque<FeedbackTrailLine>()
    private var enabled = false

    @Synchronized
    fun record(event: TrailEvent) {
        if (!enabled) return
        lines.addLast(FeedbackTrailLine(now(), event.line()))
        while (lines.size > ApiLimits.MAX_FEEDBACK_TRAIL) lines.removeFirst()
    }

    @Synchronized
    fun on(enabled: Boolean) {
        this.enabled = enabled
        if (!enabled) lines.clear()
    }

    /** The lines kept, oldest first. */
    @Synchronized
    fun snapshot(): List<FeedbackTrailLine> = lines.toList()
}
