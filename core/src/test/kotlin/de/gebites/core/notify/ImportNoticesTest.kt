package de.gebites.core.notify

import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.LocalProjection
import de.gebites.core.landmark.LandmarkPoint
import de.gebites.core.loop.LoopDetector
import de.gebites.core.pathLengthM
import de.gebites.core.score.Season
import de.gebites.core.story.ClaimState
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import de.gebites.core.territory.land
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MINUTE = 60_000L
private const val DAY = 24 * 60 * MINUTE

class ImportNoticesTest {
    private val p = LocalProjection(50.1, 8.6)

    /** A run along [corners] (metres east and north) at 1 Hz and 3 m per step. */
    private fun run(vararg corners: Pair<Double, Double>): RecordedRun {
        val metres =
            corners.toList().zipWithNext().flatMap { (a, b) ->
                val steps = (hypot(b.first - a.first, b.second - a.second) / 3).toInt()
                List(steps) { s ->
                    val f = s.toDouble() / steps
                    a.first + (b.first - a.first) * f to a.second + (b.second - a.second) * f
                }
            } + corners.last()
        val points = metres.mapIndexed { i, (x, y) -> TrackPoint(p.lat(y), p.lon(x), 1_000L * (i + 1)) }
        return RecordedRun("r", 0, 1_000L * points.size, pathLengthM(points), points)
    }

    /** A square of [sideM] that ends [gapM] short of its start. */
    private fun open(
        sideM: Double,
        gapM: Double,
    ) = run(0.0 to 0.0, sideM to 0.0, sideM to sideM, 0.0 to sideM, 0.0 to gapM)

    @Test
    fun aLoopLeftOpenNearItsStartIsTold() {
        val loop = assertNotNull(ImportNotices.openLoop(open(400.0, 140.0), Geo.EMPTY))
        assertEquals(140.0, loop.lineM, 3.0)
        assertEquals(160_000.0, loop.addedM2, 2_000.0)
        assertTrue(loop.toRunStart)
    }

    @Test
    fun nothingIsToldForAClosedLoopAFarEndOrLittleLand() {
        assertNull(ImportNotices.openLoop(open(400.0, 10.0), Geo.EMPTY))
        // Beyond 500 m, though a small part of the run
        assertNotNull(ImportNotices.openLoop(open(2_000.0, 480.0), Geo.EMPTY))
        assertNull(ImportNotices.openLoop(open(2_000.0, 520.0), Geo.EMPTY))
        // Half a square: the way back is more than a quarter of the run
        assertNull(ImportNotices.openLoop(run(0.0 to 0.0, 300.0 to 0.0, 300.0 to 300.0), Geo.EMPTY))
        // 0.8 ha
        assertNull(ImportNotices.openLoop(open(90.0, 60.0), Geo.EMPTY))
    }

    @Test
    fun aSmallLoopOnTheWayDoesNotHideTheMainOne() {
        val block = arrayOf(100.0 to 0.0, 100.0 to -100.0, 200.0 to -100.0, 200.0 to 0.0, 100.0 to 0.0)
        val withBlock =
            run(0.0 to 0.0, *block, 400.0 to 0.0, 400.0 to 400.0, 0.0 to 400.0, 0.0 to 100.0)
        val own = LoopDetector.claimGeometry(LoopDetector.detect(withBlock.points))
        assertEquals(10_000.0, Areas.m2(own), 1_000.0)
        assertNotNull(ImportNotices.openLoop(withBlock, own))
        // A run that claimed more than closing adds has its main loop
        assertNull(ImportNotices.openLoop(withBlock, GeoCodec.fromCoords(GeoCodec.toCoords(land(600.0, 5_000.0)))))
    }

    /** [metres] with the slow drift of a GPS, a few metres to each side. */
    private fun drifting(metres: List<Pair<Double, Double>>): RecordedRun {
        val random = Random(1)
        var drift = 0.0
        val points =
            metres.mapIndexed { i, (x, y) ->
                drift = drift * 0.95 + (random.nextDouble() - 0.5) * 3
                TrackPoint(p.lat(y + drift), p.lon(x), 1_000L * (i + 1))
            }
        return RecordedRun("r", 0, 1_000L * points.size, pathLengthM(points), points)
    }

