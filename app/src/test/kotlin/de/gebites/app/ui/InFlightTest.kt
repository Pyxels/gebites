package de.gebites.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InFlightTest {
    @Test
    fun aSecondAnswerOfTheSameRequestIsIgnoredUntilTheFirstEnds() {
        val inFlight = InFlight()
        assertTrue(inFlight.begin("j1"))
        assertFalse(inFlight.begin("j1"))
        assertTrue(inFlight.begin("j2"))
        assertEquals(setOf("j1", "j2"), inFlight.ids.value)
        inFlight.end("j1")
        assertEquals(setOf("j2"), inFlight.ids.value)
        assertTrue(inFlight.begin("j1"))
    }
}
