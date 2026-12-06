package de.gebites.core.score

import java.time.Instant
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SeasonTest {
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test
    fun ofCutsAtBerlinMidnight() {
        assertEquals(Season(2026, 12), Season.of(ms("2026-11-30T23:30:00Z")))
        assertEquals(Season(2026, 11), Season.of(ms("2026-11-30T22:59:59.999Z")))
        assertEquals(Season(2027, 1), Season.of(ms("2026-12-31T23:00:00Z")))
        assertEquals(Season(2026, 12), Season.of(ms("2026-12-31T22:59:59.999Z")))
    }

    @Test
    fun startAndEnd() {
        val dec = Season(2026, 12)
        assertEquals(ms("2026-11-30T23:00:00Z"), dec.startMs)
        assertEquals(ms("2026-12-31T23:00:00Z"), dec.endMs)
        // Summer time: midnight is 22:00 UTC
        assertEquals(ms("2027-06-30T22:00:00Z"), Season(2027, 7).startMs)
    }

    @Test
    fun dstMonths() {
        val mar = Season(2027, 3)
        assertEquals(31L * 86_400_000 - 3_600_000, mar.endMs - mar.startMs)
        assertEquals(ms("2027-03-31T22:00:00Z"), Season(2027, 4).startMs)
        val oct = Season(2026, 10)
        assertEquals(31L * 86_400_000 + 3_600_000, oct.endMs - oct.startMs)
        assertEquals(ms("2026-10-31T23:00:00Z"), Season(2026, 11).startMs)
    }

    @Test
    fun startsAreWholeMinutesOneOrTwoHoursBeforeUtc() {
        for (year in 2020..2040) {
            for (month in 1..12) {
                val start = Season(year, month).startMs
                assertEquals(0L, start % MS_PER_MINUTE, "$year-$month")
                val utcMidnight = ms(String.format(Locale.ROOT, "%04d-%02d-01T00:00:00Z", year, month))
                assertTrue(utcMidnight - start in setOf(3_600_000L, 7_200_000L), "$year-$month")
            }
        }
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
