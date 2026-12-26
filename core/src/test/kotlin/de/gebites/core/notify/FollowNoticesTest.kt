package de.gebites.core.notify

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.story.ClaimState
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import de.gebites.core.territory.land
import kotlin.test.Test
import kotlin.test.assertEquals

class FollowNoticesTest {
    private val now = 10 * FollowNotices.MAX_AGE_MS

    /** Claim [seq] of [playerId]; each at its own place unless [at] says another's. */
    private fun claimOf(
        seq: Long,
        playerId: String,
        runId: String = "r$seq",
        at: Long = seq,
        endedAtMs: Long? = now,
    ) = ClaimDto(seq, playerId, runId, now, GeoCodec.toCoords(land(200.0, at * 1_000.0)), runEndedAtMs = endedAtMs)

    private fun state(
        vararg claims: ClaimDto,
        links: List<LinkEventDto> = emptyList(),
    ): ClaimState {
        val world = World.replay(claims.toList(), links, CheckpointPolicy())
        return ClaimState.of(world, claims.toList(), links, emptySet(), 1)
    }

    private fun told(
        state: ClaimState,
        after: Long = 0,
        follows: Map<String, Long> = mapOf("bob" to 0),
    ) = FollowNotices.collect(state, "me", follows, after, now).map { it.runId }

    @Test
    fun aRunOfAFollowedPlayerIsToldOnce() {
        val s = state(claimOf(1, "bob"), claimOf(2, "cat"), claimOf(3, "bob"))
        assertEquals(listOf("r1", "r3"), told(s))
        assertEquals(listOf("r3"), told(s, after = 1))
        assertEquals(emptyList(), told(s, after = 3))
        assertEquals(emptyList(), told(s, follows = emptyMap()))
        // Never of myself
        assertEquals(emptyList(), told(state(claimOf(1, "me")), follows = mapOf("me" to 0)))
        val notice = FollowNotices.collect(s, "me", mapOf("bob" to 0L), 1, now).single()
        assertEquals(40_000.0, notice.m2, 40.0)
        assertEquals("bob", notice.playerId)
    }

    @Test
    fun anOldRunIsNoNews() {
        val old = now - FollowNotices.MAX_AGE_MS - 1
        assertEquals(emptyList(), told(state(claimOf(1, "bob", endedAtMs = old))))
        assertEquals(listOf("r1"), told(state(claimOf(1, "bob", endedAtMs = old + 1))))
        // An older server does not say when it ended: when it came counts
        assertEquals(listOf("r1"), told(state(claimOf(1, "bob", endedAtMs = null))))
    }

    @Test
    fun closingByHandTellsOnlyOfARunWithoutAClaim() {
        val closing = claimOf(2, "bob", runId = "r1").copy(closing = true)
        assertEquals(emptyList(), told(state(claimOf(1, "bob"), closing), after = 1))
        assertEquals(listOf("r1"), told(state(claimOf(1, "cat", runId = "x"), closing), after = 1))
        // Both at once: one run, all its land
        val both = FollowNotices.collect(state(claimOf(1, "bob"), closing), "me", mapOf("bob" to 0L), 0, now).single()
        assertEquals(80_000.0, both.m2, 80.0)
    }

    @Test
    fun whatIsToldAnotherWayIsNotToldAgain() {
        // Took my land, or shared with me
        assertEquals(emptyList(), told(state(claimOf(1, "me"), claimOf(2, "bob", at = 1)), after = 1))
        val joint = claimOf(2, "bob", at = 1).copy(jointWith = 1, jointKind = "course")
        assertEquals(emptyList(), told(state(claimOf(1, "me"), joint), after = 1))
        // Bob's run came first and mine joined it
        val mine = claimOf(2, "me", at = 1).copy(jointWith = 1, jointKind = "course")
        assertEquals(emptyList(), told(state(claimOf(1, "bob"), mine)))
        assertEquals(listOf("r1"), told(state(claimOf(1, "bob"))))
    }

    @Test
    fun whatCameBeforeFollowingIsNoNews() {
        val s = state(claimOf(1, "bob").copy(acceptedAtMs = now - 10), claimOf(2, "bob").copy(acceptedAtMs = now))
        assertEquals(listOf("r2"), told(s, follows = mapOf("bob" to now - 5)))
        // Closing by hand a run from before that had its claim
        val closing = claimOf(3, "bob", runId = "r1").copy(closing = true)
        val closed = state(claimOf(1, "bob").copy(acceptedAtMs = now - 10), closing)
        assertEquals(emptyList(), told(closed, follows = mapOf("bob" to now - 5)))
    }

    @Test
    fun aRunDeletedMeanwhileIsNotTold() {
        val gone = claimOf(1, "bob").copy(coordinates = emptyList(), retracted = true)
        assertEquals(emptyList(), told(state(gone, claimOf(2, "cat"))))
    }
}
