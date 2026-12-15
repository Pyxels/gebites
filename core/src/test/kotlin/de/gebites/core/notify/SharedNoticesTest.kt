package de.gebites.core.notify

import de.gebites.core.api.ApiLimits
import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.story.ClaimState
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import de.gebites.core.territory.land
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SharedNoticesTest {
    private fun claimOf(
        seq: Long,
        playerId: String,
    ) = ClaimDto(seq, playerId, "r$seq", seq * 1_000, GeoCodec.toCoords(land(200.0)))

    private fun state(vararg claims: ClaimDto): ClaimState {
        val world = World.replay(claims.toList(), emptyList(), CheckpointPolicy())
        return ClaimState.of(world, claims.toList(), emptyList(), emptySet(), 1)
    }

    private fun joint(
        seq: Long,
        with: Long,
        playerId: String,
    ) = claimOf(seq, playerId = playerId).copy(jointWith = with, jointKind = "course")

    @Test
    fun theRootRunnerIsToldAndVoidsTheirLink() {
        val s = state(claimOf(1, playerId = "me"), joint(2, 1, "bob"))
        val notice = SharedNotices.collect(s, "me", 1, nowMs = 2_000).single()
        assertEquals(2L, notice.claimSeq)
        assertEquals(listOf("bob"), notice.partnerIds)
        assertEquals(2L, notice.disputeSeq)
        assertTrue(notice.disputable)
        // Not again after the baseline, and never for the uploader of the joint claim itself
        assertTrue(SharedNotices.collect(s, "me", 2, nowMs = 2_000).isEmpty())
        assertTrue(SharedNotices.collect(s, "bob", 1, nowMs = 2_000).isEmpty())
    }

    @Test
    fun aMemberVoidsTheirOwnLink() {
        val s = state(claimOf(1, playerId = "ann"), joint(2, 1, "me"), joint(3, 1, "cat"))
        val notice = SharedNotices.collect(s, "me", 2, nowMs = 3_000).single()
        assertEquals(3L, notice.claimSeq)
        assertEquals(listOf("ann", "cat"), notice.partnerIds.sorted())
        assertEquals(2L, notice.disputeSeq)
    }

    @Test
    fun theWindowCloses() {
        val s = state(claimOf(1, playerId = "me"), joint(2, 1, "bob"))
        val late = SharedNotices.collect(s, "me", 1, nowMs = 2_000 + ApiLimits.DISPUTE_WINDOW_MS + 1).single()
        assertFalse(late.disputable)
        assertTrue(SharedNotices.isDisputable(s, 2, 2_000 + ApiLimits.DISPUTE_WINDOW_MS))
        // The root has no link of its own
        assertFalse(SharedNotices.isDisputable(s, 1, 2_000))
    }

    @Test
    fun disputeTarget() {
        assertEquals(5L, SharedNotices.disputeTarget(mySeq = 1, theirSeq = 5, root = 1))
        assertEquals(3L, SharedNotices.disputeTarget(mySeq = 3, theirSeq = 5, root = 1))
    }
}
