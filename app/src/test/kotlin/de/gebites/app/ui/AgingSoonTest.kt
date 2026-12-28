package de.gebites.app.ui

import de.gebites.app.account.Identity
import de.gebites.app.run.ClaimState
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.core.api.ClaimDto
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.score.Season
import de.gebites.core.story.AgingStep
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.locationtech.jts.geom.MultiPolygon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HOUR = 60 * 60_000L
private const val DAY = 24 * HOUR

class AgingSoonTest {
    private val start = Season(2026, 12).startMs

    /** Two squares of mine a day apart, and one of Bob's. */
    private val claims =
        state(
            claim(1, "p1", HOUR, place = 0),
            claim(2, "p2", 2 * HOUR, place = 1),
            claim(3, "p1", DAY, place = 2, sideM = 400.0),
        )

    /** Both of mine age within three days. */
    private val soon = start + 29 * DAY

    private fun state(vararg claims: ClaimDto) =
        ClaimState.of(
            World.replay(claims.toList(), emptyList(), CheckpointPolicy()),
            claims.toList(),
            emptyList(),
            emptySet(),
            1,
        )

    private fun claim(
        seq: Long,
        playerId: String,
        atMs: Long,
        place: Int,
        sideM: Double = 200.0,
    ) = claimOf(seq, squareLoop(50.1 + place * 0.1, sideM = sideM), playerId, acceptedAtMs = start + atMs)

    private fun of(
        quiet: Set<Long> = emptySet(),
        nowMs: Long = soon,
    ) = agingSoonOf(claims, "p1", quiet, nowMs)

    @Test
    fun myLandAboutToAgeComesWithItsShapeTheSoonestFirst() {
        val lands = of().lands
        assertEquals(listOf(4.0, 16.0), lands.map { (it.step.m2 / 10_000).let(Math::round).toDouble() })
        assertTrue(lands.none { it.land.isEmpty })
        assertEquals(listOf(100, 100), lands.map { it.percentNow })
        assertEquals(1, of().myKeys.size)
        assertEquals(AgingSoonUi(), of(nowMs = start + 5 * DAY))
        assertEquals(AgingSoonUi(), agingSoonOf(claims, null, emptySet(), soon))
    }

    @Test
    fun eachStepKnowsWhatTheLandEarnsUntilThen() {
        val land = of().lands.first().land
        val now = listOf(75, 50, 25, 10).map { AgingLandUi(AgingStep(1.0, it, 0), land).percentNow }
        assertEquals(listOf(100, 75, 50, 25), now)
    }

    @Test
    fun landLetAgeIsNotToldUntilItIsClaimedAgain() {
        val first = of().lands.first()
        val quiet = withQuiet(emptySet(), first.step, on = true, nowMs = soon)
        val then = of(quiet)
        assertEquals(listOf(true, false), then.lands.map { it.quiet })
        assertEquals(1, then.told.size)
        // Claimed again it ages from another minute
        val again =
            first.step.copy(
                fromMinutes =
                    first.step.fromMinutes
                        .map { it + 1 }
                        .toSet(),
            )
        assertFalse(quiet.containsAll(again.fromMinutes))
        // Told again, and forgotten once no step is left
        assertEquals(emptySet(), withQuiet(quiet, first.step, on = false, nowMs = soon))
        val other = of().lands.last().step
        val minutes = first.step.fromMinutes
        assertEquals(minutes + other.fromMinutes, withQuiet(quiet, other, on = true, nowMs = start + 119 * DAY))
        assertEquals(
            other.fromMinutes,
            withQuiet(quiet, other, on = true, nowMs = minutes.max() * MS_PER_MINUTE + 121 * DAY),
        )
    }

    @Test
    fun theCardFramesTheFirstLandToldOrTheOneTapped() =
        runBlocking {
            val reminders = AgingReminders()
            val log = MutableStateFlow(claims)
            val minutes = MutableStateFlow(soon)
            val aging =
                AgingSoonController(
                    log,
                    MutableStateFlow(Identity("http://localhost", "p1", "t", "Ann", 0)),
                    minutes,
                    reminders,
                    { soon },
                )

            suspend fun ui(match: (AgingSoonUi) -> Boolean) = withTimeout(10_000) { aging.ui.first(match) }
            val lands = ui { it.lands.size == 2 }.lands
            assertNull(ui { !it.open }.frame)
            aging.open()
            val first = assertNotNull(ui { it.open }.frame)
            assertEquals(first.bounds, roomAround(boundsIn(lands[0].land)))
            aging.show(lands[1])
            val second = assertNotNull(ui { it.frame?.key != first.key }.frame)
            assertEquals(second.bounds, roomAround(boundsIn(lands[1].land)))
            // Tapped again it frames anew
            aging.show(lands[1])
            assertEquals(second.bounds, ui { it.frame?.key != second.key }.frame?.bounds)
            // Let age, the card opens at the other one
            aging.letAge(lands[0], true)
            aging.open()
            assertEquals(second.bounds, ui { it.told.size == 1 }.frame?.bounds)
            // Off: no line, no edges, and the card is gone for good
            aging.toggleReminders()
            assertEquals(AgingSoonUi(on = false), ui { !it.on })
            aging.toggleReminders()
            assertFalse(ui { it.lands.size == 2 }.open)
        }

    @Test
    fun theOutlineFillsItsSquareInTheMiddle() {
        val ring = shapeRings(of().lands.first().land).single().toList()
        val (xs, ys) = ring.chunked(2).let { points -> points.map { it[0] } to points.map { it[1] } }
        assertTrue(xs.min() >= 0f && xs.max() <= 1.0001f && ys.min() >= 0f && ys.max() <= 1.0001f)
        assertEquals(1f, maxOf(xs.max() - xs.min(), ys.max() - ys.min()), 0.001f)
        assertEquals(1f, xs.min() + xs.max(), 0.001f)
        assertEquals(1f, ys.min() + ys.max(), 0.001f)
    }

    private fun boundsIn(land: MultiPolygon): List<Double> =
        land.envelopeInternal.let { listOf(it.minX, it.minY, it.maxX, it.maxY) }
}
