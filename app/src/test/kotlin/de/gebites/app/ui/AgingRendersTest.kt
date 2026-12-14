package de.gebites.app.ui

import de.gebites.app.run.claimOf
import de.gebites.core.score.AGING_AND_BONUSES_FROM_MS
import de.gebites.core.score.Aging
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.territory.Territory
import de.gebites.core.territory.World
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The live land drawn again when a piece of it steps down (rule 30), with a clock the test moves. */
class AgingRendersTest {
    private val start = AGING_AND_BONUSES_FROM_MS
    private val step = Aging.STEP_MINUTES * MS_PER_MINUTE
    private val hour = 60 * MS_PER_MINUTE

    private class Stop : RuntimeException()

    /** The times drawn and the waits asked for over [waits] waits from [from]; [moved] may set the clock after each. */
    private fun run(
        territory: Territory,
        from: Long,
        waits: Int,
        moved: (Int, Long) -> Long = { _, now -> now },
    ): Pair<List<Long>, List<Long>> {
        var now = from
        val asked = ArrayList<Long>()
        val drawn = ArrayList<Long>()
        runBlocking {
            try {
                agingRenders(territory, { now }, wait = { ms ->
                    if (asked.size == waits) throw Stop()
                    asked += ms
                    now = moved(asked.size, now + ms)
                }) { it }.collect { drawn += it }
            } catch (_: Stop) {
                // Enough
            }
        }
        return drawn to asked
    }

    private val land = World.replay(listOf(claimOf(1, acceptedAtMs = start))).territory

    @Test
    fun aStepInThePastDrawsOnceAndWaitsAtMostAnHour() {
        // A step and a half old: in its 75 % step already, the next a long way off
        val (drawn, asked) = run(land, start + step + step / 2, waits = 3)
        assertEquals(1, drawn.size)
        assertTrue(asked.all { it in 1..hour }, "$asked")
    }

    @Test
    fun theNextStepIsDrawnRightAfterIt() {
        val (drawn, asked) = run(land, start + step - 2 * MS_PER_MINUTE, waits = 3)
        assertEquals(2, drawn.size)
        assertTrue(drawn[1] >= start + step)
        assertTrue(asked.first() <= 2 * MS_PER_MINUTE + 1_000)
    }

    @Test
    fun aClockPutBackIsDrawnWithinTheHour() {
        // At the floor nothing steps any more; then the clock goes back to the land's first days
        val (drawn, asked) =
            run(land, start + 10 * step, waits = 2) { n, now -> if (n == 1) start + MS_PER_MINUTE else now }
        assertEquals(listOf(start + 10 * step, start + MS_PER_MINUTE), drawn)
        assertEquals(hour, asked.first())
    }
}
