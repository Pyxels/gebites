package de.gebites.core.notify

import de.gebites.core.api.FeedbackKind
import de.gebites.core.api.FeedbackNoticeDto
import kotlin.test.Test
import kotlin.test.assertEquals

private fun report(
    id: String,
    at: Long,
) = FeedbackNoticeDto(id, "p2", "Lena", FeedbackKind.Bug, "Words of $id", at)

class FeedbackNoticesTest {
    @Test
    fun theFirstLookTakesWhatCameBeforeThePreviousLookAsTold() {
        val all = listOf(report("c", 30), report("b", 20), report("a", 10))
        assertEquals(setOf("a", "b"), FeedbackNotices.baseline(all, 20))
        assertEquals(listOf("c"), FeedbackNotices.toNotify(all, FeedbackNotices.baseline(all, 20)).map { it.id })
        // No previous look: the whole backlog
        assertEquals(setOf("a", "b", "c"), FeedbackNotices.baseline(all, null))
        assertEquals(emptySet(), FeedbackNotices.baseline(emptyList(), 5))
    }

    @Test
    fun newReportsAreToldOldestFirstAndOnlyThoseStillAnsweredAreKept() {
        val all = listOf(report("c", 3), report("b", 2), report("a", 1))
        val told = FeedbackNotices.toNotify(all, setOf("a", "gone"))
        assertEquals(listOf("b", "c"), told.map { it.id })
        assertEquals(setOf("a", "b", "c"), FeedbackNotices.notifiedAfter(all, setOf("a", "gone"), told))
        // Told once: the next look tells nothing
        assertEquals(emptyList(), FeedbackNotices.toNotify(all, setOf("a", "b", "c")))
    }

    @Test
    fun thePreviewIsOneShortLine() {
        assertEquals("The map jumps when I pause", FeedbackNotices.preview("  The map\n\tjumps  when I\u00a0pause \n"))
        assertEquals("", FeedbackNotices.preview(" \n "))
        val exact = "x".repeat(FeedbackNotices.PREVIEW_CHARS)
        assertEquals(exact, FeedbackNotices.preview(exact))
        val long = "word ".repeat(40)
        val cut = FeedbackNotices.preview(long)
        assertEquals("…", cut.takeLast(1))
        assertEquals(true, cut.codePointCount(0, cut.length) <= FeedbackNotices.PREVIEW_CHARS)
        // Never splits a code point in two
        val emoji = "😀".repeat(150)
        val cutEmoji = FeedbackNotices.preview(emoji)
        assertEquals(FeedbackNotices.PREVIEW_CHARS, cutEmoji.codePointCount(0, cutEmoji.length))
        assertEquals("😀".repeat(FeedbackNotices.PREVIEW_CHARS - 1) + "…", cutEmoji)
    }
}
