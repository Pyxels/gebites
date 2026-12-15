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
}