    /** From [from] to [to] metres east, 3 m per step, [y] metres north. */
    private fun leg(
        from: Int,
        to: Int,
        y: Double,
    ) = (if (from < to) from..to step 3 else from downTo to step 3).map { it.toDouble() to y }

    @Test
    fun theStripBetweenTheWaysOutAndBackIsNoLoop() {
        for (apart in listOf(0.0, 4.0, 8.0, 12.0, 20.0)) {
            val run = drifting(leg(0, 4_000, 0.0) + leg(4_000, 150, apart))
            assertNull(ImportNotices.openLoop(run, Geo.EMPTY), "$apart m apart")
        }
        // Streets 100 m apart are a loop
        val block = drifting(leg(0, 4_000, 0.0) + leg(4_000, 150, 100.0))
        assertNotNull(ImportNotices.openLoop(block, Geo.EMPTY))
    }

    private val start = Season(2026, 11).startMs

    private fun claim(
        seq: Long,
        player: String,
        sideM: Double,
        xM: Double,
        atMs: Long,
    ) = ClaimDto(seq, player, "run-$seq", start + atMs, GeoCodec.toCoords(land(sideM, xM)))

    private fun state(
        claims: List<ClaimDto>,
        vararg landmarks: LandmarkPoint,
    ): ClaimState {
        val world = World.replay(claims, emptyList(), CheckpointPolicy(), landmarks.toList())
        return ClaimState.of(world, claims, emptyList(), landmarks.map { it.id }.toSet(), 1)
    }

    /** Bob leads Ann by a day of 1 ha; Ann then takes Cat's fresh 100 ha: 50 points at once. */
    private val steal =
        listOf(
            claim(1, "bob", 100.0, 0.0, 0),
            claim(2, "ann", 100.0, 1_000.0, DAY),
            claim(3, "cat", 1_000.0, 5_000.0, 10 * DAY),
            claim(4, "ann", 1_020.0, 4_990.0, 10 * DAY + 5 * MINUTE),
        )
    private val soon = start + 10 * DAY + 5 * MINUTE + 5_000

    private fun tower(approvedAt: Long = 0) =
        LandmarkPoint(
            "tower",
            GeoCodec.fromCoords(steal[2].coordinates).centroid.x,
            GeoCodec.fromCoords(steal[2].coordinates).centroid.y,
            start + approvedAt,
        )

    @Test
    fun theNewRankAndTheLandTakenAreTold() {
        val news = assertNotNull(ImportNotices.news(state(steal), 4, "ann", soon))
        assertEquals(1, news.rank)
        assertEquals("cat", news.taken?.playerId)
        assertEquals(1_000_000.0, assertNotNull(news.taken).m2, 10_000.0)
        // Her claim before took nothing and passed nobody
        assertEquals(RunNews(), ImportNotices.news(state(steal), 2, "ann", soon))
        assertNull(ImportNotices.news(state(steal), 99, "ann", soon))
    }

    @Test
    fun aLandmarkTakenComesBeforeTheLand() {
        val news = assertNotNull(ImportNotices.news(state(steal, tower()), 4, "ann", soon))
        assertEquals(RunNews(1, listOf("tower"), null), news)
        // Approved after the claim: the run did not take it
        val later = state(steal + claim(5, "bob", 100.0, 9_000.0, 11 * DAY), tower(10 * DAY + 6 * MINUTE))
        assertEquals(emptyList(), assertNotNull(ImportNotices.news(later, 4, "ann", soon + 2 * DAY)).landmarkIds)
        // Run around again: hers already
        val again = state(steal + claim(5, "ann", 1_020.0, 4_990.0, 11 * DAY), tower())
        assertEquals(emptyList(), assertNotNull(ImportNotices.news(again, 5, "ann", soon + DAY)).landmarkIds)
    }

    @Test
    fun whatALaterClaimTookBackIsNotTold() {
        val lost = state(steal + claim(5, "bob", 1_040.0, 4_980.0, 10 * DAY + 7 * MINUTE), tower())
        val news = assertNotNull(ImportNotices.news(lost, 4, "ann", soon + 5 * MINUTE))
        assertNull(news.rank)
        assertEquals(emptyList(), news.landmarkIds)
        assertEquals("cat", news.taken?.playerId)
    }
}
