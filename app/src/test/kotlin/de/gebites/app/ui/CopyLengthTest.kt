package de.gebites.app.ui

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Keeps the copy short (concept, Look): no string outside "How it works" (`help_*`) and the licences (`licenses_*`)
 * is longer than [MAX_CHARS], each plural form counted on its own. A rule is explained once, in "How it works"; other
 * screens show its value. The few texts that must say more (a consent, an honour rule) are listed in [ALLOWED].
 */
class CopyLengthTest {
    @Test
    fun stringsStayShort() {
        val files = File("src/main/res/values").listFiles { f -> f.name.startsWith("strings") }.orEmpty()
        val tooLong =
            files.sorted().flatMap { file ->
                texts(file)
                    .filter { (name, text) -> !exempt(name) && text.length > MAX_CHARS }
                    .map { (name, text) -> "$name (${text.length})" }
            }
        assertEquals(emptyList(), tooLong, "Shorten these, or explain them once in How it works")
    }

    @Test
    fun allowListIsStillNeeded() {
        val files = File("src/main/res/values").listFiles { f -> f.name.startsWith("strings") }.orEmpty()
        val long = files.flatMap { texts(it) }.filter { (_, text) -> text.length > MAX_CHARS }.map { it.first }
        assertEquals(emptyList(), ALLOWED.filter { it !in long }, "Allowed but short now: drop them from ALLOWED")
    }

    private fun exempt(name: String) = name.startsWith("help_") || name.startsWith("licenses_") || name in ALLOWED

    /** Every string and plural form of [file] by name, as shown (escapes undone). */
    private fun texts(file: File): List<Pair<String, String>> {
        val root =
            DocumentBuilderFactory
                .newInstance()
                .newDocumentBuilder()
                .parse(file)
                .documentElement
        val children = root.childNodes
        return (0 until children.length).mapNotNull { children.item(it) as? Element }.flatMap { e ->
            val name = e.getAttribute("name")
            when (e.tagName) {
                "string" -> {
                    listOf(name to shown(e.textContent))
                }

                "plurals", "string-array" -> {
                    val items = e.getElementsByTagName("item")
                    (0 until items.length).map { name to shown(items.item(it).textContent) }
                }

                else -> {
                    emptyList()
                }
            }
        }
    }

    private fun shown(text: String) = text.replace("\\'", "'").replace("\\\"", "\"").trim()

    private companion object {
        const val MAX_CHARS = 120

        /** Long on purpose: Health Connect's required rationale, and closing a loop (an honour rule, can't be undone). */
        val ALLOWED = listOf("health_rationale_body", "close_loop_text", "close_loop_text_part")
    }
}
