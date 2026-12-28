package de.gebites.core.score

import de.gebites.core.territory.TimelineEntry
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** When a season has a graph at all; its lines are checked against the standings elsewhere. */
class SeasonGraphTest {
    private val dec = Season(2026, 12)
    private val start = dec.startMs
    private val minute = MS_PER_MINUTE
    private val day = 24 * 60 * minute
    private val ids = listOf("me", "a")

    private fun graph(
        timeline: List<TimelineEntry>,
        nowMs: Long,
        players: List<String> = ids,
        kind: GraphKind = GraphKind.POINTS,
    ) = seasonGraph(timeline, dec, nowMs, players, "me", kind)

    @Test
    fun noGraphWithNothingToDraw() {
        // Nobody holds land, or there is nobody
        assertNull(graph(emptyList(), start + 5 * day))
        for (kind in GraphKind.entries) assertNull(graph(emptyList(), start + 5 * day, emptyList(), kind))
        // Land only from later in the month on
        val later = listOf(TimelineEntry(start + 6 * day, mapOf("a" to 10_000.0)))
        assertNull(graph(later, start + 6 * day))
        assertNotNull(graph(later, start + 6 * day + 10 * minute))
    }

    @Test
    fun noGraphInTheFirstMinutesOfASeason() {
        val held = listOf(TimelineEntry(start - day, mapOf("a" to 10_000.0)))
        assertNull(graph(held, start + 4 * minute + 59_999))
        assertNotNull(graph(held, start + 5 * minute))
    }
}
