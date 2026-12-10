package de.gebites.app.ui.map

import de.gebites.app.run.DisplayLine
import de.gebites.app.run.runOf
import de.gebites.app.run.squareLoop
import de.gebites.app.run.squareResumedAway
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RunsRenderTest {
    private fun features(render: RunsRender): List<JsonObject> {
        val collection = Json.parseToJsonElement(render.json).jsonObject
        assertEquals("FeatureCollection", collection.getValue("type").jsonPrimitive.content)
        return collection.getValue("features").jsonArray.map { it.jsonObject }
    }

    /** The run a feature draws: its `id`, the only property the lines carry. */
    private fun idOf(feature: JsonObject): String {
        val properties = feature.getValue("properties").jsonObject
        assertEquals(setOf("id"), properties.keys)
        return properties.str("id")
    }

    /** The lines of a feature, each a list of (lon, lat). */
    private fun linesOf(feature: JsonObject): List<List<Pair<Double, Double>>> =
        feature.getValue("geometry").jsonObject.getValue("coordinates").jsonArray.map { line ->
            line.jsonArray.map { it.jsonArray[0].jsonPrimitive.double to it.jsonArray[1].jsonPrimitive.double }
        }

    @Test
    fun eachRunIsOneFeatureWithItsIdAndALinePerSegment() {
        val (resumed, start) = squareResumedAway()
        val square = DisplayLine.of(runOf("square", squareLoop()))
        val paused = DisplayLine.of(runOf("paused", resumed).copy(segmentStarts = listOf(start)))
        val render = RunsRender.of(listOf(square, paused), 7)
        assertEquals(7L, render.version)
        assertEquals(2, render.count)
        val features = features(render)
        assertEquals(listOf("square", "paused"), features.map(::idOf))
        for (feature in features) {
            assertEquals("Feature", feature.str("type"))
            assertEquals("MultiLineString", feature.getValue("geometry").jsonObject.str("type"))
        }
        // One line per segment, with the simplified points as lon, lat
        for ((feature, line) in features.zip(listOf(square, paused))) {
            val drawn = linesOf(feature)
            assertEquals(line.segments.map { it.size }, drawn.map { it.size })
            for ((segment, coordinates) in line.segments.zip(drawn)) {
                for ((point, lonLat) in segment.zip(coordinates)) {
                    assertEquals(point.lon, lonLat.first, 1e-6)
                    assertEquals(point.lat, lonLat.second, 1e-6)
                }
            }
        }
        assertEquals(listOf(1, 2), features.map { linesOf(it).size })
    }

    @Test
    fun aRunWithoutALineIsNotDrawn() {
        val render =
            RunsRender.of(
                listOf(DisplayLine.of(runOf("spot", squareLoop().take(1))), DisplayLine.of(runOf("r", squareLoop()))),
                2,
            )
        assertEquals(1, render.count)
        assertEquals(listOf("r"), features(render).map(::idOf))
    }

    @Test
    fun withoutRunsTheCollectionIsEmpty() {
        assertEquals(EMPTY_COLLECTION, RunsRender.EMPTY.json)
        assertEquals(0, RunsRender.EMPTY.count)
        // Below every version a render is made with: the first real one always counts as new
        assertTrue(RunsRender.EMPTY.version < 0)
        val none = RunsRender.of(emptyList(), 3)
        assertEquals(0, none.count)
        assertEquals(3L, none.version)
        assertTrue(features(none).isEmpty())
    }

    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content
}
