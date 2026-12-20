package de.gebites.server

import de.gebites.core.TrackPoint
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.FeedbackDiagnostics
import de.gebites.core.api.FeedbackKind
import de.gebites.core.api.FeedbackNoticeDto
import de.gebites.core.api.FeedbackRun
import de.gebites.core.api.FeedbackTrailLine
import de.gebites.core.api.FeedbackUpload
import de.gebites.core.notify.FeedbackNotices
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.time.ZonedDateTime
import java.util.Base64
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A tiny but real PNG header followed by junk: the store only checks the signature. */
val FAKE_PNG: String =
    Base64.getEncoder().encodeToString(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 1, 2, 3))

val TEST_DIAGNOSTICS =
    FeedbackDiagnostics(
        appVersion = "1.0.0",
        appVersionCode = 1,
        sdkInt = 35,
        manufacturer = "Google",
        model = "Pixel",
        screenWidthPx = 1080,
        screenHeightPx = 2400,
        densityDpi = 420,
        fontScale = 1f,
        locale = "de-DE",
        zone = "Europe/Berlin",
        screen = "map",
        syncStatus = "ok",
        runState = "idle",
    )

fun feedback(
    id: String = UUID.randomUUID().toString(),
    text: String = "The map is too dark",
    screenPng: String? = null,
    markedPng: String? = null,
    run: FeedbackRun? = null,
    trail: List<FeedbackTrailLine> = listOf(FeedbackTrailLine(1, "start: map")),
) = FeedbackUpload(id, 1_000, FeedbackKind.Bug, text, TEST_DIAGNOSTICS, trail, screenPng, markedPng, run)

class FeedbackStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    // 2026-12-06 12:00 UTC
    private var now = ZonedDateTime.parse("2026-12-06T12:00:00Z").toInstant().toEpochMilli()
    private val ann = PlayerRow("a1", "Ann", 0, 0)
    private val bob = PlayerRow("b1", "Bob", 1, 0)

    private fun store() = FeedbackStore(tmp.root.resolve("feedback"), clock = { now })

    private fun dirs() =
        tmp.root
            .resolve("feedback")
            .listFiles()
            .orEmpty()
            .map { it.name }
            .sorted()

    private fun status(block: () -> Unit): Pair<Int, String> {
        val e = assertFailsWith<ApiException> { block() }
        return e.status to e.code
    }

    @Test
    fun writesOneDirectoryPerReport() {
        val run = FeedbackRun("saved", "r1", 1, 2, points = listOf(TrackPoint(50.0, 8.0, 1)))
        val full = feedback(screenPng = FAKE_PNG, markedPng = FAKE_PNG, run = run)
        val result = store().save(ann, full)
        assertEquals(full.id to false, result.id to result.duplicate)
        val dir = tmp.root.resolve("feedback/2026-12-06-${full.id}")
        assertEquals(
            listOf("marked.png", "report.json", "run.json", "screen.png"),
            dir.list().orEmpty().sorted(),
        )
        val report = dir.resolve("report.json").readText()
        assertTrue("\"playerId\": \"a1\"" in report)
        assertTrue("\"playerName\": \"Ann\"" in report)
        assertTrue("The map is too dark" in report)
        assertFalse(FAKE_PNG in report)
        assertTrue(dir.resolve("run.json").readText().contains("\"runId\": \"r1\""))
        assertEquals(Base64.getDecoder().decode(FAKE_PNG).toList(), dir.resolve("screen.png").readBytes().toList())

        val bare = feedback()
        store().save(ann, bare)
        assertEquals(
            listOf("report.json"),
            tmp.root
                .resolve("feedback/2026-12-06-${bare.id}")
                .list()!!
                .toList(),
        )
    }

    @Test
    fun theDateIsBerlins() {
        now = ZonedDateTime.parse("2026-12-06T23:30:00Z").toInstant().toEpochMilli()
        val r = feedback()
        store().save(ann, r)
        assertEquals(listOf("2026-12-07-${r.id}"), dirs())
    }

    @Test
    fun repeatsAreOkOthersConflict() {
        val store = store()
        val r = feedback()
        store.save(ann, r)
        assertTrue(store.save(ann, r).duplicate)
        assertEquals(1, dirs().size)
        assertEquals(409 to "feedback_conflict", status { store.save(bob, r) })
    }

    @Test
    fun twentyADay() {
        val store = store()
        repeat(ApiLimits.FEEDBACK_PER_DAY) { store.save(ann, feedback()) }
        assertEquals(429 to "rate_limited", status { store.save(ann, feedback()) })
        store.save(bob, feedback())
        now += 24 * 60 * 60 * 1000L
        store.save(ann, feedback())
    }

    @Test
    fun aNewInstanceKnowsEarlierReports() {
        val r = feedback()
        store().save(ann, r)
        repeat(ApiLimits.FEEDBACK_PER_DAY - 1) { store().save(ann, feedback()) }
        val again = store()
        assertTrue(again.save(ann, r).duplicate)
        assertEquals(409 to "feedback_conflict", status { again.save(bob, r) })
        assertEquals(429 to "rate_limited", status { again.save(ann, feedback()) })
    }

    @Test
    fun leftoversAreRemoved() {
        val leftover = tmp.root.resolve("feedback/.tmp-x-1").apply { mkdirs() }
        leftover.resolve("report.json").writeText("{")
        tmp.root.resolve("feedback/2026-12-01-broken").mkdirs()
        val store = store()
        assertFalse(leftover.exists())
        store.save(ann, feedback())
        assertEquals(2, dirs().size)
    }

    @Test
    fun anUnreadableReportKeepsItsId() {
        val r = feedback()
        val broken = tmp.root.resolve("feedback/2026-12-01-${r.id}").apply { mkdirs() }
        broken.resolve("report.json").writeText("{ cut off")
        val store = store()
        assertTrue(store.save(ann, r).duplicate)
        assertTrue(store.save(bob, r).duplicate)
        assertEquals(listOf("2026-12-01-${r.id}"), dirs())
        assertEquals("{ cut off", broken.resolve("report.json").readText())
    }

    @Test
    fun anExistingDirectoryIsADuplicate() {
        val store = store()
        val r = feedback()
        tmp.root.resolve("feedback/2026-12-06-${r.id}").mkdirs()
        assertTrue(store.save(ann, r).duplicate)
        assertEquals(listOf("2026-12-06-${r.id}"), dirs())
        assertTrue(store.save(ann, r).duplicate)
    }

    @Test
    fun badReportsAre400() {
        val store = store()
        val bad = 400 to "bad_feedback"
        assertEquals(bad, status { store.save(ann, feedback(id = "nope")) })
        assertEquals(bad, status { store.save(ann, feedback(id = UUID.randomUUID().toString().uppercase())) })
        assertEquals(
            bad,
            status { store.save(ann, feedback(text = "x".repeat(ApiLimits.MAX_FEEDBACK_TEXT_CHARS + 1))) },
        )
        assertEquals(bad, status { store.save(ann, feedback(screenPng = "%%%")) })
        val notPng = Base64.getEncoder().encodeToString("GIF89a....".encodeToByteArray())
        assertEquals(bad, status { store.save(ann, feedback(markedPng = notPng)) })
        val trail = List(ApiLimits.MAX_FEEDBACK_TRAIL + 1) { FeedbackTrailLine(it.toLong(), "tap") }
        assertEquals(bad, status { store.save(ann, feedback(trail = trail)) })
        assertEquals(emptyList(), dirs())
        // A text of the most code points, some outside the BMP, is fine
        store.save(ann, feedback(text = "🏃".repeat(ApiLimits.MAX_FEEDBACK_TEXT_CHARS)))
    }

    @Test
    fun noticesAreTheReportsOfOthersLatelyNewestFirstAlsoAfterARestart() {
        val store = store()
        val old = feedback(text = "Old one")
        store.save(bob, old)
        now += FeedbackNotices.WINDOW_MS - 1000
        val mine = feedback()
        store.save(ann, mine)
        now += 1
        val newer = feedback(text = "  The map\n jumps  ")
        store.save(bob, newer)
        val expected =
            listOf(
                FeedbackNoticeDto(newer.id, "b1", "Bob", FeedbackKind.Bug, "The map jumps", now),
                FeedbackNoticeDto(
                    old.id,
                    "b1",
                    "Bob",
                    FeedbackKind.Bug,
                    "Old one",
                    now - FeedbackNotices.WINDOW_MS + 999,
                ),
            )
        // Never the caller's own
        assertEquals(expected, store.notices("a1"))
        assertEquals(listOf(mine.id), store.notices("b1").map { it.id })
        // Read back from the files the same
        assertEquals(expected, store().notices("a1"))
        // Renamed since: by the name of now
        assertEquals(
            listOf("Bobby", "Bobby"),
            store.notices("a1", names = mapOf("b1" to "Bobby")).map { it.playerName },
        )
        // Older than the window: gone
        now += 1000
        assertEquals(listOf(newer.id), store.notices("a1").map { it.id })
    }

    @Test
    fun noticesAreCappedAndSkipUnreadableReports() {
        val store = store()
        val players =
            List(ApiLimits.FEEDBACK_NOTICES / ApiLimits.FEEDBACK_PER_DAY + 1) { PlayerRow("p$it", "P$it", 0, 0) }
        players.forEach { p -> repeat(ApiLimits.FEEDBACK_PER_DAY) { store.save(p, feedback()).also { now += 1 } } }
        val notices = store.notices("a1")
        assertEquals(ApiLimits.FEEDBACK_NOTICES, notices.size)
        assertEquals(notices.sortedByDescending { it.receivedAtMs }, notices)
        val broken = tmp.root.resolve("feedback/2026-12-06-${UUID.randomUUID()}")
        broken.mkdirs()
        broken.resolve("report.json").writeText("{")
        assertEquals(notices, store().notices("a1"))
    }
}
