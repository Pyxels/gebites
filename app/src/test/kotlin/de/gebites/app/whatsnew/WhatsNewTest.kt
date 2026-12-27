package de.gebites.app.whatsnew

import de.gebites.app.ui.whatsNewIcon
import de.gebites.core.version.AppVersion
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import java.io.File
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WhatsNewTest {
    private val text =
        """
        [
          {"id": 4, "version": "0.1.4", "date": "2026-12-27", "on": ["web"], "icon": "bell", "title": "D", "text": "D."},
          {"id": 3, "version": "0.1.3", "date": "2026-12-26", "on": ["app", "web"], "icon": "bell", "title": "C", "text": "C."},
          {"id": 2, "version": "0.1.2", "date": "2026-12-25", "on": ["app"], "rule": true, "icon": "bell", "title": "B", "text": "B."},
          {"id": 1, "version": "0.1.1", "date": "2026-12-24", "on": ["app"], "icon": "bell", "title": "A", "text": "A.", "open": "history"}
        ]
        """.trimIndent()

    private var saved: Int? = null

    private fun whatsNew(read: () -> String = { text }) = WhatsNew(load = { saved }, save = { saved = it }, read = read)

    private fun WhatsNew.unseenIds() = runBlocking { unseen.first().map { it.id } }

    @Test
    fun aPhoneThatPlayedBeforeSeesEveryEntryForTheAppChangedRulesFirst() {
        val news = whatsNew()
        assertEquals(listOf(2, 3, 1), news.unseenIds())
        assertEquals(listOf(3, 2, 1), news.entries.map { it.id })
        // Asked again before it was closed: still new
        assertEquals(listOf(2, 3, 1), whatsNew().unseenIds())
    }

    @Test
    fun onceSeenOnlyLaterEntriesShow() {
        val news = whatsNew()
        news.markSeen()
        assertEquals(emptyList(), news.unseenIds())
        assertEquals(4, saved)
        saved = 2
        assertEquals(listOf(3), whatsNew().unseenIds())
    }

    @Test
    fun nothingIsNewWithoutAnAccountAlsoOnceItIsLost() {
        val news = whatsNew()
        runBlocking { news.watch(flowOf(true)) }
        assertEquals(listOf(2, 3, 1), news.unseenIds())
        runBlocking { news.watch(flowOf(true, false, true)) }
        assertEquals(emptyList(), news.unseenIds())
        assertEquals(4, saved)
    }

    @Test
    fun aFileThatCannotBeReadShowsNothing() {
        val news = whatsNew { error("no file") }
        news.markSeen()
        assertEquals(emptyList(), news.unseenIds())
        assertEquals(null, saved)
    }

    /** The rules of the file itself, for both apps. */
    @Test
    fun theFileKeepsItsRules() {
        val entries = parseWhatsNew(File("src/main/assets/$WHATS_NEW_ASSET").readText())
        assertTrue(entries.isNotEmpty())
        val ids = entries.map { it.id }
        assertEquals(ids.sortedDescending().distinct(), ids, "Newest first, each id once")
        assertTrue(ids.last() > 0)
        val dates = entries.map { LocalDate.parse(it.date) }
        assertEquals(dates.sortedDescending(), dates, "Newest first")
        val versions = entries.map { assertNotNull(AppVersion.parse(it.version), "${it.id}: a version") }
        assertEquals(versions.sortedDescending(), versions, "Newest first")
        // A highlight ships as a feat, so with the next minor at the latest
        val released = AppVersion.parse(File("../version.txt").readText())!!
        assertTrue(versions.first() <= AppVersion(released.major, released.minor + 1, 0), "Later than the next release")
        entries.forEach {
            assertTrue(it.on.isNotEmpty(), "${it.id}: on names an app")
            assertNotNull(whatsNewIcon(it.icon), "${it.id}: unknown icon ${it.icon}")
            assertTrue(it.title.length in 1..40, "${it.id}: a title of at most 40 characters")
            assertTrue(it.text.length in 1..120, "${it.id}: a text of at most 120 characters")
            assertTrue(it.text.last() in ".?!", "${it.id}: whole sentences")
        }
    }
}
