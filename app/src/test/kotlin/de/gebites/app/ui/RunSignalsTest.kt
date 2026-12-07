package de.gebites.app.ui

import de.gebites.app.run.RecordingState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RunSignalsTest {
    private val run = RecordingState.Recording("r", 0, emptyList(), 0.0)

    @Test
    fun aLoopClosedSaysWhatItAdded() {
        val one = run.copy(loopCount = 1, loopAreaM2 = 49_900.0)
        assertEquals(UiMessage.LoopClosed(49_900.0, 1), loopClosed(run, one))
        // Inside the first loop: no new land, no number
        val inside = one.copy(loopCount = 2, loopAreaM2 = 49_920.0)
        assertEquals(UiMessage.LoopClosed(0.0, 2), loopClosed(one, inside))
        // Nothing closed, another run, a run picked up after a restart, or stopped
        assertNull(loopClosed(one, one.copy(distanceM = 10.0)))
        assertNull(loopClosed(run.copy(id = "other"), one))
        assertNull(loopClosed(null, one))
        assertNull(loopClosed(RecordingState.Idle, one))
        assertNull(loopClosed(one, RecordingState.Idle))
    }

    @Test
    fun gpsLostAfterTenSecondsWithoutAFix() {
        val fixed = run.copy(lastFixAtMs = 1_000)
        assertNull(gpsLostForMs(run, 60_000))
        assertNull(gpsLostForMs(fixed, 11_000))
        assertEquals(10_001L, gpsLostForMs(fixed, 11_001))
        assertNull(gpsLostForMs(fixed.copy(pausedAtMs = 5), 60_000))
        assertNull(gpsLostForMs(fixed.copy(gpsOff = true), 60_000))
    }
}
