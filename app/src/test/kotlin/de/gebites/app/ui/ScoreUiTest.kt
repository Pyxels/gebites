package de.gebites.app.ui

import de.gebites.core.score.Season
import de.gebites.core.territory.TimelineEntry
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScoreUiTest {
    private fun owner(id: String) = OwnerUi(id, if (id == "me") null else id, 0, id == "me")

    private fun row(
        rank: Int,
        id: String,
    ) = StandingUi(rank, owner(id), (10 - rank).toLong(), 0.0)

    @Test
    fun strip() {
        val meLast = listOf(row(1, "a"), row(2, "b"), row(3, "c"), row(4, "d"), row(5, "me"))
        assertEquals(listOf("a", "b", "me"), stripOf(meLast, "me").map { it.owner.id })
        assertEquals(5, stripOf(meLast, "me").last().rank)
        val meSecond = listOf(row(1, "a"), row(2, "me"), row(3, "c"), row(4, "d"))
        assertEquals(meSecond.take(3), stripOf(meSecond, "me"))
        val solo = listOf(row(1, "me"))
        assertEquals(solo, stripOf(solo, "me"))
        assertEquals(emptyList(), stripOf(emptyList(), "me"))
    }

    @Test
    fun emptyTimelineShowsMeWithZero() {
        val score = buildScoreUi(emptyList(), 1_796_000_000_000, "me", ::owner)
        assertEquals(listOf(StandingUi(1, owner("me"), 0, 0.0)), score.current.rows)
        assertEquals(score.current.rows, score.strip)
        assertTrue(score.history.isEmpty())
    }

    @Test
    fun everyPlayerGetsARow() {
        val score = buildScoreUi(emptyList(), 1_796_000_000_000, "me", ::owner, setOf("a", "b"))
        assertEquals(
            setOf("me", "a", "b"),
            score.current.rows
                .map { it.owner.id }
                .toSet(),
        )
        assertTrue(score.current.rows.all { it.pointsTenths == 0L && it.rank == 1 })
    }

    @Test
    fun daysLeftCountsCalendarDays() {
        val dec = Season(2026, 12)

        fun at(iso: String) = daysLeft(dec, Instant.parse(iso).toEpochMilli())
        assertEquals(25, at("2026-12-06T00:00:00Z"))
        // 23:59:59 in Berlin; an hour later it is Dec 7 there
        assertEquals(25, at("2026-12-06T22:59:59Z"))
        assertEquals(24, at("2026-12-06T23:00:00Z"))
        // 47 hours before the end is still two calendar days, not one
        assertEquals(2, at("2026-12-29T01:00:00Z"))
        assertEquals(1, at("2026-12-30T01:00:00Z"))
        assertEquals(0, at("2026-12-31T00:00:00Z"))
        assertEquals(0, at("2026-12-31T22:59:59Z"))
        // 00:30 on Dec 1 in Berlin is already December, with 30 days to go
        val early = Instant.parse("2026-11-30T23:30:00Z").toEpochMilli()
        assertEquals(dec, Season.of(early))
        assertEquals(30, daysLeft(Season.of(early), early))
        // Midnight in Berlin: the January season has begun
        assertEquals(Season(2027, 1), Season.of(Instant.parse("2026-12-31T23:00:00Z").toEpochMilli()))
    }

    @Test
    fun tickWaitsForTheNextMinute() {
        assertEquals(60_020, msUntilNextMinute(0))
        assertEquals(1_020, msUntilNextMinute(59_000))
    }

    @Test
    fun historyStripIsTheStripAsItWasThen() {
        val t0 = Instant.parse("2026-11-20T10:00:00Z").toEpochMilli()
        val day = 24 * 60 * 60_000L
        val timeline =
            listOf(
                TimelineEntry(t0, mapOf("a" to 40_000.0)),
                TimelineEntry(t0 + day, mapOf("a" to 40_000.0, "me" to 10_000.0)),
                TimelineEntry(t0 + 12 * day, mapOf("a" to 5_000.0, "b" to 80_000.0, "me" to 10_000.0)),
                TimelineEntry(t0 + 15 * day, mapOf("b" to 80_000.0, "me" to 60_000.0)),
            )
        for (t in listOf(t0 + 3 * day, t0 + 10 * day + 7, t0 + 13 * day, t0 + 16 * day)) {
            val prefix = timeline.filter { it.tMs <= t }
            // As the live strip then, without the players who had nothing yet
            val live = buildScoreUi(prefix, t, "me", ::owner, setOf("a", "b", "c")).strip
            assertEquals(
                live.filter { it.owner.id == "me" || it.pointsTenths > 0 || it.areaM2 > 0 },
                historyStrip(timeline, t, "me", ::owner, setOf("a", "b", "c")),
            )
        }
        // November's standings in November, though later claims exist; Bob (no land, no points yet) is left out, I am not
        val nov = historyStrip(timeline, t0 + 3 * day, "me", ::owner, setOf("a", "b"))
        assertEquals(listOf("a", "me"), nov.map { it.owner.id })
        val before = historyStrip(timeline, t0 - day, "me", ::owner, setOf("a", "b"))
        assertEquals(listOf("me"), before.map { it.owner.id })
        assertEquals(Season(2026, 11), Season.of(t0 + 3 * day))
        val dec = historyStrip(timeline, t0 + 16 * day, "me", ::owner)
        assertTrue(dec.first().pointsTenths > 0)
    }
}
