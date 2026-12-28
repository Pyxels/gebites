package de.gebites.app.ui

import de.gebites.app.world.graphsOf
import de.gebites.app.world.scoresOf
import de.gebites.app.world.standingOf
import de.gebites.core.landmark.LANDMARK_HA
import de.gebites.core.landmark.LANDMARK_M2
import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.score.ShownBreakdown
import de.gebites.core.score.shownTenths
import de.gebites.core.story.historyStandings
import de.gebites.core.territory.TimelineEntry
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScoreUiTest {
    private fun owner(id: String) = OwnerUi(id, if (id == "me") null else id, 0, id == "me")

    /** The score as shown from what the server tells of [timeline] at [now]. */
    private fun scoreOf(
        timeline: List<TimelineEntry>,
        now: Long,
        ids: Set<String> = emptySet(),
    ) = buildScoreUi(
        scoresOf(timeline, now, ids + "me"),
        now,
        "me",
        ::owner,
        ids,
        graphs = graphsOf(timeline, now, ids, "me"),
    )

    @Test
    fun theLandColumnSaysHectaresAndLandmarks() {
        assertEquals(LandColumnUi("1,003", 20L), landColumn(1_003.2 * 10_000.0, LANDMARK_M2))
        assertEquals(LandColumnUi("12.5", null), landColumn(125_000.0, 0.0))
        // No land: "–" in the column, also under what would read "0.00 ha"
        assertEquals(LandColumnUi(null, null), landColumn(0.0, 0.0))
        assertEquals(LandColumnUi(null, null), landColumn(10.0, 0.0))
        assertEquals(LandColumnUi("200", 2 * LANDMARK_HA.toLong()), landColumn(2_000_000.0, 2 * LANDMARK_M2))
    }

    @Test
    fun emptyTimelineShowsMeWithZero() {
        val score = scoreOf(emptyList(), 1_796_000_000_000)
        assertEquals(
            listOf(StandingUi(1, owner("me"), 0, 0.0, breakdown = ShownBreakdown(0, 0, 0, 0, 0))),
            score.current.rows,
        )
        assertTrue(score.history.isEmpty())
    }

    @Test
    fun everyPlayerGetsARow() {
        val score = buildScoreUi(null, 1_796_000_000_000, "me", ::owner, setOf("a", "b"))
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

    private fun rowsAt(
        timeline: List<TimelineEntry>,
        t: Long,
        ids: Set<String> = emptySet(),
    ) = historyStandings(timeline, t, "me", ids).map { standingUi(standingOf(it), ::owner) }

    @Test
    fun historyRowsAreTheStandingsAsTheyWereThen() {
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
            // As the live standings then, without the players who had nothing yet
            val live = scoreOf(prefix, t, setOf("a", "b", "c")).current.rows
            assertEquals(
                live.filter { it.owner.id == "me" || it.pointsTenths > 0 || it.areaM2 > 0 },
                rowsAt(timeline, t, setOf("a", "b", "c")),
            )
        }
        // November's standings in November, though later claims exist; Bob (no land, no points yet) is left out, I am not
        val nov = rowsAt(timeline, t0 + 3 * day, setOf("a", "b"))
        assertEquals(listOf("a", "me"), nov.map { it.owner.id })
        val before = rowsAt(timeline, t0 - day, setOf("a", "b"))
        assertEquals(listOf("me"), before.map { it.owner.id })
        assertEquals(Season(2026, 11), Season.of(t0 + 3 * day))
        val dec = rowsAt(timeline, t0 + 16 * day)
        assertTrue(dec.first().pointsTenths > 0)
    }

    private val dec = Season(2026, 12)
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour

    @Test
    fun graphIsExactAtEveryClaimAndNow() {
        val start = dec.startMs
        val timeline =
            listOf(
                // Held since November: counts from the season start
                TimelineEntry(start - 3 * day, mapOf("a" to 20_000.0)),
                TimelineEntry(start + 2 * day + 30_000, mapOf("a" to 20_000.0, "me" to 10_000.0)),
                TimelineEntry(start + 5 * day + 7 * minute, mapOf("a" to 5_000.0, "b" to 40_000.0, "me" to 10_000.0)),
            )
        val now = start + 9 * day + 3 * hour + 42_000
        val graph = assertNotNull(scoreOf(timeline, now, setOf("a", "b", "c")).graph)
        // Start, the two claim minutes in the season, and the last scored minute
        assertEquals(
            listOf(start, start + 2 * day, start + 5 * day + 7 * minute, start + 9 * day + 3 * hour),
            graph.timesMs,
        )
        // Cleo has no points and is left out; I am never left out
        assertEquals(listOf("b", "a", "me"), graph.lines.map { it.owner.id })
        // At each sample the points are the standings then, to the minute
        for ((i, t) in graph.timesMs.withIndex()) {
            val standings = Scoring.standings(timeline, dec, t)
            for (line in graph.lines) {
                val exact = standings.rows.firstOrNull { it.playerId == line.owner.id }?.exactPoints ?: 0.0
                assertEquals(exact, line.values[i], 1e-9)
            }
        }
        // 2 ha for 2 days, and straight in between: 1 point after half a day
        assertEquals(4.0, graph.lines.first { it.owner.id == "a" }.values[1], 1e-9)
        assertEquals(1.0, graph.valuesAt(start + day / 2).first { it.first.id == "a" }.second, 1e-9)
        // Within a straight piece every minute is exact too
        val mid = start + 7 * day + 11 * minute
        val then = Scoring.standings(timeline, dec, mid)
        for ((owner, points) in graph.valuesAt(mid)) {
            assertEquals(then.rows.first { it.playerId == owner.id }.exactPoints, points, 1e-9)
        }
        // Most first
        assertEquals(listOf("b", "a", "me"), graph.valuesAt(now).map { it.first.id })
        // Days 1 to 10 so far, from midnight in Berlin
        assertEquals(10, graph.dayStartsMs.size)
        assertEquals(start, graph.dayStartsMs.first())
        assertEquals(Instant.parse("2026-12-09T23:00:00Z").toEpochMilli(), graph.dayStartsMs.last())
        assertTrue(graph.yTicks.last() >= graph.lines.maxOf { it.values.last() })
    }

    @Test
    fun graphMatchesTheShownScore() {
        val start = dec.startMs
        val timeline =
            listOf(
                TimelineEntry(start + hour, mapOf("me" to 12_345.0)),
                // A clock that went backwards counts from the claim before
                TimelineEntry(start + 50 * minute, mapOf("me" to 2_000.0, "a" to 70_000.0)),
                TimelineEntry(start + 3 * day, mapOf("me" to 90_000.0, "a" to 70_000.0)),
            )
        val now = start + 4 * day + 17 * minute
        val score = scoreOf(timeline, now, setOf("a", "b"))
        val graph = assertNotNull(score.graph)
        assertEquals(listOf(start, start + hour, start + 3 * day, start + 4 * day + 17 * minute), graph.timesMs)
        for (row in score.current.rows.filter { it.pointsTenths > 0 }) {
            val line = graph.lines.first { it.owner.id == row.owner.id }
            assertEquals(row.pointsTenths, shownTenths(line.values.last()))
        }
        assertEquals(setOf("me", "a"), graph.lines.map { it.owner.id }.toSet())
    }

    @Test
    fun theLandmarkBonusIsInTheScoreAndTheGraph() {
        val start = dec.startMs
        val land = mapOf("me" to 10_000.0, "a" to 30_000.0)
        val timeline =
            listOf(
                TimelineEntry(start + hour, land),
                // A landmark on my land is approved after a day
                TimelineEntry(start + day + hour, land, mapOf("me" to LANDMARK_M2)),
                // a takes it two days later (and some of my land with it)
                TimelineEntry(
                    start + 3 * day + hour,
                    mapOf("me" to 5_000.0, "a" to 35_000.0),
                    mapOf("a" to LANDMARK_M2),
                ),
            )
        val now = start + 4 * day + hour
        val score = scoreOf(timeline, now)
        val rows = score.current.rows.associateBy { it.owner.id }
        // Land: 1 ha for 3 days and 0.5 ha for 1 day; the bonus for 2 days
        assertEquals((3 + 0.5 + 2 * LANDMARK_HA).toLong() * 10, rows.getValue("me").pointsTenths)
        // a: 3 ha for 3 days, 3.5 ha for 1 day, the bonus for 1 day
        assertEquals((9 + 3.5 + LANDMARK_HA).toLong() * 10, rows.getValue("a").pointsTenths)
        // The land shown is land only
        assertEquals(5_000.0, rows.getValue("me").areaM2)
        // The graph bends at the approval and matches the standings at every sample
        val graph = assertNotNull(score.graph)
        assertEquals(listOf(start, start + hour, start + day + hour, start + 3 * day + hour, now), graph.timesMs)
        for ((i, t) in graph.timesMs.withIndex()) {
            val standings = Scoring.standings(timeline, dec, t)
            for (line in graph.lines) {
                val exact = standings.rows.firstOrNull { it.playerId == line.owner.id }?.exactPoints ?: 0.0
                assertEquals(exact, line.values[i], 1e-9)
            }
        }
        val me = graph.lines.first { it.owner.id == "me" }
        assertEquals(2.0 + 2 * LANDMARK_HA, me.values[3] - me.values[2], 1e-9)
        assertEquals(rows.getValue("me").pointsTenths, shownTenths(me.values.last()))
    }

    @Test
    fun theLandGraphStepsAtClaimsWithTheLandmarkBonus() {
        val start = dec.startMs
        val land = mapOf("me" to 10_000.0, "a" to 30_000.0)
        val timeline =
            listOf(
                TimelineEntry(start + hour, land),
                TimelineEntry(start + day + hour, land, mapOf("me" to LANDMARK_M2)),
                TimelineEntry(
                    start + 3 * day + hour,
                    mapOf("me" to 5_000.0, "a" to 35_000.0),
                    mapOf("a" to LANDMARK_M2),
                ),
                // c claims in the minute in progress: not counted yet, in the graph as in the rows
                TimelineEntry(
                    start + 4 * day + hour + 20_000,
                    mapOf("me" to 5_000.0, "a" to 35_000.0, "c" to 20_000.0),
                    mapOf("a" to LANDMARK_M2),
                ),
            )
        val now = start + 4 * day + hour + 30_000
        val score = scoreOf(timeline, now, setOf("a", "c"))
        val graph = assertNotNull(score.landGraph)
        assertEquals(GraphKind.LAND, graph.kind)
        assertTrue(graph.stepped)
        assertEquals(assertNotNull(score.graph).timesMs, graph.timesMs)
        val lines = graph.lines.associate { it.owner.id to it.values }
        // Each value holds from its time on, in ha, the landmark counted as LANDMARK_HA
        assertEquals(listOf(0.0, 1.0, 1.0 + LANDMARK_HA, 0.5, 0.5), lines.getValue("me"))
        assertEquals(listOf(0.0, 3.0, 3.0, 3.5 + LANDMARK_HA, 3.5 + LANDMARK_HA), lines.getValue("a"))
        // The end is the land of the last scored minute, as the rows show it: c is not on it yet
        assertFalse("c" in lines)
        for (row in score.current.rows.filter { it.owner.id in lines }) {
            assertEquals((row.areaM2 + row.bonusM2) / 10_000, lines.getValue(row.owner.id).last(), 1e-9)
        }
        val rows = score.current.rows.associateBy { it.owner.id }
        assertEquals(LANDMARK_M2, rows.getValue("a").bonusM2)
        assertEquals(0.0, rows.getValue("me").bonusM2)
        // No interpolation: the value until the next step
        assertEquals(1.0, graph.valuesAt(start + day).first { it.first.id == "me" }.second, 1e-9)
        assertEquals(1.0 + LANDMARK_HA, graph.valuesAt(start + day + hour).first { it.first.id == "me" }.second, 1e-9)
        assertEquals(listOf("a", "me"), graph.valuesAt(now).map { it.first.id })
        assertTrue(graph.yTicks.last() >= 3.5 + LANDMARK_HA)
    }

    @Test
    fun noGraphUntilTheServerSentThatOfTheSeasonShown() {
        val start = dec.startMs
        assertNull(scoreOf(emptyList(), start + 5 * day).graph)
        val held = listOf(TimelineEntry(start - day, mapOf("a" to 10_000.0)))
        val scores = scoresOf(held, start + 5 * day)
        assertNull(buildScoreUi(scores, start + 5 * day, "me", ::owner).graph)
        val november = graphsOf(held, start - hour, emptyList(), "me")
        assertNull(buildScoreUi(scores, start + 5 * day, "me", ::owner, graphs = november).graph)
        assertNotNull(scoreOf(held, start + 5 * day).graph)
    }

    @Test
    fun aMonthThatBeganSinceTheLastSyncStartsAtZeroAndTheOneBeforeIsPast() {
        val start = dec.startMs
        val held = listOf(TimelineEntry(start - 3 * day, mapOf("a" to 20_000.0, "me" to 10_000.0)))
        val told = scoresOf(held, start - hour, setOf("a", "me"))
        val score = buildScoreUi(told, start + hour, "me", ::owner)
        assertEquals(dec, score.current.season)
        assertEquals(listOf(1 to 0L, 1 to 0L), score.current.rows.map { it.rank to it.pointsTenths })
        assertEquals(
            20_000.0,
            score.current.rows
                .first { it.owner.id == "a" }
                .areaM2,
        )
        val november = score.history.first()
        assertEquals(Season(2026, 11), november.season)
        assertTrue(november.provisional)
        assertEquals(
            told.current.rows
                .first()
                .shownTenths,
            november.rows.first().pointsTenths,
        )
        // Final by the clock, but told before it ended: not called final until a sync brings the points it ended with
        val offline = buildScoreUi(told, Season(2026, 11).finalAtMs + hour, "me", ::owner).history.first()
        assertFalse(offline.final)
        // Nor provisional, which would count down to a time gone by
        assertFalse(offline.provisional)
        val synced = Season(2026, 11).finalAtMs + hour
        val final = buildScoreUi(scoresOf(held, synced, setOf("a", "me")), synced, "me", ::owner).history.first()
        assertTrue(final.final)
        assertFalse(final.provisional)
        // A phone's clock behind the server's shows the season the server told
        val early = buildScoreUi(scoresOf(held, start + hour, setOf("a")), start - hour, "me", ::owner)
        assertEquals(dec, early.current.season)
    }

    @Test
    fun labelsSpreadApart() {
        // Far enough apart: unmoved
        assertEquals(listOf(10f, 50f, 90f), spreadLabels(listOf(10f, 50f, 90f), 12f, 0f, 100f))
        // Two that collide move apart, the others stay
        assertEquals(listOf(50f, 62f, 10f), spreadLabels(listOf(50f, 52f, 10f), 12f, 0f, 100f))
        // At the bottom they push up instead of off the chart
        assertEquals(listOf(88f, 100f, 76f), spreadLabels(listOf(100f, 100f, 99f), 12f, 0f, 100f))
        // Never above the top while there is room
        assertEquals(listOf(0f, 12f), spreadLabels(listOf(-5f, 0f), 12f, 0f, 100f))
    }

    @Test
    fun aPlayerWithoutPointsHasNoRank() {
        val owner = OwnerUi("ann", "Ann", 0, false)
        assertFalse(StandingUi(4, owner, 0, 0.0).ranked)
        assertTrue(StandingUi(3, owner, 4, 1_000.0).ranked)
    }

    @Test
    fun aPastSeasonNamesWhoWasInItWithoutScoring() {
        val nov = Season(2026, 11)
        val names = mapOf("me" to null, "bob" to "Bob", "cat" to "Cat", "dan" to "Dan", "eve" to "Eve")
        val resolve = { id: String -> OwnerUi(id, names[id], 0, id == "me") }
        val joined = mapOf("dan" to nov.endMs, "eve" to nov.startMs)
        val rows = listOf(StandingUi(1, resolve("bob"), 1_200, 0.0), StandingUi(2, resolve("cat"), 0, 0.0))
        // Bob scored; Cat had a row without points; Dan joined after November; Eve before; me not known: in
        assertEquals(
            listOf("me", "cat", "eve"),
            notScoredIn(nov, rows, names.keys, { joined[it] }, resolve).map { it.id },
        )
    }
}
