package de.gebites.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class FormatTest {
    @Test
    fun km() {
        assertEquals("0.00", formatKm(0.0))
        assertEquals("1.23", formatKm(1234.5))
    }

    @Test
    fun duration() {
        assertEquals("0:59", formatDuration(59_000))
        assertEquals("12:04", formatDuration(724_000))
        assertEquals("1:02:03", formatDuration(3_723_000))
    }
}
