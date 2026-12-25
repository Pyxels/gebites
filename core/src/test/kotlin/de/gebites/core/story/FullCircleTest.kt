package de.gebites.core.story

import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.score.Season
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import de.gebites.core.territory.land
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The award Full circle (rules 42 to 44): how round a player's runs were. */
class FullCircleTest {
    private val nov = Season(2026, 11)

    /** The land of a square loop [sideM] wide, run as [run]. */
    private fun claim(
        seq: Long,
        player: String,
        sideM: Double,
        xM: Double,
        run: String = "run-$seq",
        closing: Boolean = false,
        retracted: Boolean = false,
    ) = ClaimDto(
        seq,
        player,
        run,
        nov.startMs + seq,
        GeoCodec.toCoords(land(sideM, xM)),
        closing = closing,
        retracted = retracted,
    )

    private fun award(
        claims: List<ClaimDto>,
        runs: List<RunLength>,
        me: String = "ann",
    ): Award? {
        val world = World.replay(claims, emptyList(), CheckpointPolicy(), emptyList())
        val state = ClaimState.of(world, claims, emptyList(), emptySet(), 1)
        return assertNotNull(seasonRecap(state, nov, me, nov.finalAtMs, runs)).awards.awards.firstOrNull {
            it.kind == AwardKind.CIRCLE
        }
    }

    @Test
    fun aSquareIsWorthThreeQuartersOfItsCircleAndMore() {
        // 2.5 km a side: 10 km around, pi / 4 of the circle as long
        val a = assertNotNull(award(listOf(claim(1, "ann", 2_500.0, 0.0)), listOf(RunLength("run-1", "ann", 10_000.0))))
        assertEquals(listOf(listOf("ann")), a.winners)
        assertEquals(78.5, a.value, 0.31)
        // One decimal, as it shows
        assertEquals(a.value, Math.round(a.value * 10) / 10.0)
        val mine = assertNotNull(a.circles)
        assertEquals(6_250_000.0, mine.claimedM2, 20_000.0)
        assertEquals(7_957_747.0, mine.circleM2, 1.0)
    }

    @Test
    fun everyRunCountsByItsDistanceAlsoOneWithoutALoop() {
        val claims = listOf(claim(1, "ann", 2_500.0, 0.0), claim(2, "bob", 2_500.0, 5_000.0))
        val runs =
            listOf(
                RunLength("run-1", "ann", 10_000.0),
                RunLength("run-2", "bob", 10_000.0),
                // Out and back: nothing, and it counts a quarter of the way
                RunLength("run-3", "bob", 2_500.0),
            )
        val a = assertNotNull(award(claims, runs, "bob"))
        assertEquals(listOf(listOf("ann")), a.winners)
        val bobs = assertNotNull(a.ranking.mine)
        assertEquals(2, bobs.rank)
        assertEquals(a.value * 0.8, bobs.value, 0.1)
        // As shown: the gap is what lies between the two numbers
        assertEquals(a.value - bobs.value, assertNotNull(a.ranking.gap), 1e-9)
    }

    @Test
    fun itTakesTenKilometresAndALoop() {
        val claims =
            listOf(claim(1, "ann", 2_400.0, 0.0), claim(2, "bob", 2_000.0, 5_000.0), claim(3, "cleo", 100.0, 9_000.0))
        val runs =
            listOf(
                RunLength("run-1", "ann", 9_999.0),
                RunLength("run-2", "bob", 12_000.0),
                // 1 ha on 30 km: 0.01 %, which shows as nothing
                RunLength("run-3", "cleo", 30_000.0),
                RunLength("run-4", "dan", 30_000.0),
            )
        val a = assertNotNull(award(claims, runs))
        assertEquals(1, a.ranking.reached)
        assertEquals(listOf(listOf("bob")), a.winners)
        assertNull(a.ranking.mine)
        // She hears what circles would have got her all the same
        assertEquals(5_760_000.0, assertNotNull(a.circles).claimedM2, 20_000.0)
        assertNull(assertNotNull(award(claims, runs, "eve")).circles)
        // Without anybody there is no award, nor without the lengths of the runs
        assertNull(award(claims, runs.filter { it.playerId == "ann" }))
        assertNull(award(claims, emptyList()))
    }

    @Test
    fun aLoopClosedByHandCountsWithItsRunAndADeletedOneNot() {
        val runs = listOf(RunLength("a", "ann", 10_000.0))
        val own = claim(1, "ann", 1_000.0, 0.0, "a")
        val closed = award(listOf(own, claim(2, "ann", 1_000.0, 1_000.0, "a", closing = true)), runs)
        assertEquals(2 * assertNotNull(award(listOf(own), runs)).value, assertNotNull(closed).value, 0.11)
        assertEquals(2, assertNotNull(closed.sketch).shapes.size)
        assertNull(award(listOf(claim(1, "ann", 1_000.0, 0.0, "a", retracted = true)), runs))
    }

    @Test
    fun noRunIsRounderThanACircle() {
        // More land than its distance can hold, as a claim that also filled gaps beside older land
        val a = assertNotNull(award(listOf(claim(1, "ann", 4_000.0, 0.0)), listOf(RunLength("run-1", "ann", 10_000.0))))
        assertEquals(100.0, a.value)
        assertEquals(assertNotNull(a.circles).circleM2, a.circles?.claimedM2)
    }

    @Test
    fun theWinnersRunThatCountsMostIsDrawnInItsCircle() {
        val claims = listOf(claim(1, "ann", 500.0, 0.0), claim(2, "ann", 2_500.0, 3_000.0))
        val runs = listOf(RunLength("run-1", "ann", 2_000.0), RunLength("run-2", "ann", 10_000.0))
        val sketch = assertNotNull(assertNotNull(award(claims, runs)).sketch)
        val circle = assertNotNull(sketch.circle)
        // It fills the picture but for the room around it
        assertEquals(SKETCH_SIZE, sketch.width)
        assertEquals(SKETCH_SIZE * 0.45, circle.r.toDouble(), 2.0)
        assertTrue(abs(circle.x - sketch.width / 2) <= 1 && abs(circle.y - sketch.height / 2) <= 1)
        // The square's corners reach out of it: 1,768 m from the middle, the circle 1,592 m
        val ring =
            sketch.shapes
                .single()
                .rings
                .single()
        val far = ring.chunked(2).maxOf { (x, y) -> hypot((x - circle.x).toDouble(), (y - circle.y).toDouble()) }
        assertEquals(1_768.0 / 1_592.0, far / circle.r, 0.02)
    }
}
