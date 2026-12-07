package de.gebites.app.ui

import de.gebites.app.run.RecordingState

/**
 * No fix for longer than this while running: the Run screen says "GPS lost" with the age of the last fix, and the
 * run's notification says "GPS lost" (checked every few seconds, so it follows a little later).
 */
const val GPS_LOST_AFTER_MS = 10_000L

/** Below this the area a closed loop added reads 0.00 ha: "Loop closed" without a number. */
private const val LOOP_GAIN_MIN_M2 = 50.0

/**
 * The loop that closed between [before] and [after] of the same run: the area it added to the run's loops (0 when
 * it lay inside earlier ones, see [LOOP_GAIN_MIN_M2]); null when no loop closed, or [before] is another run or none
 * (a run picked up after a restart says nothing about loops closed earlier).
 */
fun loopClosed(
    before: RecordingState?,
    after: RecordingState,
): UiMessage.LoopClosed? {
    val old = before as? RecordingState.Recording ?: return null
    val new = after as? RecordingState.Recording ?: return null
    if (old.id != new.id || new.loopCount <= old.loopCount) return null
    val gained = new.loopAreaM2 - old.loopAreaM2
    return UiMessage.LoopClosed(if (gained < LOOP_GAIN_MIN_M2) 0.0 else gained, new.loopCount)
}

/**
 * How long ago the last fix came (in ms), when that is longer than [GPS_LOST_AFTER_MS] and the run is running. Null
 * while fixes come, before the first fix of this process ([RecordingState.Recording.lastFixAtMs] null; the Run
 * screen says "Waiting for GPS"), while paused, and while location is off (said on its own). [nowMs] is on the clock
 * of [RecordingState.Recording.lastFixAtMs] (`SystemClock.elapsedRealtime`).
 */
fun gpsLostForMs(
    run: RecordingState.Recording,
    nowMs: Long,
): Long? {
    val last = run.lastFixAtMs ?: return null
    if (run.paused || run.gpsOff) return null
    val age = nowMs - last
    return age.takeIf { it > GPS_LOST_AFTER_MS }
}
