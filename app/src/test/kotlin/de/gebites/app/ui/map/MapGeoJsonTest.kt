package de.gebites.app.ui.map

import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.OwnerUi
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
        // Landscape: 96 + 396 of 400 px would leave nothing; scaled to leave 64
        val (top, bottom) = fitPadding(96, 396, 400, 64)
        assertEquals(true, top + bottom <= 336)
        assertEquals(true, top in 60..66 && bottom in 266..272)
        // Smaller than the least room: no padding at all
        assertEquals(0 to 0, fitPadding(96, 396, 50, 64))
        // Not laid out yet: unchanged
        assertEquals(96 to 396, fitPadding(96, 396, 0, 64))
    }
}
