package de.gebites.app.ui

import de.gebites.core.score.Season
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

    @Test
    fun hectares() {
        assertEquals("0.00", formatHa(0.0))
        assertEquals("0.42", formatHa(4_200.0))
        assertEquals("9.99", formatHa(99_900.0))
        assertEquals("12.4", formatHa(124_000.0))
        assertEquals("186", formatHa(1_860_000.0))
    }

    @Test
    fun points() {
        assertEquals("0", formatPoints(0))
        assertEquals("1,284", formatPoints(1284))
        assertEquals("9,999", formatPointsCompact(9_999))
        assertEquals("12.3k", formatPointsCompact(12_345))
        assertEquals("999.9k", formatPointsCompact(999_999))
        assertEquals("1.2M", formatPointsCompact(1_250_000))
    }

    @Test
    fun seasons() {
        assertEquals("December", formatMonth(Season(2026, 12)))
        assertEquals("December 2026", formatSeason(Season(2026, 12)))
    }

    @Test
    fun hex() {
        assertEquals("#1E40AF", argbToHex(0xFF1E40AFL))
    }

    @Test
    fun names() {
        val and = { a: String, b: String -> "$a and $b" }
        assertEquals("", joinNames(emptyList(), and))
        assertEquals("Ann", joinNames(listOf("Ann"), and))
        assertEquals("Ann and Bob", joinNames(listOf("Ann", "Bob"), and))
        assertEquals("Ann, Bob and Cat", joinNames(listOf("Ann", "Bob", "Cat"), and))
    }
}
