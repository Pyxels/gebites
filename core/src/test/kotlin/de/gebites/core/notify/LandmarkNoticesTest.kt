package de.gebites.core.notify

import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkVoteDto
import de.gebites.core.landmark.Landmarks
import kotlin.test.Test
import kotlin.test.assertEquals

private const val DAY = 24 * 60 * 60 * 1000L

private fun proposal(
    id: String,
    by: String = "p2",
    votes: List<LandmarkVoteDto> = emptyList(),
) = LandmarkDto(id, "Landmark $id", "tower", 8.6, 50.1, by, DAY, votes)

class LandmarkNoticesTest {
    private val now = 2 * DAY

    @Test
    fun theFirstSyncTakesEveryPendingProposalOfOthersAsTold() {
        val all =
            listOf(
                proposal("a"),
                proposal("voted", votes = listOf(LandmarkVoteDto("p1", true, 1))),
                proposal("mine", by = "p1"),
            )
        assertEquals(emptyList(), LandmarkNotices.toNotify(all, "p1", null, now))
        assertEquals(setOf("a", "voted"), LandmarkNotices.notifiedAfter(all, "p1", null, emptyList(), now))
    }

    @Test
    fun toldOnesAreAddedAndThoseNoLongerPendingDropped() {
        val a = proposal("a")
        val b = proposal("b")
        val told = LandmarkNotices.toNotify(listOf(a, b), "p1", setOf("a"), now)
        assertEquals(listOf(LandmarkNotice("b", "Landmark b", "p2")), told)
        assertEquals(setOf("a", "b"), LandmarkNotices.notifiedAfter(listOf(a, b), "p1", setOf("a"), told, now))
        // a approved, b gone, an old id never seen again: only what is still pending stays
        val approved = a.copy(approvedAtMs = now)
        assertEquals(
            emptySet(),
            LandmarkNotices.notifiedAfter(listOf(approved), "p1", setOf("a", "b", "x"), emptyList(), now),
        )
        // A week after it was proposed it expired
        assertEquals(
            emptySet(),
            LandmarkNotices.notifiedAfter(listOf(b), "p1", setOf("b"), emptyList(), DAY + Landmarks.EXPIRES_AFTER_MS),
        )
    }

    @Test
    fun theProposerIsToldOfEachRejectionOnce() {
        val rejected = proposal("r", by = "p1").copy(rejectedAtMs = DAY + 1)
        val others = proposal("o", by = "p2").copy(rejectedAtMs = DAY + 1)
        val pending = proposal("p", by = "p1")
        val all = listOf(rejected, others, pending)
        // No baseline: nothing told, the rejected ones there are count as told
        assertEquals(emptyList(), LandmarkNotices.rejectedToNotify(all, "p1", null, now))
        assertEquals(setOf("r"), LandmarkNotices.rejectedNotifiedAfter(all, "p1", null, emptyList(), now))
        // Rejected since: told once, then remembered
        val told = LandmarkNotices.rejectedToNotify(all, "p1", emptySet(), now)
        assertEquals(listOf(LandmarkNotice("r", "Landmark r", "p1")), told)
        val after = LandmarkNotices.rejectedNotifiedAfter(all, "p1", emptySet(), told, now)
        assertEquals(setOf("r"), after)
        assertEquals(emptyList(), LandmarkNotices.rejectedToNotify(all, "p1", after, now))
        // No longer answered by the server: forgotten
        assertEquals(emptySet(), LandmarkNotices.rejectedNotifiedAfter(listOf(pending), "p1", after, emptyList(), now))
        // Not a proposal that needs a vote
        assertEquals(emptyList(), LandmarkNotices.toNotify(all, "p3", emptySet(), now).filter { it.landmarkId == "o" })
    }
}
