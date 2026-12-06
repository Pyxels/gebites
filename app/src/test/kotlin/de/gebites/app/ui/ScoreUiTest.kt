package de.gebites.app.ui

import de.gebites.core.score.Season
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
}
