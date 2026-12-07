package de.gebites.app.ui.map

import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.OwnerUi
import de.gebites.app.ui.Owners
import de.gebites.core.api.PlayerDto
import de.gebites.core.territory.World
import org.maplibre.geojson.Feature
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class MapGeoJsonTest {
    private fun group(name: String?) =
        OwnerGroupUi("me+bob", listOf(OwnerUi("me", null, 0, true), OwnerUi("bob", name, 2, false)))

    @Test
    fun imageNamesChangeWithTheLook() {
        // A name arriving after the first draw gets new images, so the map cannot keep the "?" ones
        assertNotEquals(badgeImage(group("?")), badgeImage(group("Bob")))
        assertNotEquals(stripeImage(group("?")), stripeImage(group("Bob")))
        assertEquals(badgeImage(group("Bob")), badgeImage(group("Bob")))
        assertNotEquals(badgeImage(group("Bob")), stripeImage(group("Bob")))
    }

    @Test
    fun paddingsLeaveRoomForTheRun() {
        // Fits: unchanged
        assertEquals(96 to 396, fitPadding(96, 396, 2000, 64))
        // Split screen: 96 + 396 of 400 px would leave nothing; scaled to leave 64
        val (top, bottom) = fitPadding(96, 396, 400, 64)
        assertEquals(true, top + bottom <= 336)
        assertEquals(true, top in 60..66 && bottom in 266..272)
        // Smaller than the least room: no padding at all
        assertEquals(0 to 0, fitPadding(96, 396, 50, 64))
        // Not laid out yet: unchanged
        assertEquals(96 to 396, fitPadding(96, 396, 0, 64))
    }

    @Test
    fun myBadgesComeFirstThenTheLargest() {
        val ann = PlayerDto("p1", "Ann", 0)
        val owners = Owners(listOf(ann, PlayerDto("p2", "Bob", 1), PlayerDto("p3", "Cleo", 2)), ann)
        // Mine at 50.1 (4 ha) and at 50.3, where Cleo takes half (2 ha left); Bob's at 50.2, half taken by Cleo
        val claims =
            listOf(
                claimOf(1),
                claimOf(2, squareLoop(50.2, 8.6), playerId = "p2"),
                claimOf(3, squareLoop(50.2009, 8.6), playerId = "p3"),
                claimOf(4, squareLoop(50.3, 8.6)),
                claimOf(5, squareLoop(50.3009, 8.6), playerId = "p3"),
            )
        val territory = World.replay(claims).territory
        val features = badgeFeatures(territory, owners::resolveGroup, "p1").features().orEmpty()
        val sorted = features.sortedBy { it.getNumberProperty("sort").toDouble() }

        // Badge images are named "badge-<owner key>-<look>"
        fun Feature.owner() = ownerOf(getStringProperty("icon"))

        fun Feature.ha() = (getNumberProperty("area").toDouble() / 10_000).roundToInt()
        // My largest (kept), my other land, then the others by area: Cleo's two 4 ha before Bob's 2 ha
        assertEquals(
            listOf("p1" to 4, "p1" to 2, "p3" to 4, "p3" to 4, "p2" to 2),
            sorted.map { it.owner() to it.ha() },
        )
        // Only my largest land keeps its badge at every zoom
        assertEquals(listOf(true, false, false, false, false), sorted.map { it.hasProperty("keep") })
    }

    private fun ownerOf(icon: String): String = icon.removePrefix("badge-").substringBefore("-")
}
