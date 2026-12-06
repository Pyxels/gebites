package de.gebites.core.score

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SeasonTest {
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test
    fun ofCutsAtUtcMonthStart() {
        assertEquals(Season(2026, 12), Season.of(ms("2026-12-31T23:59:59.999Z")))
        assertEquals(Season(2027, 1), Season.of(ms("2027-01-01T00:00:00Z")))
    }

    @Test
    fun startAndEnd() {
        val dec = Season(2026, 12)
        assertEquals(ms("2026-12-01T00:00:00Z"), dec.startMs)
        assertEquals(ms("2027-01-01T00:00:00Z"), dec.endMs)
    }

    @Test
    fun nextAndPreviousAcrossTheYear() {
        assertEquals(Season(2027, 1), Season(2026, 12).next())
        assertEquals(Season(2026, 12), Season(2027, 1).previous())
        assertEquals(Season(2026, 6), Season(2026, 5).next())
    }

    @Test
    fun leapFebruary() {
        val feb = Season(2028, 2)
        assertEquals(29L * 86_400_000, feb.endMs - feb.startMs)
    }

    @Test
    fun keyValidationAndOrder() {
        assertEquals("2026-12", Season(2026, 12).key)
        assertEquals("2027-01", Season(2027, 1).key)
        assertFailsWith<IllegalArgumentException> { Season(2026, 0) }
        assertFailsWith<IllegalArgumentException> { Season(2026, 13) }
        assertTrue(Season(2026, 12) < Season(2027, 1))
        assertTrue(Season(2026, 2) < Season(2026, 11))
        assertEquals(0, Season(2026, 5).compareTo(Season(2026, 5)))
    }

    @Test
    fun parse() {
        assertEquals(Season(2026, 12), Season.parse("2026-12"))
        assertEquals(Season(2027, 1), Season.parse("2027-01"))
        listOf("2026-13", "2026-00", "2026-1", "26-12", "2026-12-01", "", "abcd-ef", "2026–12").forEach {
            assertEquals(null, Season.parse(it), it)
        }
    }
}
