package de.gebites.app.ui.map

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** The bundled Board style, checked without a map: what MapLibre would only report at run time, in the log. */
class BoardStyleTest {
    private val assets = File("src/main/assets")
    private val style = Json.parseToJsonElement(File(assets, "board-style.json").readText()).jsonObject
    private val sources = style.getValue("sources").jsonObject
    private val layers = style.getValue("layers").jsonArray.map { it.jsonObject }

    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content

    @Test
    fun layersHaveUniqueIdsAndExistingSources() {
        val ids = layers.map { it.str("id") }
        assertEquals(ids.distinct(), ids)
        for (layer in layers) {
            if (layer.str("type") == "background") continue
            assertTrue(layer.str("source") in sources, "${layer.str("id")}: no source ${layer.str("source")}")
        }
    }

    @Test
    fun theAppFindsItsLayersAndSources() {
        // Set from BoardMap: the sources it fills and the layers it restyles
        val filled =
            listOf(
                "track",
                "me",
                "runs",
                "live-loops",
                "pending",
                "focus",
                "lost",
                "selected",
                "reached",
                "stamp",
                "territory",
                "badges",
                "landmarks",
                "pick-circles",
                "close-line",
                "player-track",
                "player-close-line",
            )
        filled.forEach { assertTrue(it in sources, "no source $it") }
        val restyled =
            listOf(
                "territory-fill",
                "territory-stripes",
                "territory-aging",
                "badges",
                "landmarks",
                "runs-line",
                "live-loops-line",
                "pending-line",
                "track-line",
                "close-line",
                "live-loops-fill",
                "pending-fill",
                "me-halo",
                "me-dot",
                "reached-casing",
                "reached-line",
                "stamp-fill",
                "stamp-stripes",
                "stamp-casing",
                "stamp-line",
                "player-track-line",
                "player-close-line",
            )
        val ids = layers.map { it.str("id") }.toSet()
        restyled.forEach { assertTrue(it in ids, "no layer $it") }
    }

    @Test
    fun theRunsAreDrawnByOneLayer() {
        // BoardMap hides the lines of my runs by switching this one layer off: no other layer may draw them
        val drawing = layers.filter { it["source"]?.jsonPrimitive?.content == "runs" }.map { it.str("id") }
        assertEquals(listOf("runs-line"), drawing)
    }

    @Test
    fun expressionsUseKnownOperators() {
        for (layer in layers) {
            val id = layer.str("id")
            layer["filter"]?.let { expression(it, "$id filter") }
            for (part in listOf("paint", "layout")) {
                // A font stack is a list of names, not an expression
                layer[part]?.jsonObject?.filterKeys { it != "text-font" }?.forEach { (key, value) ->
                    expression(value, "$id $key")
                }
            }
        }
    }

    @Test
    fun labelGlyphsAreBundled() {
        val glyphs = style.str("glyphs")
        assertTrue(glyphs.startsWith("asset://"), "glyphs not bundled: $glyphs")
        val fonts =
            layers
                .mapNotNull { it["layout"]?.jsonObject?.get("text-font") }
                .flatMap { it.jsonArray.map { f -> f.jsonPrimitive.content } }
                .toSet()
        assertTrue(fonts.isNotEmpty())
        for (font in fonts) {
            // Basic Latin with Latin-1 (umlauts, ß) at least
            val file =
                File(assets, glyphs.removePrefix("asset://").replace("{fontstack}", font).replace("{range}", "0-255"))
            assertTrue(file.isFile, "missing $file")
        }
    }

    /** Checks [e] as a style expression: arrays start with a known operator, recursively (match labels are data). */
    private fun expression(
        e: JsonElement,
        where: String,
    ) {
        if (e !is JsonArray || e.isEmpty()) return
        val head = e[0]
        // Plain arrays of numbers or strings (dash arrays, fonts) are values, not expressions
        if (head !is JsonPrimitive || !head.isString) return
        val op = head.content
        if (op !in OPERATORS) fail("$where: unknown operator $op")
        when (op) {
            "literal" -> {
                Unit
            }

            "match" -> {
                // input, then label/output pairs, then the fallback; labels are values
                expression(e[1], where)
                for (i in 2 until e.size - 1 step 2) expression(e[i + 1], where)
                expression(e[e.size - 1], where)
            }

            else -> {
                e.drop(1).forEach { expression(it, where) }
            }
        }
    }

    private companion object {
        val OPERATORS =
            setOf(
                "get",
                "has",
                "!",
                "!=",
                "==",
                "<",
                "<=",
                ">",
                ">=",
                "all",
                "any",
                "case",
                "coalesce",
                "match",
                "interpolate",
                "linear",
                "exponential",
                "step",
                "zoom",
                "literal",
                "to-string",
                "to-number",
                "to-boolean",
                "concat",
                "geometry-type",
            )
    }
}
