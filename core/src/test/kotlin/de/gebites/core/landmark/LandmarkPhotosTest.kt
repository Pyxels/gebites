package de.gebites.core.landmark

import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkPhotoDto
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.OwnerSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which photo a holding of a landmark shows (rules 38 to 40). */
class LandmarkPhotosTest {
    private fun photo(
        id: String,
        player: String,
        at: Long,
        picture: String? = id,
    ) = LandmarkPhotoDto(id, player, at, picture)

    private fun holder(
        since: Long,
        vararg owners: String,
    ) = LandmarkHolder(OwnerSet.of(*owners), since)

    private fun landmark(vararg photos: LandmarkPhotoDto) =
        LandmarkDto("l", "Tower", "tower", 8.6, 50.1, "p", 0, approvedAtMs = 10, photos = photos.toList())

    @Test
    fun `the newest photo of the holding shows`() {
        val photos = listOf(photo("a", "ann", 100), photo("b", "ann", 200))
        assertEquals("b", LandmarkPhotos.shown(photos, holder(50, "ann")))
    }

    @Test
    fun `a photo from before the holding never shows`() {
        val photos = listOf(photo("a", "ann", 100))
        // Ann lost it and took it back at 150: a new holding starts without a photo
        assertNull(LandmarkPhotos.shown(photos, holder(150, "ann")))
    }

    @Test
    fun `a photo of another player does not show for the next holder`() {
        val photos = listOf(photo("a", "ann", 100))
        assertNull(LandmarkPhotos.shown(photos, holder(150, "bob")))
        assertNull(LandmarkPhotos.shown(photos, holder(50, "bob")))
    }

    @Test
    fun `co-owners share one photo, the latest of either`() {
        val photos = listOf(photo("a", "ann", 100), photo("b", "bob", 200))
        assertEquals("b", LandmarkPhotos.shown(photos, holder(50, "ann", "bob")))
        assertEquals("a", LandmarkPhotos.shown(photos, holder(50, "ann", "bob"), atMs = 150))
    }

    @Test
    fun `a removal shows no photo until a newer one`() {
        val removed = listOf(photo("a", "ann", 100), photo("r", "ann", 200, picture = null))
        assertNull(LandmarkPhotos.shown(removed, holder(50, "ann")))
        assertEquals("a", LandmarkPhotos.shown(removed, holder(50, "ann"), atMs = 150))
        assertEquals("c", LandmarkPhotos.shown(removed + photo("c", "ann", 300), holder(50, "ann")))
    }

    @Test
    fun `a past moment shows the photo of its holding then`() {
        val photos = listOf(photo("a", "ann", 100), photo("b", "bob", 300))
        assertNull(LandmarkPhotos.shown(photos, holder(50, "ann"), atMs = 90))
        assertEquals("a", LandmarkPhotos.shown(photos, holder(50, "ann"), atMs = 250))
        assertEquals("b", LandmarkPhotos.shown(photos, holder(280, "bob"), atMs = 400))
    }

    @Test
    fun `changes at the same time go to the later one in the list`() {
        val photos = listOf(photo("a", "ann", 100), photo("b", "ann", 100))
        assertEquals("b", LandmarkPhotos.shown(photos, holder(100, "ann")))
    }

    @Test
    fun `nobody holding shows nothing`() {
        assertNull(LandmarkPhotos.shown(listOf(photo("a", "ann", 100)), null))
    }

    @Test
    fun `only holders may change the photo`() {
        assertTrue(LandmarkPhotos.mayChange("ann", holder(0, "ann", "bob")))
        assertFalse(LandmarkPhotos.mayChange("cleo", holder(0, "ann", "bob")))
        assertFalse(LandmarkPhotos.mayChange("ann", null))
    }

    @Test
    fun `the last photo is offered again in a new holding`() {
        val l = landmark(photo("a", "ann", 100), photo("b", "bob", 200), photo("c", "ann", 300))
        assertEquals("c", LandmarkPhotos.reusable(l, "ann", holder(400, "ann")))
        // Only from an earlier holding: in one since 250 that shows c, a is offered
        assertEquals("a", LandmarkPhotos.reusable(l, "ann", holder(250, "ann")))
        // A co-owner's photo of this holding replaced mine: mine is of this holding, not offered
        val shared = landmark(photo("p", "ann", 300), photo("q", "bob", 310))
        assertNull(LandmarkPhotos.reusable(shared, "ann", holder(250, "ann", "bob")))
        // The one shown is never offered
        val again = landmark(photo("a", "ann", 100), photo("a2", "ann", 300, picture = "a"))
        assertNull(LandmarkPhotos.reusable(again, "ann", holder(250, "ann")))
        assertNull(LandmarkPhotos.reusable(l, "cleo", holder(400, "cleo")))
        assertNull(LandmarkPhotos.reusable(landmark(), "ann", holder(400, "ann")))
    }

    @Test
    fun `a picture used again shows in the new holding`() {
        val l = landmark(photo("a", "ann", 100), photo("again", "ann", 300, picture = "a"))
        assertEquals("a", LandmarkPhotos.shown(l, holder(250, "ann")))
        assertEquals("again", LandmarkPhotos.deciding(l.photos, holder(250, "ann"))?.id)
    }
}
