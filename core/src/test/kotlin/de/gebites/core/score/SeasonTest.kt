package de.gebites.core.score

import java.time.Instant
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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

    @Test
    fun finalFortyEightHoursAfterTheEnd() {
        val nov = Season(2026, 11)
        // Berlin midnight Dec 1 is 23:00Z on Nov 30; final at Berlin midnight Dec 3
        assertEquals(ms("2026-12-02T23:00:00Z"), nov.finalAtMs)
        assertEquals(nov.endMs + SEASON_GRACE_MS, nov.finalAtMs)
        assertFalse(nov.isProvisional(nov.endMs - 1))
        assertFalse(nov.isFinal(nov.endMs - 1))
        assertTrue(nov.isProvisional(nov.endMs))
        assertTrue(nov.isProvisional(nov.finalAtMs - 1))
        assertFalse(nov.isFinal(nov.finalAtMs - 1))
        assertTrue(nov.isFinal(nov.finalAtMs))
        assertFalse(nov.isProvisional(nov.finalAtMs))
        // Summer time: final at 22:00Z
        assertEquals(ms("2027-07-02T22:00:00Z"), Season(2027, 6).finalAtMs)
    }

    @Test
    fun claimsStayOpenUntilTheirSeasonIsFinal() {
        val lastMinute = ms("2026-11-30T22:59:00Z")
        val final = Season(2026, 11).finalAtMs
        assertTrue(Season.isOpenFor(lastMinute, lastMinute))
        assertTrue(Season.isOpenFor(lastMinute, final - 1))
        assertFalse(Season.isOpenFor(lastMinute, final))
        // A claim of the new month is open whatever happens to the last one
        assertTrue(Season.isOpenFor(ms("2026-11-30T23:00:00Z"), final + 1))
    }

    @Test
    fun finalAtAcrossTheYearLeapFebruaryAndOctober() {
        // December: Berlin midnight Jan 1 is 23:00Z on Dec 31, final 48 hours later
        assertEquals(ms("2027-01-02T23:00:00Z"), Season(2026, 12).finalAtMs)
        // Leap February 2028: ends with Feb 29 (Berlin midnight Mar 1 = 23:00Z Feb 29)
        assertEquals(ms("2028-02-29T23:00:00Z"), Season(2028, 2).endMs)
        assertEquals(ms("2028-03-02T23:00:00Z"), Season(2028, 2).finalAtMs)
        // October ends in winter time (the switch was on Oct 25): CET, an hour before UTC
        assertEquals(ms("2026-10-31T23:00:00Z"), Season(2026, 10).endMs)
        assertEquals(ms("2026-11-02T23:00:00Z"), Season(2026, 10).finalAtMs)
        assertTrue(Season(2026, 10).isProvisional(ms("2026-11-02T22:59:59.999Z")))
        assertTrue(Season(2026, 10).isFinal(ms("2026-11-02T23:00:00Z")))
    }
}
