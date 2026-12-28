package de.gebites.app.ui

import de.gebites.core.geo.Geo
import org.locationtech.jts.geom.Coordinate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val HOUR = 3_600_000L

/** The pictures of the land card: the strip of who held the land, and the land's own shape. */
class LandCardTest {
    private val ann = OwnerUi("p1", null, 0, isMe = true)
    private val bob = OwnerUi("p2", "Bob", 1, isMe = false)

    private fun group(vararg members: OwnerUi) = OwnerGroupUi(members.joinToString("+") { it.id }, members.toList())

    private fun story(previous: List<StoryHolderUi>) =
        LandStoryUi(
            owners = group(ann),
            sinceMs = 10 * HOUR,
            run = StoryRunUi(ann, 10 * HOUR, null, null),
            previous = previous,
            moreEarlier = 0,
            selection = Geo.EMPTY,
        )

    @Test
    fun theStripRunsFromTheFirstHolderToNow() {
        val holds =
            holdsOf(
                story(
                    listOf(
                        StoryHolderUi(group(ann, bob), 4 * HOUR, null),
                        StoryHolderUi(group(bob), 1 * HOUR, 4 * HOUR),
                    ),
                ),
                nowMs = 12 * HOUR,
                you = "You",
            )
        assertEquals(listOf("B", "You + B", "You"), holds.map { it.label })
        assertEquals(listOf(3 * HOUR, 6 * HOUR, 2 * HOUR), holds.map { it.ms })
    }

    @Test
    fun landNobodyHeldBeforeHasNoStrip() {
        assertTrue(holdsOf(story(emptyList()), 12 * HOUR, "You").isEmpty())
    }

    @Test
    fun stretchesAreAsWideAsTheyTookButNeverTooNarrow() {
        assertEquals(listOf(100, 300), stripWidths(listOf(1, 3), width = 410, gap = 10, min = 40))
        assertEquals(listOf(40, 360), stripWidths(listOf(1, 99), width = 410, gap = 10, min = 40))
        // The second is too short only once the first got its least
        assertEquals(listOf(50, 50, 80), stripWidths(listOf(1, 28, 71), width = 180, gap = 0, min = 50))
        // Not even the least fits: all alike
        assertEquals(listOf(30, 30, 30), stripWidths(listOf(1, 2, 3), width = 90, gap = 0, min = 40))
        assertEquals(emptyList(), stripWidths(emptyList(), width = 90, gap = 0, min = 40))
    }

    @Test
    fun theShapeIsNorthUpInTheMiddleOfItsSquare() {
        // On the equator a degree is as long both ways: twice as wide as high
        val corners = listOf(0.0 to -0.5, 0.0 to 0.5, 2.0 to 0.5, 2.0 to -0.5, 0.0 to -0.5)
        val ring =
            Geo.FACTORY.createPolygon(
                corners.map { (x, y) -> Coordinate(x, y) }.toTypedArray(),
            )
        val shape = shapeRings(Geo.FACTORY.createMultiPolygon(arrayOf(ring))).single().toList()
        // From the south-west corner: at the left, a quarter above the lower edge
        assertEquals(listOf(0f, 0.75f, 0f, 0.25f, 1f, 0.25f, 1f, 0.75f, 0f, 0.75f), shape)
        assertTrue(shapeRings(Geo.EMPTY).isEmpty())
    }
}
