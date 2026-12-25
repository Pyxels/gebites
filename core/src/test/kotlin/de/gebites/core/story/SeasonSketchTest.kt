package de.gebites.core.story

import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.score.Season
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import de.gebites.core.territory.land
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The month in one picture, as the recap's story opens. */
class SeasonSketchTest {
    private val nov = Season(2026, 11)

    private fun claim(
        seq: Long,
        player: String,
        sideM: Double,
        xM: Double,
        yM: Double = 0.0,
        run: String = "run-$seq",
        atMs: Long = nov.startMs + seq,
        retracted: Boolean = false,
    ) = ClaimDto(seq, player, run, atMs, GeoCodec.toCoords(land(sideM, xM, yM)), retracted = retracted)

    private fun opening(vararg claims: ClaimDto): SeasonOpening? {
        val list = claims.toList()
        return seasonOpening(
            ClaimState.of(
                World.replay(list, emptyList(), CheckpointPolicy(), emptyList()),
                list,
                emptyList(),
                emptySet(),
                1,
            ),
            nov,
        )
    }

    private fun widthOf(shape: SketchShape): Int {
        val xs = shape.rings.first().filterIndexed { i, _ -> i % 2 == 0 }
        return xs.max() - xs.min()
    }

    @Test
    fun aRunFarAwayDoesNotShrinkTheRest() {
        val home = (1L..5L).map { claim(it, if (it % 2 == 0L) "ann" else "bob", 300.0, it * 400.0) }
        // On vacation 300 km away, two runs, one of them larger than all at home
        val away = arrayOf(claim(6, "ann", 3_000.0, 300_000.0), claim(7, "ann", 300.0, 300_000.0, 5_000.0))
        val o = assertNotNull(opening(*home.toTypedArray(), *away))
        assertEquals(listOf(7, 2, 2), listOf(o.runs, o.players, o.elsewhere))
        assertEquals(listOf("bob", "ann", "bob", "ann", "bob"), o.sketch.shapes.map { it.playerId })
        // Each claim still reads
        assertTrue(o.sketch.shapes.all { widthOf(it) > SKETCH_SIZE / 10 })
        assertEquals(SKETCH_SIZE, o.sketch.width)
        assertTrue(o.sketch.height < SKETCH_SIZE)
    }

    @Test
    fun aRunPartlyInThePictureIsNotElsewhere() {
        val o =
            assertNotNull(
                opening(
                    claim(1, "ann", 300.0, 0.0),
                    claim(2, "bob", 300.0, 500.0, run = "two"),
                    claim(3, "bob", 300.0, 90_000.0, run = "two"),
                ),
            )
        assertEquals(listOf(2, 0), listOf(o.runs, o.elsewhere))
        assertEquals(2, o.sketch.shapes.size)
    }

    @Test
    fun onlyClaimsOfTheMonthThatCountShow() {
        assertNull(opening())
        assertNull(
            opening(claim(1, "ann", 300.0, 0.0, retracted = true), claim(2, "bob", 300.0, 0.0, atMs = nov.endMs)),
        )
        val o = assertNotNull(opening(claim(1, "ann", 200.0, 0.0), claim(2, "bob", 200.0, 0.0, atMs = nov.endMs)))
        assertEquals(
            "ann",
            o.sketch.shapes
                .single()
                .playerId,
        )
        assertEquals(40_000.0, o.claimedM2, 400.0)
    }

    @Test
    fun holesStayOpenAndPointsHardlyApartAreLeftOut() {
        val ring = land(400.0, 0.0).difference(land(200.0, 100.0, 100.0))
        val dto = ClaimDto(1, "ann", "r", nov.startMs, GeoCodec.toCoords(Geo.clean(ring)))
        val shape = assertNotNull(claimSketch(dto)).shapes.single()
        assertEquals(2, shape.rings.size)
        // A square: four corners, and the point that closes it left out
        assertTrue(shape.rings.all { it.size == 8 }, shape.rings.toString())
    }
}
