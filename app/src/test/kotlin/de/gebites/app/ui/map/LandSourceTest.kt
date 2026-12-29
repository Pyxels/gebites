package de.gebites.app.ui.map

import de.gebites.app.run.claimOf
import de.gebites.app.ui.Owners
import de.gebites.app.world.servedWorld
import de.gebites.core.api.PlayerDto
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point
import kotlin.test.Test
import kotlin.test.assertEquals

class LandSourceTest {
    /** A closed ring of metres east and north of a point on the equator. */
    private fun ring(vararg at: Pair<Int, Int>): List<Point> =
        (at.toList() + at.first()).map { (x, y) -> Point.fromLngLat(x / 111_320.0, y / 111_320.0) }

    private fun strip(width: Int) = ring(0 to 0, 500 to 0, 500 to width, 0 to width)

    private fun land(vararg polygons: List<List<Point>>): FeatureCollection =
        FeatureCollection.fromFeature(
            Feature.fromGeometry(MultiPolygon.fromLngLats(polygons.toList())).apply {
                addStringProperty("key", "me")
                addStringProperty("base", "#1E40AF")
            },
        )

    private fun lines(land: FeatureCollection): List<List<Point>> =
        glowFeatures(land).features()!!.flatMap { (it.geometry() as MultiLineString).coordinates() }

    // Its longest edge is the last, from (0, 300) back to the start
    private val field = ring(0 to 0, 100 to 0, 100 to 90, 0 to 300)

    @Test
    fun theGlowRunsAroundEachRingFromTheMiddleOfItsLongestEdge() {
        val seam = Point.fromLngLat(0.0, (field[3].latitude() + field[0].latitude()) / 2)
        assertEquals(listOf(listOf(seam) + field.dropLast(1) + seam), lines(land(listOf(field))))
    }

    @Test
    fun theGlowHasTheLookOfItsLand() {
        val glow = glowFeatures(land(listOf(field))).features()!!.single()
        assertEquals("me", glow.getStringProperty("key"))
        assertEquals("#1E40AF", glow.getStringProperty("base"))
    }

    @Test
    fun holesAndNarrowStripsGlowAndSliversDoNot() {
        assertEquals(3, lines(land(listOf(field, strip(5)), listOf(strip(4)))).size)
        assertEquals(1, lines(land(listOf(field, strip(1)))).size)
        assertEquals(emptyList(), glowFeatures(land(listOf(strip(1)))).features())
    }

    @Test
    fun noLandHasNoGlow() {
        assertEquals(EMPTY_COLLECTION, glowFeatures(FeatureCollection.fromJson(EMPTY_COLLECTION)).toJson())
    }

    /** Keeps what it was filled with last. */
    private class Kept : FeatureSink {
        var json = ""

        override fun set(features: FeatureCollection) = set(features.toJson())

        override fun set(json: String) {
            this.json = json
        }
    }

    @Test
    fun landAndGlowAreFilledAndEmptiedTogether() {
        val (land, glow) = Kept() to Kept()
        val source = LandSource(land, glow)
        val features = land(listOf(field))
        source.setGeoJson(features)
        assertEquals(features.toJson(), land.json)
        assertEquals(glowFeatures(features).toJson(), glow.json)
        source.clear()
        assertEquals(listOf(EMPTY_COLLECTION, EMPTY_COLLECTION), listOf(land.json, glow.json))
        source.setGeoJson("land", "glow")
        assertEquals(listOf("land", "glow"), listOf(land.json, glow.json))
    }

    @Test
    fun aRenderBringsTheGlowOfItsLand() {
        val me = PlayerDto("me", "Me", 0)
        val owners = Owners(listOf(me), me)
        val render = TerritoryRender.of(servedWorld(listOf(claimOf(1, playerId = "me"))).lands, owners, 1)
        val land = FeatureCollection.fromJson(render.landJson)
        assertEquals(1, land.features()!!.size)
        assertEquals(glowFeatures(land).toJson(), render.glowJson)
    }
}
