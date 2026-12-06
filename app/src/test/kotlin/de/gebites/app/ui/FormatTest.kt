package de.gebites.app.ui

import de.gebites.core.score.Season
import java.time.LocalDateTime
import java.time.ZoneId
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
        // Tenths: one decimal below 10 points, whole points from 10 on
        assertEquals("0.0", formatPoints(0))
        assertEquals("0.3", formatPoints(3))
        assertEquals("9.9", formatPoints(99))
        assertEquals("10", formatPoints(100))
        assertEquals("1,284", formatPoints(12_840))
        assertEquals("0.3", formatPointsCompact(3))
        assertEquals("9,999", formatPointsCompact(99_990))
        assertEquals("12.3k", formatPointsCompact(123_450))
        assertEquals("999.9k", formatPointsCompact(9_999_990))
        assertEquals("1.2M", formatPointsCompact(12_500_000))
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

    @Test
    fun paceDayAndClock() {
        assertEquals("5:32 /km", formatPace(332_000))
        assertEquals("5:32 /km", formatPace(331_600))
        assertEquals("12:05 /km", formatPace(725_000))
        val ms =
            LocalDateTime
                .of(2026, 12, 4, 18, 2)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        assertEquals("Fri 4 Dec 2026", formatDay(ms))
        assertEquals("18:02", formatClock(ms))
    }
}
