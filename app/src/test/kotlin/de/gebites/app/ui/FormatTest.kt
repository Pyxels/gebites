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
    fun distance() {
        assertEquals("91 m", formatDistance(91.4))
        assertEquals("999 m", formatDistance(999.4))
        assertEquals("1.00 km", formatDistance(999.6))
        assertEquals("5.20 km", formatDistance(5_200.0))
    }

    @Test
    fun duration() {
        assertEquals("0:59", formatDuration(59_000))
        assertEquals("12:04", formatDuration(724_000))
        assertEquals("1:02:03", formatDuration(3_723_000))
    }

    @Test
    fun age() {
        val minute = 60_000L
        val hour = 60 * minute
        assertEquals("0 min", formatAge(-5))
        assertEquals("10 min", formatAge(10 * minute + 59_999))
        assertEquals("59 min", formatAge(hour - 1))
        assertEquals("1 h", formatAge(hour))
        assertEquals("14 h", formatAge(14 * hour + 59 * minute))
        assertEquals("47 h", formatAge(48 * hour - 1))
        assertEquals("2 d", formatAge(48 * hour))
        assertEquals("8 d", formatAge(8 * 24 * hour + 23 * hour))
    }

    @Test
    fun hectares() {
        // No land is "0", not "0.00"; a little land keeps its decimals
        assertEquals("0", formatHa(0.0))
        assertEquals("0", formatHa(49.0))
        assertEquals("0.01", formatHa(50.0))
        assertEquals("0.42", formatHa(4_200.0))
        assertEquals("9.99", formatHa(99_900.0))
        assertEquals("12.4", formatHa(124_000.0))
        assertEquals("186", formatHa(1_860_000.0))
        assertEquals("1,003", formatHa(10_030_000.0))
    }

    @Test
    fun points() {
        // Tenths: one decimal below 10 points, whole points from 10 on
        // No points at all: "0", no decimal (rule 5)
        assertEquals("0", formatPoints(0))
        assertEquals("0.1", formatPoints(1))
        assertEquals("0.3", formatPoints(3))
        assertEquals("9.9", formatPoints(99))
        assertEquals("10", formatPoints(100))
        assertEquals("1,284", formatPoints(12_840))
        assertEquals("0.3", formatPointsCompact(3))
        assertEquals("9,999", formatPointsCompact(99_990))
        // Whole up to 99,999, so the leader's points read like everyone else's
        assertEquals("22,562", formatPointsCompact(225_620))
        assertEquals("99,999", formatPointsCompact(999_990))
        assertEquals("100.0k", formatPointsCompact(1_000_000))
        assertEquals("123.4k", formatPointsCompact(1_234_560))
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
        assertEquals("Fri, Dec 4, 2026", formatDay(ms))
        assertEquals("18:02", formatClock(ms))
        assertEquals("Dec 4, 18:02", formatRunTime(ms, nowMs = ms))
        // Into the next year a date of the last 11 months needs no year; one older does
        val nextYear = ms + 40L * 86_400_000L
        assertEquals("Dec 4, 18:02", formatRunTime(ms, nowMs = nextYear))
        assertEquals("Dec 4", formatShortDay(ms, nowMs = nextYear))
        val yearLater = ms + 340L * 86_400_000L
        assertEquals("Dec 4, 2026, 18:02", formatRunTime(ms, nowMs = yearLater))
        assertEquals("Dec 4", formatShortDay(ms, nowMs = ms))
        assertEquals("Dec 4, 2026", formatShortDay(ms, nowMs = yearLater))
        // A day ahead, as an aging step, likewise
        assertEquals("Dec 4", formatShortDay(ms, nowMs = ms - 40L * 86_400_000L))
    }

    @Test
    fun runHeaderInOneLine() {
        val zone = ZoneId.of("Europe/Berlin")
        val start =
            LocalDateTime
                .of(2026, 12, 7, 13, 36)
                .atZone(zone)
                .toInstant()
                .toEpochMilli()
        val end = start + 11L * 60_000L
        assertEquals("Mon, Dec 7 · 13:36–13:47", formatRunHeader(start, end, nowMs = end, zone = zone))
        // More than 11 months back the year comes in
        val yearLater = start + 340L * 86_400_000L
        assertEquals("Mon, Dec 7, 2026 · 13:36–13:47", formatRunHeader(start, end, nowMs = yearLater, zone = zone))
    }

    @Test
    fun finalMomentsInGermanTime() {
        val berlin = ZoneId.of("Europe/Berlin")

        fun ms(text: String) =
            LocalDateTime
                .parse(text)
                .atZone(berlin)
                .toInstant()
                .toEpochMilli()
        // December 2026 is final at Sun, Jan 3, 00:00: the night of Saturday
        assertEquals("Sat night, midnight", formatFinalMoment(Season(2026, 12).finalAtMs))
        assertEquals("Sat night, midnight", formatFinalMoment(ms("2027-01-03T00:00")))
        // In summer time too (June 2027 is final at Sat, Jul 3, 00:00)
        assertEquals("Fri night, midnight", formatFinalMoment(Season(2027, 6).finalAtMs))
        assertEquals("Sun, Jan 3, 00:30", formatFinalMoment(ms("2027-01-03T00:30")))
        assertEquals("Jan 3", formatFinalDay(Season(2026, 12).finalAtMs))
    }

    @Test
    fun timeLeftInHoursOrMinutes() {
        val minute = 60_000L
        val hour = 60 * minute
        assertEquals(Countdown(33, hours = true), countdown(33 * hour))
        assertEquals(Countdown(33, hours = true), countdown(32 * hour + 31 * minute))
        assertEquals(Countdown(32, hours = true), countdown(32 * hour + 29 * minute))
        assertEquals(Countdown(1, hours = true), countdown(hour))
        assertEquals(Countdown(45, hours = false), countdown(44 * minute + 1))
        assertEquals(Countdown(1, hours = false), countdown(0))
        assertEquals("33 h", formatCountdown(countdown(33 * hour)))
        assertEquals("45 min", formatCountdown(countdown(45 * minute)))
    }

    @Test
    fun holdRanges() {
        val utc = ZoneId.of("UTC")

        fun ms(text: String) =
            LocalDateTime
                .parse(text)
                .atZone(utc)
                .toInstant()
                .toEpochMilli()
        val now = ms("2026-12-06T21:00")

        fun range(
            from: String,
            until: String?,
        ) = formatHoldRange(ms(from), until?.let(::ms), now, utc)
        assertEquals("Dec 6, 20:32 – 20:47", range("2026-12-06T20:32", "2026-12-06T20:47"))
        assertEquals("Nov 4 – Dec 4", range("2026-11-04T10:00", "2026-12-04T09:00"))
        assertEquals("Dec 6, 20:47", range("2026-12-06T20:47:05", "2026-12-06T20:47:40"))
        assertEquals("Dec 5, 23:50 – Dec 6, 00:10", range("2026-12-05T23:50", "2026-12-06T00:10"))
        assertEquals("Dec 28, 2025 – Jan 3, 2026", range("2025-12-28T10:00", "2026-01-03T10:00"))
        assertEquals("Mar 1, 2025 – Mar 9, 2025", range("2025-03-01T10:00", "2025-03-09T10:00"))
        assertEquals("since Dec 4", range("2026-12-04T10:00", null))
    }
}
