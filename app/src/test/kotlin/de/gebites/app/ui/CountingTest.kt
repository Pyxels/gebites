package de.gebites.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals

/** Points counting to their new value (Look > Motion), as on the web (web/src/count.test.ts). */
class CountingTest {
    @Test
    fun countsFromTheOldValueToTheNewOneEasingOut() {
        assertEquals(6_640L, countedAt(6_640, 6_650, 0.0))
        assertEquals(6_650L, countedAt(6_640, 6_650, 1.0))
        assertEquals(6_650L, countedAt(6_640, 6_650, 2.0))
        assertEquals(875L, countedAt(0, 1_000, 0.5))
    }

    @Test
    fun countsDownAsWell() {
        assertEquals(125L, countedAt(1_000, 0, 0.5))
        assertEquals(0L, countedAt(1_000, 0, 1.0))
    }
}
