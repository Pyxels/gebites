package de.gebites.core.score

import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.territory.TimelineEntry
import de.gebites.core.territory.World
import de.gebites.core.territory.land
import java.time.Instant
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val HA = 10_000.0

class ScoringTest {
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    /** Epoch ms of a wall-clock time in German time, like "2026-12-15T00:00". */
    private fun berlin(local: String) =
        LocalDateTime
            .parse(local)
            .atZone(SEASON_ZONE)
            .toInstant()
            .toEpochMilli()

    private fun entry(
        iso: String,
        vararg areas: Pair<String, Double>,
    ) = TimelineEntry(ms(iso), mapOf(*areas))

    private val dec = Season(2026, 12)
    private val jan = Season(2027, 1)

    private fun points(
        timeline: List<TimelineEntry>,
        season: Season,
        now: String,
    ): Map<String, Long> = Scoring.standings(timeline, season, ms(now)).rows.associate { it.playerId to it.points }

    @Test
    fun emptyTimeline() {
        assertTrue(Scoring.standings(emptyList(), dec, ms("2026-12-06T00:00:00Z")).rows.isEmpty())
        val solo = Scoring.standings(emptyList(), dec, ms("2026-12-06T00:00:00Z"), setOf("me"))
        assertEquals(listOf(Standing("me", 1, 0, 0.0, 0.0)), solo.rows)
        assertTrue(Scoring.history(emptyList(), ms("2026-12-06T00:00:00Z")).isEmpty())
    }

    @Test
    fun tenHectaresGiveTenPointsADay() {
        val t = listOf(entry("2026-12-01T00:00:00Z", "a" to 10 * HA))
        assertEquals(mapOf("a" to 5L), points(t, dec, "2026-12-01T12:00:00Z"))
        assertEquals(mapOf("a" to 10L), points(t, dec, "2026-12-02T00:00:00Z"))
    }

    @Test
    fun wholeMinutesOnly() {
        val big = 1_440 * HA // 1 point per minute
        val t0 = listOf(entry("2026-12-01T00:00:00Z", "a" to big))
        assertEquals(mapOf(), points(t0, dec, "2026-12-01T00:00:59.999Z"))
        assertEquals(mapOf("a" to 1L), points(t0, dec, "2026-12-01T00:01:00Z"))
        val t30 = listOf(entry("2026-12-01T00:00:30Z", "a" to big))
        assertEquals(mapOf("a" to 1L), points(t30, dec, "2026-12-01T00:01:00Z"))
    }

    @Test
    fun integralAcrossTwoClaims() {
        val t =
            listOf(
                entry("2026-12-03T00:00:00Z", "a" to 10 * HA),
                entry("2026-12-04T00:00:00Z", "a" to 6 * HA, "b" to 4 * HA),
            )
        val s = Scoring.standings(t, dec, ms("2026-12-05T00:00:00Z"))
        assertEquals(listOf("a" to 16L, "b" to 4L), s.rows.map { it.playerId to it.points })
        assertEquals(16.0, s.rows[0].exactPoints, 1e-12)
        assertEquals(6 * HA, s.rows[0].areaM2)
        assertFalse(s.final)
        assertFalse(s.ended)
        assertFalse(s.provisional)
    }

    @Test
    fun seasonBoundary() {
        val big = 1_440 * HA
        val atJan = listOf(entry("2027-01-01T00:00:00Z", "a" to big))
        assertEquals(mapOf(), points(atJan, dec, "2027-01-01T00:10:00Z"))
        assertEquals(mapOf("a" to 10L), points(atJan, jan, "2027-01-01T00:10:00Z"))
        // 23:59 on New Year's Eve in Berlin
        val lastMinute = listOf(entry("2026-12-31T22:59:00Z", "a" to big))
        assertEquals(mapOf("a" to 1L), points(lastMinute, dec, "2027-01-05T00:00:00Z"))
    }

