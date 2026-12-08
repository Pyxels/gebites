package de.gebites.app.ui

import de.gebites.app.run.ClaimState
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.World
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val ann = PlayerDto("p1", "Ann", 0)
private val bob = PlayerDto("p2", "Bob", 1)

/** Ann is me. */
private val owners = Owners(listOf(ann, bob), ann)

private const val MINUTE = 60_000L

private fun stateOf(claims: List<ClaimDto>): ClaimState {
    val w = World.replay(claims, checkpoints = CheckpointPolicy())
    return ClaimState(
        claims,
        w.territory.snapshot(),
        w.effects,
        w.timeline,
        1,
        groups = w.groups,
        history = w.history(),
    )
}

private fun mark(
    ms: Long,
    player: String = "p1",
    color: Int = 0,
    taken: Boolean = false,
) = ClaimMark(ms, player, color, taken)

/** Claims that show from these minutes (in order), as [WorldHistory.indexAt] and [WorldHistory.shownFrom] see them. */
private class Minutes(
    vararg minutes: Long,
) {
    val times = minutes.map { it * MINUTE }
    val size = times.size

    fun indexAt(ms: Long): Int = times.count { it <= floorMinute(ms) }

    fun timeAt(i: Int): Long = times[i]
}

class HistoryChangesTest {
    @Test
    fun landTakenFromMeByAnotherPlayerCountsButNotSliversOrMyOwnClaims() {
        fun effect(
            by: String,
            takenFrom: Map<String, Double>,
            owners: List<String> = listOf(by),
        ) = ClaimEffect(1, by, 50_000.0, 50_000.0, takenFrom, owners)
        assertTrue(takesFromMe(effect("p2", mapOf("p1" to 5_000.0)), "p1"))
        assertFalse(takesFromMe(effect("p2", mapOf("p3" to 5_000.0)), "p1"))
        // A sliver along a border, as for the notifications
        assertFalse(takesFromMe(effect("p2", mapOf("p1" to 20.0)), "p1"))
        // A joint run I am in takes nothing from me
        assertFalse(takesFromMe(effect("p2", mapOf("p1" to 5_000.0), listOf("p1", "p2")), "p1"))
        assertFalse(takesFromMe(effect("p1", mapOf("p2" to 5_000.0)), "p1"))
        assertFalse(takesFromMe(null, "p1"))
        assertFalse(takesFromMe(effect("p2", mapOf("p1" to 5_000.0)), null))
    }

    @Test
    fun theChangesAreTheClaimsInOrderWithTheirClaimerAndWhatTheyTookFromMe() {
        val t0 = 1_000 * MINUTE
        val state =
            stateOf(
                listOf(
                    claimOf(1, acceptedAtMs = t0),
                    // Bob runs over most of my square
                    claimOf(2, squareLoop(50.1005, 8.6005), playerId = "p2", acceptedAtMs = t0 + 90_000),
                    // Far away: takes nothing
                    claimOf(3, squareLoop(50.2, 8.7), playerId = "p2", acceptedAtMs = t0 + 5 * MINUTE),
                ),
            )
        val changes = historyChanges(state, owners)
        assertEquals(
            listOf(
                mark(t0, "p1", 0, false),
                mark(t0 + MINUTE, "p2", 1, true),
                mark(t0 + 5 * MINUTE, "p2", 1, false),
            ),
            changes,
        )
    }

    @Test
    fun claimsWithinTheGapOfADotMergeIntoItWithTheNewestColour() {
        // 1000 px for 1000 minutes: a pixel a minute, dots 10 px apart
        val dots =
            mergeChanges(
                listOf(
                    mark(0, color = 3),
                    mark(4 * MINUTE, color = 3),
                    mark(8 * MINUTE, color = 3),
                    // 11 px from the dot drawn at 4: a dot of its own
                    mark(15 * MINUTE, color = 3),
                    mark(500 * MINUTE, color = 3, taken = true),
                    mark(505 * MINUTE, player = "p2", color = 5),
                    mark(1_000 * MINUTE, player = "p2", color = 5),
                ),
                startMs = 0,
                endMs = 1_000 * MINUTE,
                widthPx = 1_000f,
                gapPx = 10f,
            )
        assertEquals(
            listOf(
                ChangeDot(4f, 3, 3, false),
                ChangeDot(15f, 1, 3, false),
                // Two players: ink; one took land from me: ringed
                ChangeDot(502.5f, 2, null, true),
                ChangeDot(1_000f, 1, 5, false),
            ),
            dots,
        )
    }

