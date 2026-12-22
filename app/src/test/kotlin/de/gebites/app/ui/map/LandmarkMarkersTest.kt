package de.gebites.app.ui.map

import de.gebites.app.R
import de.gebites.app.ui.FALLBACK_LANDMARK_ICON
import de.gebites.app.ui.LandmarkPhotoUi
import de.gebites.app.ui.LandmarkUi
import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.OwnerUi
import de.gebites.app.ui.UNHELD_LANDMARK_FILL
import de.gebites.core.PlayerPalette
import de.gebites.core.landmark.LandmarkIcons
import de.gebites.core.landmark.Landmarks
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LandmarkMarkersTest {
    private val me = OwnerUi("me", null, 0, true)
    private val bob = OwnerUi("bob", "Bob", 2, false)

    private fun landmark(
        id: String,
        holder: OwnerGroupUi? = null,
        icon: String = "tower",
    ) = LandmarkUi(id, "L $id", icon, 4.88, 52.36, bob, holder, holder?.let { 1_000L })

    @Test
    fun featuresCarryTheImageTheIdAndTheHoldersKey() {
        val held = landmark("a", OwnerGroupUi("bob", listOf(bob)))
        val free = landmark("b")
        val features = landmarkFeatures(listOf(held, free)).features().orEmpty()
        assertEquals(2, features.size)
        val a = features[0]
        assertEquals("a", a.getStringProperty("id"))
        assertEquals("bob", a.getStringProperty("key"))
        assertEquals(
            landmarkImage(LandmarkMarker("tower", listOf(PlayerPalette[2].base), PlayerPalette[2].badgeText)),
            a.getStringProperty("icon"),
        )
        val p = a.geometry() as Point
        assertEquals(4.88, p.longitude())
        assertEquals(52.36, p.latitude())
        // Nobody holds it: grey, and no key (a player view dims it)
        val b = features[1]
        assertFalse(b.hasProperty("key"))
        assertTrue(Integer.toHexString(UNHELD_LANDMARK_FILL.toInt()).uppercase() in b.getStringProperty("icon"))
    }

    @Test
    fun aCoOwnedLandmarkHasASlicePerOwner() {
        val shared = landmark("a", OwnerGroupUi("bob+me", listOf(me, bob)))
        assertEquals(
            LandmarkMarker("tower", listOf(PlayerPalette[0].base, PlayerPalette[2].base), PlayerPalette[0].badgeText),
            markerOf(shared),
        )
    }

    @Test
    fun ownersWithDifferentInksGetAWhiteIconWithAHalo() {
        val amber = OwnerUi("amy", "Amy", 1, false)
        val shared = markerOf(landmark("a", OwnerGroupUi("amy+me", listOf(me, amber))))
        assertEquals(listOf(PlayerPalette[0].base, PlayerPalette[1].base), shared.fills)
        assertEquals(0xFFFFFFFFL, shared.ink)
        assertTrue(shared.halo)
        assertNotEquals(landmarkImage(shared), landmarkImage(shared.copy(halo = false)))
    }

    @Test
    fun aLandmarkWithAPhotoGetsTheCameraDotAndItsOwnImage() {
        val held = OwnerGroupUi("bob", listOf(bob))
        val plain = landmark("a", held)
        val withPhoto = plain.copy(photo = LandmarkPhotoUi(pictureId = "p1"))
        assertFalse(markerOf(plain).photo)
        assertTrue(markerOf(withPhoto).photo)
        assertNotEquals(landmarkImage(markerOf(plain)), landmarkImage(markerOf(withPhoto)))
        // Waiting to be sent counts too: the dot shows at once
        assertTrue(markerOf(plain.copy(photo = LandmarkPhotoUi(localPath = "/x.jpg"))).photo)
        assertEquals(2, LandmarkRender.of(listOf(plain, withPhoto)).markers.size)
    }

    @Test
    fun imageNamesChangeWithTheLook() {
        val a = LandmarkMarker("tower", listOf(PlayerPalette[0].base), PlayerPalette[0].badgeText)
        assertEquals(landmarkImage(a), landmarkImage(a.copy()))
        assertNotEquals(landmarkImage(a), landmarkImage(a.copy(fills = listOf(PlayerPalette[1].base))))
        assertNotEquals(landmarkImage(a), landmarkImage(a.copy(icon = "church")))
        assertNotEquals(landmarkImage(a), badgeImage(OwnerGroupUi("me", listOf(me))))
    }

    @Test
    fun theRenderDrawsEachLookOnce() {
        val held = OwnerGroupUi("bob", listOf(bob))
        val render = LandmarkRender.of(listOf(landmark("a", held), landmark("b", held), landmark("c")))
        assertEquals(2, render.markers.size)
        assertEquals(LandmarkRender.EMPTY, LandmarkRender.of(emptyList()))
    }

    @Test
    fun aProposalShownIsAHollowMarkerAfterTheLandmarksWithoutAnId() {
        val held = landmark("a", OwnerGroupUi("bob", listOf(bob)))
        val render = LandmarkRender.withProposal(listOf(held), 4.89, 52.37, "church")
        val hollow = pendingMarkerOf("church")
        assertEquals(setOf(markerOf(held), hollow), render.markers)
        // Its look is its own: a ring in the grey of an unheld landmark on white, never an approved marker's image
        assertTrue(hollow.pending)
        assertEquals(listOf(PENDING_LANDMARK_FILL), hollow.fills)
        assertEquals(UNHELD_LANDMARK_FILL, hollow.ink)
        assertNotEquals(landmarkImage(markerOf(landmark("b", icon = "church"))), landmarkImage(hollow))
        val features = FeatureCollection.fromJson(render.json).features().orEmpty()
        assertEquals(2, features.size)
        assertEquals("a", features[0].getStringProperty("id"))
        val spot = features[1]
        assertEquals(landmarkImage(hollow), spot.getStringProperty("icon"))
        // Neither an id nor a key: a tap on it opens nothing
        assertFalse(spot.hasProperty("id"))
        assertFalse(spot.hasProperty("key"))
        val p = spot.geometry() as Point
        assertEquals(4.89, p.longitude())
        assertEquals(52.37, p.latitude())
        // An icon the app does not know: the fallback, as in picking mode
        assertEquals(
            landmarkImage(pendingMarkerOf(FALLBACK_LANDMARK_ICON)),
            pendingFeature(1.0, 2.0, "volcano").getStringProperty("icon"),
        )
        // With no landmark around it is still drawn
        assertEquals(setOf(hollow), LandmarkRender.withProposal(emptyList(), 4.89, 52.37, "church").markers)
    }

    @Test
    fun everyIconNameHasADrawingAndOthersTheFallback() {
        assertEquals(LandmarkIcons.ALL.toSet(), LandmarkDrawables.BY_ICON.keys)
        assertEquals(
            LandmarkIcons.ALL.size,
            LandmarkDrawables.BY_ICON.values
                .toSet()
                .size,
        )
        assertEquals(R.drawable.ic_landmark_unknown, LandmarkDrawables.of(FALLBACK_LANDMARK_ICON))
        assertEquals(R.drawable.ic_landmark_unknown, LandmarkDrawables.of("volcano"))
        assertNull(LandmarkDrawables.BY_ICON[FALLBACK_LANDMARK_ICON])
    }

    @Test
    fun theDrawingsAreSmallFilledVectors() {
        val drawables = File("src/main/res/drawable")
        for (name in LandmarkIcons.ALL + FALLBACK_LANDMARK_ICON) {
            val file = File(drawables, "ic_landmark_$name.xml")
            assertTrue(file.isFile, "no drawing for $name")
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val root = doc.documentElement
            assertEquals("vector", root.tagName)
            assertEquals("24", root.getAttribute("android:viewportWidth"), name)
            assertEquals("24", root.getAttribute("android:viewportHeight"), name)
            assertEquals("24dp", root.getAttribute("android:width"), name)
            val paths = root.getElementsByTagName("path")
            assertEquals(1, paths.length, "$name: one path")
            val path = paths.item(0).attributes
            assertTrue(path.getNamedItem("android:fillColor") != null, "$name: filled")
            assertNull(path.getNamedItem("android:strokeColor"), "$name: not stroked")
            assertTrue(file.length() < 2_000, "$name: small")
        }
    }

    @Test
    fun aTapGoesToTheNearerOfBadgeAndLandmark() {
        assertEquals(null to "l1", nearerHit(TapHit("p2", 20f), TapHit("l1", 5f)))
        assertEquals("p2" to null, nearerHit(TapHit("p2", 5f), TapHit("l1", 20f)))
        // A tie: the landmark, drawn on top
        assertEquals(null to "l1", nearerHit(TapHit("p2", 5f), TapHit("l1", 5f)))
        assertEquals("p2" to null, nearerHit(TapHit("p2", 5f), null))
        assertEquals(null to "l1", nearerHit(null, TapHit("l1", 5f)))
        assertEquals(null to null, nearerHit(null, null))
    }

    @Test
    fun picking300MetreCirclesAreRoundAndEveryIconHasAName() {
        val json = pickCirclesJson(listOf(4.88 to 52.36, 4.90 to 52.37), 300.0)
        val circles = FeatureCollection.fromJson(json).features().orEmpty()
        assertEquals(2, circles.size)
        val ring = (circles[0].geometry() as Polygon).coordinates()[0]
        // Closed, and every corner 300 m from the centre
        assertEquals(ring.first(), ring.last())
        for (p in ring) {
            assertEquals(300.0, Landmarks.distanceM(4.88, 52.36, p.longitude(), p.latitude()), 1.0)
        }
        assertEquals(EMPTY_COLLECTION, pickCirclesJson(emptyList(), 300.0))
        assertEquals(LandmarkIcons.ALL.toSet(), LandmarkDrawables.LABELS.keys)
    }
}