    @Test
    fun resetKeepsLand() {
        val t = listOf(TimelineEntry(berlin("2026-12-15T00:00"), mapOf("a" to 10 * HA)))
        val janS = Scoring.standings(t, jan, ms("2027-01-02T00:00:00Z"))
        assertEquals(10L, janS.rows.single().points)
        val decS = Scoring.standings(t, dec, ms("2027-01-02T00:00:00Z"))
        assertEquals(170L, decS.rows.single().points)
        // Ended on Jan 1 (Berlin), final 48 hours later: provisional until then, the points as they will stay
        assertTrue(decS.ended)
        assertFalse(decS.final)
        assertTrue(decS.provisional)
        val later = Scoring.standings(t, dec, ms("2027-02-10T00:00:00Z"))
        assertEquals(decS.rows, later.rows)
        assertTrue(later.final)
        assertFalse(later.provisional)
        assertEquals(listOf(jan, dec), Scoring.history(t, ms("2027-02-10T00:00:00Z")).map { it.season })
    }

    @Test
    fun lostAllLandKeepsPoints() {
        val t =
            listOf(
                entry("2026-12-01T00:00:00Z", "a" to 10 * HA),
                entry("2026-12-02T00:00:00Z", "a" to 0.0, "b" to 10 * HA),
            )
        val s = Scoring.standings(t, dec, ms("2026-12-04T00:00:00Z"))
        assertEquals(listOf("b" to 20L, "a" to 10L), s.rows.map { it.playerId to it.points })
        assertEquals(listOf(1, 2), s.rows.map { it.rank })
        assertEquals(0.0, s.rows[1].areaM2)
    }

    @Test
    fun tiesShareTheShownRank() {
        // At now = 1 day: a 5.5, b 5.2, c 5.2 (exact equal, id order), d 3. Below 10 points one decimal shows
        val t =
            listOf(
                entry("2026-12-01T00:00:00Z", "a" to 5.5 * HA, "b" to 5.2 * HA, "c" to 5.2 * HA, "d" to 3 * HA),
            )
        val s = Scoring.standings(t, dec, ms("2026-12-02T00:00:00Z"))
        assertEquals(listOf("a", "b", "c", "d"), s.rows.map { it.playerId })
        assertEquals(listOf(5L, 5L, 5L, 3L), s.rows.map { it.points })
        assertEquals(listOf(55L, 52L, 52L, 30L), s.rows.map { it.shownTenths })
        assertEquals(listOf(1, 2, 2, 4), s.rows.map { it.rank })
        // From 10 points on whole points show, so 15.5 and 15.2 tie
        val big =
            Scoring.standings(
                listOf(entry("2026-12-01T00:00:00Z", "a" to 15.5 * HA, "b" to 15.2 * HA)),
                dec,
                ms("2026-12-02T00:00:00Z"),
            )
        assertEquals(listOf(150L, 150L), big.rows.map { it.shownTenths })
        assertEquals(listOf(1, 1), big.rows.map { it.rank })
        val two =
            Scoring.standings(
                listOf(entry("2026-12-01T00:00:00Z", "x" to 2 * HA, "y" to 2 * HA, "z" to HA)),
                dec,
                ms("2026-12-02T00:00:00Z"),
            )
        assertEquals(listOf(1, 1, 3), two.rows.map { it.rank })
    }

    @Test
    fun nowBeforeSeasonAndClaimsAfterNow() {
        val t = listOf(entry("2026-12-01T00:00:00Z", "a" to 10 * HA))
        val early = Scoring.standings(t, jan, ms("2026-12-20T00:00:00Z"), setOf("a"))
        assertEquals(listOf(Standing("a", 1, 0, 0.0, 0.0)), early.rows)
        val future = listOf(entry("2026-12-10T00:00:00Z", "a" to 10 * HA))
        assertEquals(mapOf(), points(future, dec, "2026-12-05T00:00:00Z"))
        // A clock that went backwards: the second claim counts from the first one's minute, never negative
        val skew =
            listOf(
                entry("2026-12-02T00:00:00Z", "a" to 10 * HA),
                entry("2026-12-01T00:00:00Z", "a" to 20 * HA),
            )
        assertEquals(mapOf("a" to 20L), points(skew, dec, "2026-12-03T00:00:00Z"))
    }