    @Test
    fun noTwoDotsAreCloserThanTheGap() {
        // Measured from a dot's first claim, 0, 9 and 9.1 would make dots 4.6 apart
        val few = mergeChanges(listOf(mark(0), mark(9_000), mark(9_100)), 0, 100_000, 100f, 10f)
        assertEquals(listOf(ChangeDot(4.55f, 3, 0, false)), few)
        val random = java.util.Random(7)
        repeat(200) {
            val times = List(random.nextInt(60) + 1) { random.nextInt(1_000) * MINUTE }.sorted()
            val dots = mergeChanges(times.map { mark(it) }, 0, 1_000 * MINUTE, 300f, 14f)
            assertEquals(times.size, dots.sumOf { it.count })
            dots.zipWithNext().forEach { (a, b) -> assertTrue(b.x - a.x >= 14f, "${a.x} and ${b.x}") }
        }
    }

    @Test
    fun aNarrowerSliderMergesMore() {
        val changes = (0 until 100).map { mark(it * 10 * MINUTE, color = it % 2, player = "p${it % 2}") }
        val wide = mergeChanges(changes, 0, 990 * MINUTE, 2_000f, 10f)
        val narrow = mergeChanges(changes, 0, 990 * MINUTE, 200f, 10f)
        assertEquals(100, wide.size)
        assertTrue(narrow.size in 2..20, "${narrow.size} dots")
        assertEquals(100, narrow.sumOf { it.count })
        assertTrue(narrow.filter { it.count > 1 }.all { it.colorIndex == null })
        // Nothing to draw without claims or width
        assertTrue(mergeChanges(emptyList(), 0, MINUTE, 200f, 10f).isEmpty())
        assertTrue(mergeChanges(changes, 0, MINUTE, 0f, 10f).isEmpty())
    }

    @Test
    fun previousAndNextChangeAreTheClaimMinutesAroundTheTimeShown() {
        val m = Minutes(10, 10, 20, 30)

        fun before(min: Long) = changeBefore(min * MINUTE + 30_000, m::indexAt, m::timeAt)

        fun after(min: Long) = changeAfter(min * MINUTE + 30_000, m.size, m::indexAt, m::timeAt)
        assertNull(before(5))
        assertNull(before(10))
        assertEquals(10 * MINUTE, before(11))
        assertEquals(10 * MINUTE, before(20))
        assertEquals(20 * MINUTE, before(25))
        assertEquals(30 * MINUTE, before(99))
        assertEquals(10 * MINUTE, after(5))
        assertEquals(20 * MINUTE, after(10))
        assertEquals(30 * MINUTE, after(29))
        assertNull(after(30))
        assertNull(after(99))
    }

    @Test
    fun theClaimReachedIsTheLastOnePassedOrLandedOn() {
        val m = Minutes(10, 10, 20, 30)

        fun reached(
            from: Long,
            to: Long,
        ) = claimReached(from * MINUTE, to * MINUTE, m::indexAt, m::timeAt)
        // On: the newest that came in, also of two in the same minute
        assertEquals(3, reached(0, 40))
        assertEquals(1, reached(0, 15))
        assertEquals(2, reached(15, 20))
        // Back: the claim landed on, else the one taken back last
        assertEquals(2, reached(30, 20))
        assertEquals(1, reached(25, 10))
        assertEquals(3, reached(40, 25))
        assertEquals(0, reached(40, 0))
        // Landing on the claim already shown from later on
        assertEquals(2, reached(25, 20))
        // Nothing passed
        assertNull(reached(21, 25))
        assertNull(reached(20, 20))
        assertNull(reached(0, 5))
    }

    @Test
    fun aReachKeepsItsIdWhenItsOutlineIsMadeAgain() =
        runBlocking {
            val t0 = 1_000_000 * MINUTE
            val state =
                MutableStateFlow(
                    stateOf(
                        listOf(
                            claimOf(1, acceptedAtMs = t0),
                            claimOf(2, playerId = "p2", acceptedAtMs = t0 + 10 * MINUTE),
                        ),
                    ),
                )
            val job = Job()
            val scope = CoroutineScope(coroutineContext + job)
            try {
                val clock = { t0 + 60 * MINUTE }
                val c = HistoryController(scope, clock, { state.value.history }, { true })
                val view = HistoryView(scope, c, state, flowOf(emptyList()), MutableStateFlow(owners), { 1L }, clock)
                c.open()
                c.previousChange()
                val reach = assertNotNull(c.reached.value)

                suspend fun outline() = withTimeout(10_000) { view.ui.first { it?.outline != null } }!!.outline!!
                val first = outline()
                assertEquals(reach.id, first.id)
                assertTrue("\"base\"" in first.json)
                // Collected anew (another screen, the background): the same reach, so the map does not play it again
                assertEquals(reach.id, outline().id)
                assertTrue(c.reached.value === reach)
                // A move makes a new one
                c.previousChange()
                assertTrue(assertNotNull(c.reached.value).id > reach.id)
            } finally {
                job.cancel()
            }
        }
}