    @Test
    fun historyRange() {
        val t = listOf(TimelineEntry(berlin("2026-10-20T00:00"), mapOf("a" to HA)))
        val h = Scoring.history(t, ms("2026-12-06T00:00:00Z"))
        assertEquals(listOf(Season(2026, 11), Season(2026, 10)), h.map { it.season })
        assertTrue(h.all { it.final })
        assertEquals(30L, h[0].rows.single().points)
        assertEquals(12L, h[1].rows.single().points)
        val atStart = Scoring.history(t, ms("2026-12-01T00:00:00Z"))
        assertEquals(Season(2026, 11), atStart.first().season)
        assertTrue(atStart.first().provisional)
        assertTrue(atStart[1].final)
    }

    @Test
    fun areaIsLandAtSeasonEndOrNow() {
        val t =
            listOf(
                entry("2026-12-10T00:00:00Z", "a" to HA),
                entry("2027-01-03T00:00:00Z", "a" to 3 * HA),
            )
        val now = ms("2027-01-05T00:00:00Z")
        assertEquals(
            HA,
            Scoring
                .standings(t, dec, now)
                .rows
                .single()
                .areaM2,
        )
        assertEquals(
            3 * HA,
            Scoring
                .standings(t, jan, now)
                .rows
                .single()
                .areaM2,
        )
    }

    @Test
    fun theBonusHeldIsTheLastScoredMinutes() {
        val t =
            listOf(
                TimelineEntry(ms("2026-12-10T00:00:00Z"), mapOf("a" to HA), mapOf("a" to 20 * HA)),
                // The minute in progress does not count yet
                TimelineEntry(ms("2026-12-11T00:00:10Z"), mapOf("a" to HA)),
            )
        val row = Scoring.standings(t, dec, ms("2026-12-11T00:00:30Z")).rows.single()
        assertEquals(HA, row.areaM2)
        assertEquals(20 * HA, row.bonusM2)
        assertEquals(
            0.0,
            Scoring
                .standings(t, dec, ms("2026-12-11T00:01:00Z"))
                .rows
                .single()
                .bonusM2,
        )
    }

    @Test
    fun glueThroughWorldReplay() {
        val t1 = ms("2026-12-01T08:00:00Z")
        val t2 = ms("2026-12-02T17:30:00Z")
        val now = ms("2026-12-04T00:00:00Z")
        val w =
            World.replay(
                listOf(
                    ClaimDto(1, "a", "r1", t1, GeoCodec.toCoords(land(300.0))),
                    ClaimDto(2, "b", "r2", t2, GeoCodec.toCoords(land(300.0, 150.0))),
                ),
            )
        val (e1, e2) = w.timeline
        val min1 = (t2 - t1) / MS_PER_MINUTE
        val min2 = (now - t2) / MS_PER_MINUTE
        val expectA = (e1.areas.getValue("a") * min1 + e2.areas.getValue("a") * min2) / M2_MINUTES_PER_POINT
        // b took half of a's land: the steal bonus (rule 32)
        val stolen = e2.stealM2.getValue("b")
        assertEquals(e1.areas.getValue("a") - e2.areas.getValue("a"), stolen, 1.0)
        val expectB = e2.areas.getValue("b") * min2 / M2_MINUTES_PER_POINT + StealBonus.points(stolen)
        val rows = Scoring.standings(w.timeline, dec, now).rows.associateBy { it.playerId }
        assertEquals(expectA, rows.getValue("a").exactPoints, expectA * 1e-9)
        assertEquals(expectB, rows.getValue("b").exactPoints, expectB * 1e-9)
        assertTrue(expectA > 0 && expectB > 0)
        assertTrue(e2.areas.getValue("a") < e1.areas.getValue("a"))
    }

    @Test
    fun coOwnersScoreTheSharedLandFully() {
        val t1 = ms("2026-12-01T08:00:00Z")
        val now = ms("2026-12-03T08:00:00Z")
        val w =
            World.replay(
                listOf(
                    ClaimDto(1, "a", "r1", t1, GeoCodec.toCoords(land(300.0))),
                    ClaimDto(2, "b", "r2", t1 + 1_000, GeoCodec.toCoords(land(300.0)), jointWith = 1),
                ),
            )
        val rows = Scoring.standings(w.timeline, dec, now).rows.associateBy { it.playerId }
        assertEquals(rows.getValue("a").points, rows.getValue("b").points)
        assertEquals(rows.getValue("a").areaM2, rows.getValue("b").areaM2)
        assertTrue(rows.getValue("a").points > 0)
    }
}
